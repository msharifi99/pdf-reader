package app.quire.reader

import android.app.Activity
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import android.webkit.WebView
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.ConnectivityManager
import android.net.Network
import androidx.core.content.FileProvider
import androidx.core.view.WindowInsetsCompat.Type
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.result.ActivityResult
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.tauri.annotation.ActivityCallback
import app.tauri.annotation.Command
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSArray
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin
import java.io.File
import java.util.concurrent.Executors

/**
 * Quire's native bridge (see src-tauri/src/android.rs): file picker, SAF folders, VIEW/SEND intents, window insets,
 * back button, volume keys. Commands run on the UI thread, so all IO happens on [pool] and resolves later.
 * Events travel to Rust through a long-poll: Rust keeps one `poll` invoke open, [push] resolves it.
 */
@TauriPlugin
class QuirePlugin(private val activity: Activity) : Plugin(activity) {
  companion object {
    @Volatile var instance: QuirePlugin? = null
    val DOC_EXTS = setOf("pdf", "epub", "mobi", "azw", "azw3", "fb2", "fbz", "cbz", "cbr")
    val IMAGE_EXTS = setOf("png", "jpg", "jpeg", "gif", "webp", "avif", "bmp", "tif", "tiff")
    private val MIME_EXT = mapOf(
      "application/pdf" to "pdf", "application/epub+zip" to "epub", "application/x-mobipocket-ebook" to "mobi",
      "application/vnd.amazon.ebook" to "azw", "application/vnd.amazon.mobi8-ebook" to "azw3",
      "application/x-fictionbook+xml" to "fb2", "application/x-fb2+xml" to "fb2", "application/x-cbz" to "cbz",
      "application/vnd.comicbook+zip" to "cbz", "application/x-cbr" to "cbr", "application/vnd.comicbook-rar" to "cbr",
      "image/png" to "png", "image/jpeg" to "jpg", "image/webp" to "webp", "image/gif" to "gif",
    )
  }

  private val pool = Executors.newFixedThreadPool(2)
  private var webView: WebView? = null
  @Volatile private var booksDir: File? = null
  private val pending = ArrayList<Uri>()
  private val queue = ArrayDeque<JSObject>()
  private var poller: Invoke? = null
  @Volatile private var volumeKeysOn = false
  @Volatile private var insets = JSObject().put("top", 0).put("right", 0).put("bottom", 0).put("left", 0).put("ime", 0)

  // ---- events to Rust ------------------------------------------------------------------------------------------

  @Synchronized fun push(o: JSObject) {
    // back-gesture progress arrives at the display rate: only the latest one matters
    if (o.optString("kind") == "backProgress" && queue.lastOrNull()?.optString("kind") == "backProgress") queue.removeLast()
    queue.addLast(o)
    flush()
  }

  @Synchronized private fun flush() {
    val p = poller ?: return
    if (queue.isEmpty()) return
    poller = null
    val arr = JSArray()
    while (queue.isNotEmpty()) arr.put(queue.removeFirst())
    p.resolve(JSObject().put("events", arr))
  }

  @Command
  @Synchronized fun poll(invoke: Invoke) {
    poller = invoke
    flush()
  }

  fun pushBack() = push(JSObject().put("kind", "back"))

  private var lastBackProgress = 0.0
  private var lastBackEdge = "left"

  /** Predictive back: phase = start | progress | cancel | commit. `commit` is followed by the plain `back` event. */
  fun pushBackGesture(phase: String, progress: Double? = null, edge: Int? = null) {
    if (progress != null) lastBackProgress = progress
    if (edge != null) lastBackEdge = if (edge == 1) "right" else "left"
    val p = if (phase == "cancel") 0.0 else if (phase == "commit") 1.0 else lastBackProgress
    push(JSObject().put("kind", if (phase == "progress") "backProgress" else "backGesture").put("phase", phase).put("progress", p).put("edge", lastBackEdge))
  }

  /** Returns true when the key was taken (volume keys are on). */
  fun onVolumeKey(up: Boolean, first: Boolean): Boolean {
    if (!volumeKeysOn) return false
    if (first) push(JSObject().put("kind", "volume").put("direction", if (up) "up" else "down"))
    return true
  }

  // ---- lifecycle -----------------------------------------------------------------------------------------------

