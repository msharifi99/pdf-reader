package app.quire.reader

import android.app.Activity
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.view.WindowManager
import android.webkit.WebView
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

  @Synchronized private fun push(o: JSObject) {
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

  override fun onResume() = push(JSObject().put("kind", "resume"))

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

  /** Mirror the supported files of a tree into `dest` (new or changed ones only; nothing is deleted). */
  @Command fun syncTree(invoke: Invoke) {
    val a = invoke.getArgs()
    pool.execute {
      var copied = 0
      try {
        val tree = Uri.parse(a.getString("uri"))
        val dest = File(a.getString("dest"))
        copied = walk(tree, DocumentsContract.getTreeDocumentId(tree), dest, 0)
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
        tmp.delete()
      }
    }
    return n
  }

  // ---- open with / share to Quire ------------------------------------------------------------------------------

  @Suppress("DEPRECATION")
  private fun handleIntent(intent: Intent?) {
    if (intent == null) return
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
      for (u in todo) copyUri(u, dir)?.let { paths.put(it.absolutePath) }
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