  override fun load(webView: WebView) {
    instance = this
    this.webView = webView
    lockDebugging()
    Tts.sink = { push(it) }
    webView.setBackgroundColor(savedBackground())
    watchNetwork()
    watchPower()
    val content = activity.findViewById<android.view.View>(android.R.id.content)
    ViewCompat.setOnApplyWindowInsetsListener(content) { _, w ->
      val bars = w.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
      val ime = w.getInsets(WindowInsetsCompat.Type.ime()).bottom
      val d = activity.resources.displayMetrics.density
      insets = JSObject().put("top", bars.top / d.toDouble()).put("right", bars.right / d.toDouble())
        .put("bottom", bars.bottom / d.toDouble()).put("left", bars.left / d.toDouble()).put("ime", ime / d.toDouble())
      injectInsets()
      push(JSObject().put("kind", "insets").put("insets", insets))
      w
    }
    ViewCompat.requestApplyInsets(content)
    handleIntent(activity.intent)
  }

  override fun onNewIntent(intent: Intent) = handleIntent(intent)

  /** Release builds never expose the webview to chrome://inspect. wry enables debugging when its devtools feature is on, after the webview exists, so switch it off again once that is done. */
  private fun lockDebugging() {
    if (BuildConfig.DEBUG) return
    val h = android.os.Handler(android.os.Looper.getMainLooper())
    for (ms in longArrayOf(0, 500, 2000, 6000)) h.postDelayed({ WebView.setWebContentsDebuggingEnabled(false) }, ms)
  }

  override fun onResume() {
    lockDebugging()
    push(JSObject().put("kind", "resume"))
  }

  // ---- network regained (sync trigger) -------------------------------------------------------------------------

  private var hadNetwork = false
  private var lostNetwork = false
  private var lastMetered: Boolean? = null

  private fun watchNetwork() {
    try {
      val cm = activity.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as ConnectivityManager
      cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
          if (hadNetwork && lostNetwork) push(JSObject().put("kind", "network"))
          hadNetwork = true
          lostNetwork = false
        }

        override fun onLost(network: Network) {
          lostNetwork = true
        }

        override fun onCapabilitiesChanged(network: Network, caps: android.net.NetworkCapabilities) {
          val metered = !caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
          if (metered != lastMetered) {
            lastMetered = metered
            push(JSObject().put("kind", "net").put("metered", metered))
          }
        }
      })
    } catch (e: Exception) {
      android.util.Log.w("Quire", "network callback: $e")
    }
  }

  // ---- theme background, system bars, immersive ---------------------------------------------------------------

  private fun prefs() = activity.getSharedPreferences("quire_native", android.content.Context.MODE_PRIVATE)

  private fun savedBackground(): Int = prefs().getInt("bg", MainActivity.defaultBackground(activity))

  private fun str(a: JSObject, k: String): String? = if (a.has(k) && !a.isNull(k)) a.getString(k) else null

  /** CSS "#rrggbb" or "#rrggbbaa" -> ARGB int. */
  private fun css(c: String): Int {
    val h = c.trim().removePrefix("#")
    val v = h.toLong(16)
    return if (h.length == 8) (((v and 0xff) shl 24) or (v shr 8)).toInt() else (0xff000000 or v).toInt()
  }

  /**
   * { background?: "#rrggbb", statusIcons?: "light"|"dark", navIcons?: "light"|"dark", navColor?: "#rrggbb[aa]" | null }.
   * `background` is the theme's --bg: it paints the window and the webview and is stored for the next cold start.
   * "dark" icons are for light backgrounds. A null navColor is transparent (the page shows through).
   */
  @Command fun systemBars(invoke: Invoke) {
    val a = invoke.getArgs()
    try {
      val bg = str(a, "background")?.let { css(it) }
      val status = str(a, "statusIcons")
      val nav = str(a, "navIcons")
      val navRaw = str(a, "navColor")
      val navColor = if (navRaw.isNullOrEmpty()) Color.TRANSPARENT else css(navRaw)
      activity.runOnUiThread {
        val w = activity.window
        val c = WindowInsetsControllerCompat(w, w.decorView)
        if (bg != null) {
          prefs().edit().putInt("bg", bg).apply()
          w.setBackgroundDrawable(ColorDrawable(bg))
          webView?.setBackgroundColor(bg)
        }
        // remembered for the next cold start (MainActivity.onCreate): the bars must match the theme before the webview runs
        val e = prefs().edit()
        if (status != null) { c.isAppearanceLightStatusBars = status == "dark"; e.putBoolean("statusLight", status == "dark") }
        if (nav != null) { c.isAppearanceLightNavigationBars = nav == "dark"; e.putBoolean("navLight", nav == "dark") }
        if (navRaw != null) { w.navigationBarColor = navColor; e.putInt("navColor", navColor) }
        e.apply()
        if (Build.VERSION.SDK_INT >= 29) w.isNavigationBarContrastEnforced = false
      }
      invoke.resolve()
    } catch (e: Exception) {
      invoke.reject(e.toString())
    }
  }

  /** Hide (or show) the system bars; a swipe from the edge shows them transiently. `keepStatusBar` hides only the navigation bar. */
  @Command fun immersive(invoke: Invoke) {
    val a = invoke.getArgs()
    val on = a.getBoolean("on")
    val keepStatus = a.has("keepStatusBar") && !a.isNull("keepStatusBar") && a.getBoolean("keepStatusBar")
    activity.runOnUiThread {
      val w = activity.window
      val c = WindowInsetsControllerCompat(w, w.decorView)
      c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
      if (on) {
        if (keepStatus) c.show(Type.statusBars())
        c.hide(if (keepStatus) Type.navigationBars() else Type.systemBars())
      } else c.show(Type.systemBars())
    }
    invoke.resolve()
  }

  // ---- back interception, haptics, orientation -------------------------------------------------------------------

  /** With interception off the system handles back itself (its back-to-home animation). On by default. */
  @Command fun backIntercept(invoke: Invoke) {
    val on = invoke.getArgs().getBoolean("enabled")
    activity.runOnUiThread { (activity as? MainActivity)?.backCallback?.isEnabled = on }
    invoke.resolve()
  }

  /** kind: tick | click | heavy | confirm | reject | handle (DESIGN 2.10). Goes through performHapticFeedback, so the system "Touch feedback" setting applies. */
  @Command fun haptic(invoke: Invoke) {
    val kind = invoke.getArgs().getString("kind")
    val sdk = Build.VERSION.SDK_INT
    val c = when (kind) {
      "tick" -> HapticFeedbackConstants.CLOCK_TICK
      "click" -> HapticFeedbackConstants.CONTEXT_CLICK
      "heavy" -> HapticFeedbackConstants.LONG_PRESS
      "confirm" -> if (sdk >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CONTEXT_CLICK
      "reject" -> if (sdk >= 30) HapticFeedbackConstants.REJECT else -1
      "handle" -> HapticFeedbackConstants.TEXT_HANDLE_MOVE
      else -> -1
    }
    if (c >= 0) activity.runOnUiThread { (webView ?: activity.window.decorView).performHapticFeedback(c) }
    invoke.resolve()
  }

  /** mode: system (follow auto-rotate) | lock (keep the current orientation) | portrait | landscape. */
  @Command fun brightness(invoke: Invoke) {
    val level = if (invoke.getArgs().isNull("level")) -1f else invoke.getArgs().optDouble("level", -1.0).toFloat()
    activity.runOnUiThread {
      activity.window.attributes = activity.window.attributes.also {
        it.screenBrightness = if (level < 0f) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else level.coerceIn(0f, 1f) // 0 = the panel's minimum (the system clamps it), not off
      }
    }
    invoke.resolve()
  }

  @Command fun orientation(invoke: Invoke) {
    val mode = invoke.getArgs().getString("mode")
    activity.runOnUiThread {
      activity.requestedOrientation = when (mode) {
        "lock" -> ActivityInfo.SCREEN_ORIENTATION_LOCKED
        "portrait" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        "landscape" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
      }
    }
    invoke.resolve()
  }

  // ---- share sheet -------------------------------------------------------------------------------------------------

  /** { text?, path?, mime?, title?, filename? }: share text, or a file (FileProvider), or text as a file (`filename`, e.g. highlights.md). */
  @Command fun share(invoke: Invoke) {
    val a = invoke.getArgs()
    pool.execute {
      try {
        val text = str(a, "text")
        val path = str(a, "path")
        val filename = str(a, "filename")
        val title = str(a, "title")
        var mime = str(a, "mime")
        val send = Intent(Intent.ACTION_SEND)
        var file: File? = path?.let { File(it) }
        if (file == null && text != null && filename != null) {
          val dir = File(activity.cacheDir, "share").also { it.mkdirs() }
          file = File(dir, safeName(filename)).also { it.writeText(text) }
        }
        if (file != null) {
          if (!file.exists()) throw java.io.FileNotFoundException(file.name)
          // Only content:// URIs ever leave the app (file:// throws FileUriExposedException). A file outside the FileProvider roots
          // (the books folder, a restored backup) is shared through a copy in cache/share.
          val authority = "${activity.packageName}.fileprovider"
          val uri = try {
            FileProvider.getUriForFile(activity, authority, file)
          } catch (_: IllegalArgumentException) {
            val dir = File(activity.cacheDir, "share").also { it.mkdirs() }
            FileProvider.getUriForFile(activity, authority, file.copyTo(File(dir, safeName(file.name)), overwrite = true))
          }
          send.putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
          mime = mime ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"
        } else if (text != null) {
          send.putExtra(Intent.EXTRA_TEXT, text)
          mime = mime ?: "text/plain"
        } else throw IllegalArgumentException("nothing to share")
        send.type = mime
        if (title != null) send.putExtra(Intent.EXTRA_SUBJECT, title)
        val chooser = Intent.createChooser(send, title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.runOnUiThread { activity.startActivity(chooser) }
        invoke.resolve()
      } catch (e: Exception) {
        invoke.reject(e.toString())
      }
    }
  }

  // ---- read aloud --------------------------------------------------------------------------------------------------

  @Command fun ttsInfo(invoke: Invoke) {
    Tts.init(activity)
    Tts.info { invoke.resolve(it) }
  }

  @Command fun ttsSpeak(invoke: Invoke) {
    val a = invoke.getArgs()
    if (Build.VERSION.SDK_INT >= 33 && !Tts.active &&
      activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
    ) activity.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4711) // the media notification needs it; speech does not
    Tts.speak(
      activity,
      Tts.Req(
        a.getString("id"), a.getString("text"), str(a, "voice"), str(a, "lang"),
        (if (a.has("rate")) a.getDouble("rate") else 1.0).toFloat(), (if (a.has("pitch")) a.getDouble("pitch") else 1.0).toFloat(),
      )
    )
    invoke.resolve()
  }

  @Command fun ttsCancel(invoke: Invoke) { Tts.cancel(); invoke.resolve() }
  @Command fun ttsPause(invoke: Invoke) { Tts.pause(); invoke.resolve() }
  @Command fun ttsResume(invoke: Invoke) { Tts.resume(); invoke.resolve() }

  @Command fun ttsMeta(invoke: Invoke) {
    val a = invoke.getArgs()
    Tts.setMeta(str(a, "title") ?: "", str(a, "subtitle") ?: "")
    invoke.resolve()
  }

  @Command fun ttsSleep(invoke: Invoke) {
    val a = invoke.getArgs()
    Tts.sleep(if (a.has("minutes") && !a.isNull("minutes")) a.getDouble("minutes") else null)
    invoke.resolve()
  }

  private fun injectInsets() {
    val i = insets
    val js = "(function(){var s=document.documentElement.style;" +
      "s.setProperty('--safe-top','${i.getDouble("top")}px');s.setProperty('--safe-right','${i.getDouble("right")}px');" +
      "s.setProperty('--safe-bottom','${i.getDouble("bottom")}px');s.setProperty('--safe-left','${i.getDouble("left")}px');" +
      "s.setProperty('--ime-bottom','${i.getDouble("ime")}px');})()"
    activity.runOnUiThread { webView?.evaluateJavascript(js, null) }
  }

  @Command fun applyInsets(invoke: Invoke) {
    injectInsets()
    invoke.resolve()
  }

  @Command fun getInsets(invoke: Invoke) = invoke.resolve(insets)

  // ---- simple window commands ----------------------------------------------------------------------------------

  @Command fun keepScreenOn(invoke: Invoke) {
    val on = invoke.getArgs().getBoolean("on")
    activity.runOnUiThread {
      if (on) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    invoke.resolve()
  }

  @Command fun volumeKeys(invoke: Invoke) {
    volumeKeysOn = invoke.getArgs().getBoolean("on")
    invoke.resolve()
  }

  @Command fun exitToHome(invoke: Invoke) {
    activity.runOnUiThread { activity.moveTaskToBack(true) }
    invoke.resolve()
  }

  /** Rust tells us where imported copies go; intents that arrived earlier are processed now. */
  @Command fun configure(invoke: Invoke) {
    booksDir = File(invoke.getArgs().getString("books")).also { it.mkdirs() }
    invoke.resolve()
    drain()
  }

  // ---- bundled assets ------------------------------------------------------------------------------------------

  /** Copy an APK asset to `dest`, again whenever the app was updated (the stamp is the APK's update time). */
  @Command fun copyAsset(invoke: Invoke) {
    val a = invoke.getArgs()
    pool.execute {
      try {
        val dest = File(a.getString("dest"))
        val stamp = File(dest.path + ".stamp")
        val now = activity.packageManager.getPackageInfo(activity.packageName, 0).lastUpdateTime.toString()
        if (!dest.exists() || !stamp.exists() || stamp.readText() != now) {
          dest.parentFile?.mkdirs()
          val tmp = File(dest.path + ".tmp")
          activity.assets.open(a.getString("asset")).use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
          tmp.renameTo(dest)
          stamp.writeText(now)
        }
        invoke.resolve()
      } catch (e: Exception) {
        invoke.reject(e.toString())
      }
    }
  }

  // ---- import files --------------------------------------------------------------------------------------------

  @Command fun pickFiles(invoke: Invoke) {
    booksDir = File(invoke.getArgs().getString("dest")).also { it.mkdirs() }
    val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
      .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
    startActivityForResult(invoke, i, "pickFilesResult")
  }

  @ActivityCallback fun pickFilesResult(invoke: Invoke, result: ActivityResult) {
    val data = result.data
    val uris = ArrayList<Uri>()
    if (result.resultCode == Activity.RESULT_OK && data != null) {
      val clip = data.clipData
      if (clip != null) {
        for (n in 0 until clip.itemCount) uris.add(clip.getItemAt(n).uri)
      } else {
        data.data?.let { uris.add(it) }
      }
    }
    pool.execute {
      val dir = booksDir!!
      val paths = JSArray()
      for (u in uris) copyUri(u, dir)?.let { paths.put(it.absolutePath) }
      invoke.resolve(JSObject().put("paths", paths))
    }
  }

  // ---- charging state --------------------------------------------------------------------------------------------

  private fun charging(): Boolean {
    val i = activity.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    return (i?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0 // plugged in, even when full
  }

  private fun watchPower() {
    val f = android.content.IntentFilter().also { it.addAction(Intent.ACTION_POWER_CONNECTED); it.addAction(Intent.ACTION_POWER_DISCONNECTED) }
    activity.registerReceiver(object : android.content.BroadcastReceiver() {
      override fun onReceive(c: android.content.Context, i: Intent) {
        push(JSObject().put("kind", "power").put("charging", i.action == Intent.ACTION_POWER_CONNECTED))
      }
    }, f)
  }

  @Command fun power(invoke: Invoke) = invoke.resolve(JSObject().put("charging", charging()))

  // ---- device name -------------------------------------------------------------------------------------------------

  /** "Pixel 7", "Samsung SM-S918B": the model, with the maker in front unless the model already starts with it (or it is Google). */
  @Command fun deviceName(invoke: Invoke) {
    val maker = Build.MANUFACTURER.trim()
    val model = Build.MODEL.trim()
    val name = if (model.startsWith(maker, ignoreCase = true) || maker.equals("google", ignoreCase = true) || maker.isEmpty()) model
      else maker.replaceFirstChar { it.uppercase() } + " " + model
    invoke.resolve(JSObject().put("name", name))
  }

  // ---- backup / restore through the system document picker ---------------------------------------------------------

  private fun displayName(uri: Uri): String? {
    var n: String? = null
    activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) n = it.getString(0) }
    return n
  }

  /** "Save as": { uri, name } of the new document, nothing when cancelled. */
  @Command fun pickSaveDocument(invoke: Invoke) {
    val name = invoke.getArgs().getString("name")
    val i = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, name)
    startActivityForResult(invoke, i, "pickSaveResult")
  }

  @ActivityCallback fun pickSaveResult(invoke: Invoke, result: ActivityResult) {
    val uri = result.data?.data
    if (result.resultCode != Activity.RESULT_OK || uri == null) return invoke.resolve(JSObject())
    invoke.resolve(JSObject().put("uri", uri.toString()).put("name", displayName(uri) ?: ""))
  }

  /** Write the app-private file `path` into the document `uri`. */
  @Command fun writeToUri(invoke: Invoke) {
    val a = invoke.getArgs()
    pool.execute {
      try {
        val out = activity.contentResolver.openOutputStream(Uri.parse(a.getString("uri")), "wt") ?: throw java.io.IOException("can't write there")
        out.use { o -> File(a.getString("path")).inputStream().use { it.copyTo(o) } }
        invoke.resolve()
      } catch (e: Exception) {
        invoke.reject(e.toString())
      }
    }
  }

  /** "Open": the chosen document is copied to `dest` (a folder; emptied first): { path, name }, nothing when cancelled. */
  @Command fun pickOpenDocument(invoke: Invoke) {
    restoreDir = File(invoke.getArgs().getString("dest"))
    val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
    startActivityForResult(invoke, i, "pickOpenResult")
  }

  @Volatile private var restoreDir: File? = null

  @ActivityCallback fun pickOpenResult(invoke: Invoke, result: ActivityResult) {
    val uri = result.data?.data
    if (result.resultCode != Activity.RESULT_OK || uri == null) return invoke.resolve(JSObject())
    pool.execute {
      try {
        val dir = restoreDir!!
        dir.deleteRecursively()
        dir.mkdirs()
        val name = safeName(displayName(uri) ?: "backup.quire-backup")
        val target = File(dir, name)
        (activity.contentResolver.openInputStream(uri) ?: throw java.io.IOException("can't read that file")).use { i -> target.outputStream().use { i.copyTo(it) } }
        invoke.resolve(JSObject().put("path", target.absolutePath).put("name", name))
      } catch (e: Exception) {
        invoke.reject(e.toString())
      }
    }
  }

  // ---- add folder (SAF tree) -----------------------------------------------------------------------------------

  @Command fun pickFolder(invoke: Invoke) {
    val i = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
      Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
    )
    startActivityForResult(invoke, i, "pickFolderResult")
  }

  @ActivityCallback fun pickFolderResult(invoke: Invoke, result: ActivityResult) {
    val uri = result.data?.data
    if (result.resultCode != Activity.RESULT_OK || uri == null) {
      invoke.resolve(JSObject())
      return
    }
    activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    var name = ""
    try {
      val doc = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
      activity.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) name = it.getString(0) ?: ""
      }
    } catch (_: Exception) {
    }
    invoke.resolve(JSObject().put("uri", uri.toString()).put("name", name))
  }

  @Command fun releaseTree(invoke: Invoke) {
    try {
      activity.contentResolver.releasePersistableUriPermission(Uri.parse(invoke.getArgs().getString("uri")), Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } catch (_: Exception) {
    }
    invoke.resolve()
  }

  private val treeLock = Any()

  /** Mirror the supported files of a tree into `dest` (new or changed ones only; nothing is deleted). */
  @Command fun syncTree(invoke: Invoke) {
    val a = invoke.getArgs()
    pool.execute {
      var copied = 0
      try {
        val tree = Uri.parse(a.getString("uri"))
        val dest = File(a.getString("dest"))
        // one sync at a time: the picker's import and the resume rescan can overlap and would fight over the same .part files
        copied = synchronized(treeLock) { walk(tree, DocumentsContract.getTreeDocumentId(tree), dest, 0) }
      } catch (e: Exception) {
        android.util.Log.w("Quire", "syncTree: $e")
      }
      invoke.resolve(JSObject().put("copied", copied))
    }
  }

  private fun walk(tree: Uri, parentId: String, dest: File, depth: Int): Int {
    if (depth > 8) return 0
    var n = 0
    val cols = arrayOf(
      DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
      DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED,
    )
    class Kid(val id: String, val name: String?, val mime: String?, val size: Long, val mtime: Long)
    val kids = ArrayList<Kid>()
    activity.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId), cols, null, null, null)?.use { c ->
      while (c.moveToNext()) kids.add(Kid(c.getString(0), c.getString(1), c.getString(2), c.getLong(3), c.getLong(4)))
    }
    for (k in kids) {
      val name = k.name ?: continue
      if (name.startsWith(".")) continue
      if (k.mime == DocumentsContract.Document.MIME_TYPE_DIR) {
        n += walk(tree, k.id, File(dest, safeName(name)), depth + 1)
        continue
      }
      if (name.substringAfterLast('.', "").lowercase() !in DOC_EXTS) continue
      val target = File(dest, safeName(name))
      if (target.exists() && target.length() == k.size && (k.mtime == 0L || target.lastModified() == k.mtime)) continue
      dest.mkdirs()
      val tmp = File(target.path + ".part")
      try {
        val input = activity.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, k.id)) ?: continue
        input.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
        if (k.mtime != 0L) tmp.setLastModified(k.mtime)
        target.delete()
        tmp.renameTo(target)
        n++
      } catch (e: Exception) {
        android.util.Log.w("Quire", "syncTree: $name: $e")
        tmp.delete()
      }
    }
    return n
  }

  // ---- open with / share to Quire ------------------------------------------------------------------------------

  @Suppress("DEPRECATION")
  private fun handleIntent(intent: Intent?) {
    if (intent == null) return
    // quire://pair?... : handed to the frontend as text (it validates and only prefills the form)
    if (intent.action == Intent.ACTION_VIEW && intent.data?.scheme == "quire") {
      push(JSObject().put("kind", "link").put("url", intent.dataString))
      activity.intent = Intent() // don't replay it when the activity is recreated
      return
    }
    val uris = ArrayList<Uri>()
    when (intent.action) {
      Intent.ACTION_VIEW -> intent.data?.let { uris.add(it) }
      Intent.ACTION_SEND -> {
        val u = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        if (u != null) uris.add(u)
      }
      Intent.ACTION_SEND_MULTIPLE -> {
        val l = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
        if (l != null) uris.addAll(l)
      }
    }
    if (uris.isEmpty()) return
    activity.intent = Intent() // don't replay it when the activity is recreated
    synchronized(pending) { pending.addAll(uris) }
    drain()
  }

  private fun drain() {
    val dir = booksDir ?: return
    val todo = synchronized(pending) { ArrayList(pending).also { pending.clear() } }
    if (todo.isEmpty()) return
    pool.execute {
      val paths = JSArray()
      // a URI we may not read (no grant, provider gone) must not take the app down
      for (u in todo) runCatching { copyUri(u, dir) }.getOrNull()?.let { paths.put(it.absolutePath) }
      if (paths.length() > 0) push(JSObject().put("kind", "open").put("paths", paths))
    }
  }

  // ---- copy helpers --------------------------------------------------------------------------------------------

  private fun safeName(n: String) = n.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "book" }

  /** Copy a content/file URI into [dir] under its display name (+ extension from the MIME type when missing). Null if it is no supported file. */
  private fun copyUri(uri: Uri, dir: File): File? {
    val cr: ContentResolver = activity.contentResolver
    var name: String? = null
    var size = -1L
    if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
      cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
        if (it.moveToFirst()) {
          name = it.getString(0)
          size = it.getLong(1)
        }
      }
    }
    var n = safeName(name ?: uri.lastPathSegment ?: "book")
    var ext = n.substringAfterLast('.', "").lowercase()
    if (ext !in DOC_EXTS && ext !in IMAGE_EXTS) {
      ext = MIME_EXT[cr.getType(uri)] ?: return null
      n = "$n.$ext"
    }
    dir.mkdirs()
    var target = File(dir, n)
    var i = 2
    // same size: assume the same file (a true duplicate is dropped by its fingerprint anyway)
    while (target.exists() && target.length() != size) {
      target = File(dir, n.substringBeforeLast('.') + " ($i)." + ext)
      i++
    }
    if (target.exists()) return target
    val tmp = File(target.path + ".part")
    return try {
      val input = cr.openInputStream(uri) ?: return null
      input.use { inp -> tmp.outputStream().use { out -> inp.copyTo(out) } }
      tmp.renameTo(target)
      target
    } catch (e: Exception) {
      tmp.delete()
      null
    }
  }
}
