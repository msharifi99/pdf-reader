package app.quire.reader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import app.tauri.plugin.JSArray
import app.tauri.plugin.JSObject
import java.util.Locale

/**
 * Read-aloud on Android's TextToSpeech. The process-wide [Tts] object owns the engine, the utterance queue, the
 * MediaSession and audio focus; [TtsService] only keeps the process in the foreground (screen off, app in the background)
 * and shows the media notification. Events go to Rust through [QuirePlugin] (`sink`).
 *
 * TextToSpeech has no pause: pausing stops the engine and keeps the unfinished utterances, resuming speaks them again from
 * the start of the one that was interrupted. Every native utterance id carries a generation (`gen:id`), so a late callback
 * of a stopped utterance is recognised and dropped.
 */
object Tts {
  class Req(val id: String, val text: String, val voice: String?, val lang: String?, val rate: Float, val pitch: Float)

  private const val CHANNEL = "read-aloud"
  const val NOTIF_ID = 4711
  const val ACTION_PLAY_PAUSE = "app.quire.reader.tts.PLAY_PAUSE"
  const val ACTION_NEXT = "app.quire.reader.tts.NEXT"
  const val ACTION_PREV = "app.quire.reader.tts.PREV"
  const val ACTION_STOP = "app.quire.reader.tts.STOP"

  private val main = Handler(Looper.getMainLooper())
  private lateinit var app: Context
  private var tts: TextToSpeech? = null
  @Volatile private var ready = false
  private var failed = false
  private val whenReady = ArrayList<() -> Unit>()

  private val unfinished = LinkedHashMap<String, Req>() // JS id -> request, in speaking order
  @Volatile private var gen = 0
  @Volatile var paused = false
  @Volatile var active = false // a read-aloud session exists (the service is, or is about to be, in the foreground)
  private var title = "Read aloud"
  private var subtitle = ""
  private var sleepTask: Runnable? = null
  private var idleTask: Runnable? = null
  private var resumeOnGain = false
  private var session: MediaSession? = null
  private var focus: AudioFocusRequest? = null
  private var noisyRegistered = false

  /** Set by the plugin: delivers an event object to Rust. */
  @Volatile var sink: ((JSObject) -> Unit)? = null

  private fun emit(o: JSObject) {
    for (k in arrayOf("start", "end")) if (!o.has(k)) o.put(k, 0)
    if (!o.has("error")) o.put("error", "")
    sink?.invoke(o.put("kind", "tts"))
  }
  private fun remote(action: String, reason: String? = null) {
    val o = JSObject().put("kind", "ttsRemote").put("action", action)
    if (reason != null) o.put("reason", reason)
    sink?.invoke(o)
  }

  fun init(ctx: Context) {
    if (tts != null || failed) return
    app = ctx.applicationContext
    tts = TextToSpeech(app) { status ->
      synchronized(this) {
        if (status == TextToSpeech.SUCCESS) {
          ready = true
          tts?.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
          tts?.setOnUtteranceProgressListener(listener)
        } else {
          failed = true
        }
        val todo = ArrayList(whenReady)
        whenReady.clear()
        todo.forEach { it() }
      }
    }
  }

  private fun onReady(block: () -> Unit) {
    synchronized(this) {
      if (ready || failed) block() else whenReady.add(block)
    }
  }

  // ---- voices --------------------------------------------------------------------------------------------------------

  /** Calls [done] with { available, voices: [{uri, name, lang, local, isDefault}] } once the engine is up. */
  fun info(done: (JSObject) -> Unit) = onReady {
    val o = JSObject()
    val arr = JSArray()
    val t = tts
    if (!ready || t == null) {
      done(o.put("available", false).put("voices", arr))
      return@onReady
    }
    val def = try { t.defaultVoice?.name } catch (_: Exception) { null }
    val seen = HashMap<String, Int>()
    for (v in (try { t.voices } catch (_: Exception) { null }) ?: emptySet<Voice>()) {
      if (v.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true) continue
      val lang = v.locale.toLanguageTag()
      val n = (seen[lang] ?: 0) + 1
      seen[lang] = n
      arr.put(
        JSObject().put("uri", v.name).put("name", "${v.locale.getDisplayName(Locale.ENGLISH)} ${n}${if (v.isNetworkConnectionRequired) " (online)" else ""}")
          .put("lang", lang).put("local", !v.isNetworkConnectionRequired).put("isDefault", v.name == def)
      )
    }
    done(o.put("available", true).put("voices", arr))
  }

  // ---- queue ---------------------------------------------------------------------------------------------------------

  fun speak(ctx: Context, r: Req) {
    init(ctx)
    synchronized(unfinished) { unfinished[r.id] = r }
    idleTask?.let { main.removeCallbacks(it) }
    if (!active) startSession(ctx)
    if (!paused) onReady { speakNative(r) }
  }

  private fun speakNative(r: Req) {
    val t = tts ?: return
    if (!ready) return
    r.voice?.let { name -> t.voices?.firstOrNull { it.name == name }?.let { t.voice = it } }
      ?: r.lang?.let { l -> try { t.language = Locale.forLanguageTag(l) } catch (_: Exception) {} }
    t.setSpeechRate(r.rate)
    t.setPitch(r.pitch)
    requestFocus()
    if (t.speak(r.text, TextToSpeech.QUEUE_ADD, Bundle(), "$gen:${r.id}") != TextToSpeech.SUCCESS) {
      emit(JSObject().put("event", "error").put("id", r.id).put("error", "synthesis-failed"))
    }
  }

  fun pause(fromFocus: Boolean = false) {
    if (paused || !active) return
    paused = true
    gen++
    tts?.stop()
    if (!fromFocus) resumeOnGain = false
    update()
  }

  fun resume() {
    if (!paused || !active) return
    paused = false
    resumeOnGain = false
    val todo = synchronized(unfinished) { ArrayList(unfinished.values) }
    onReady { todo.forEach { speakNative(it) } }
    update()
  }

  /** Flush the queue. The session lingers a moment: a skip or a speed change cancels and speaks again right away. */
  fun cancel() {
    gen++
    paused = false
    synchronized(unfinished) { unfinished.clear() }
    tts?.stop()
    update()
    scheduleIdleStop(3_000)
  }

  /** Flush and end the session now (stop button, sleep timer). */
  fun hardStop() {
    cancel()
    endSession()
  }

  fun setMeta(t: String, s: String) {
    title = t.ifEmpty { "Read aloud" }
    subtitle = s
    update()
  }

  /** Stop speaking in [minutes] (null or <= 0 clears the timer). The frontend hears a `stop` remote with reason "sleep". */
  fun sleep(minutes: Double?) {
    sleepTask?.let { main.removeCallbacks(it) }
    sleepTask = null
    if (minutes == null || minutes <= 0) return
    val r = Runnable {
      sleepTask = null
      hardStop()
      remote("stop", "sleep")
    }
    sleepTask = r
    main.postDelayed(r, (minutes * 60_000).toLong())
  }

  private val listener = object : UtteranceProgressListener() {
    private fun parse(uid: String?): Pair<Boolean, String>? {
      uid ?: return null
      val i = uid.indexOf(':')
      if (i < 0) return null
      return Pair(uid.substring(0, i).toIntOrNull() == gen, uid.substring(i + 1))
    }

    override fun onStart(uid: String?) {
      val (live, id) = parse(uid) ?: return
      if (live) emit(JSObject().put("event", "start").put("id", id))
    }

    override fun onRangeStart(uid: String?, start: Int, end: Int, frame: Int) {
      val (live, id) = parse(uid) ?: return
      if (live) emit(JSObject().put("event", "range").put("id", id).put("start", start).put("end", end))
    }

    override fun onDone(uid: String?) {
      val (live, id) = parse(uid) ?: return
      if (!live) return
      val empty = synchronized(unfinished) { unfinished.remove(id); unfinished.isEmpty() }
      emit(JSObject().put("event", "end").put("id", id))
      if (empty) scheduleIdleStop(20_000)
    }

    @Deprecated("Deprecated in Java")
    override fun onError(uid: String?) = onError(uid, -1)

    override fun onError(uid: String?, code: Int) {
      val (live, id) = parse(uid) ?: return
      if (!live) return
      synchronized(unfinished) { unfinished.remove(id) }
      emit(JSObject().put("event", "error").put("id", id).put("error", "synthesis-failed"))
    }

    override fun onStop(uid: String?, interrupted: Boolean) {} // we start every stop ourselves
  }

  /** The text ran out: leave the foreground a little later (JS may still be fetching the next chunks). */
  private fun scheduleIdleStop(ms: Long) {
    idleTask?.let { main.removeCallbacks(it) }
    val r = Runnable { if (synchronized(unfinished) { unfinished.isEmpty() }) endSession() }
    idleTask = r
    main.postDelayed(r, ms)
  }

  // ---- session: service, MediaSession, focus, noisy ----------------------------------------------------------------

  private fun startSession(ctx: Context) {
    active = true
    val s = session ?: MediaSession(app, "Quire read-aloud").also {
      it.setCallback(object : MediaSession.Callback() {
        override fun onPlay() { resume(); remote("resume") }
        override fun onPause() { pause(); remote("pause") }
        override fun onSkipToNext() = remote("next")
        override fun onSkipToPrevious() = remote("prev")
        override fun onStop() { hardStop(); remote("stop") }
      })
      @Suppress("DEPRECATION") it.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
      session = it
    }
    s.isActive = true
    update()
    if (!noisyRegistered) {
      app.registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
      noisyRegistered = true
    }
    try {
      ctx.startForegroundService(Intent(ctx, TtsService::class.java))
    } catch (e: Exception) {
      android.util.Log.w("Quire", "tts foreground service: $e") // speech still works, just not in the foreground
    }
  }

  private fun endSession() {
    active = false
    resumeOnGain = false
    idleTask?.let { main.removeCallbacks(it) }
    sleepTask?.let { main.removeCallbacks(it) }
    sleepTask = null
    session?.isActive = false
    abandonFocus()
    if (noisyRegistered) {
      try { app.unregisterReceiver(noisy) } catch (_: Exception) {}
      noisyRegistered = false
    }
    TtsService.instance?.end()
  }

  private val noisy = object : BroadcastReceiver() {
    override fun onReceive(c: Context?, i: Intent?) {
      if (active && !paused) {
        pause()
        remote("pause")
      }
    }
  }

  private fun requestFocus() {
    if (focus != null) return
    val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val f = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
      .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
      .setWillPauseWhenDucked(false) // the system ducks us for notifications by itself
      .setOnAudioFocusChangeListener({ change -> main.post { onFocus(change) } }, main)
      .build()
    focus = f
    am.requestAudioFocus(f)
  }

  private fun abandonFocus() {
    val f = focus ?: return
    focus = null
    (app.getSystemService(Context.AUDIO_SERVICE) as AudioManager).abandonAudioFocusRequest(f)
  }

  private fun onFocus(change: Int) {
    if (!active) return
    when (change) {
      AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (!paused) {
        resumeOnGain = true
        pause(fromFocus = true)
        remote("pause")
      }
      AudioManager.AUDIOFOCUS_LOSS -> if (!paused) {
        pause()
        remote("pause")
      }
      AudioManager.AUDIOFOCUS_GAIN -> if (paused && resumeOnGain) {
        resume()
        remote("resume")
      }
    }
  }

  // ---- notification --------------------------------------------------------------------------------------------------

  private fun update() {
    val s = session ?: return
    val playing = !paused
    s.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title).putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle).build())
    s.setPlaybackState(
      PlaybackState.Builder()
        .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP)
        .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
        .build()
    )
    val svc = TtsService.instance ?: return
    (app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, buildNotification(svc))
  }

  fun buildNotification(ctx: Context): Notification {
    val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    if (nm.getNotificationChannel(CHANNEL) == null) {
      nm.createNotificationChannel(NotificationChannel(CHANNEL, "Read aloud", NotificationManager.IMPORTANCE_LOW).also { it.setShowBadge(false) })
    }
    fun act(action: String, icon: Int, label: String): Notification.Action {
      val pi = PendingIntent.getService(ctx, action.hashCode(), Intent(ctx, TtsService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
      return Notification.Action.Builder(Icon.createWithResource(ctx, icon), label, pi).build()
    }
    val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
    val b = Notification.Builder(ctx, CHANNEL)
      .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
      .setContentTitle(title).setContentText(subtitle.ifEmpty { "Reading aloud" })
      .setContentIntent(open).setOnlyAlertOnce(true).setOngoing(!paused).setVisibility(Notification.VISIBILITY_PUBLIC)
      .addAction(act(ACTION_PREV, android.R.drawable.ic_media_previous, "Previous"))
      .addAction(if (paused) act(ACTION_PLAY_PAUSE, android.R.drawable.ic_media_play, "Play") else act(ACTION_PLAY_PAUSE, android.R.drawable.ic_media_pause, "Pause"))
      .addAction(act(ACTION_NEXT, android.R.drawable.ic_media_next, "Next"))
      .addAction(act(ACTION_STOP, android.R.drawable.ic_menu_close_clear_cancel, "Stop"))
    val style = Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2)
    session?.let { style.setMediaSession(it.sessionToken) }
    return b.setStyle(style).build()
  }

  /** Notification buttons. */
  fun onAction(action: String?) {
    when (action) {
      ACTION_PLAY_PAUSE -> if (paused) { resume(); remote("resume") } else { pause(); remote("pause") }
      ACTION_NEXT -> remote("next")
      ACTION_PREV -> remote("prev")
      ACTION_STOP -> { hardStop(); remote("stop") }
    }
  }
}

class TtsService : Service() {
  companion object {
    @Volatile var instance: TtsService? = null
  }

  override fun onBind(i: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    instance = this
    if (!Tts.active) { // a stale notification button after the session ended
      stopSelf()
      return START_NOT_STICKY
    }
    val n = Tts.buildNotification(this)
    if (Build.VERSION.SDK_INT >= 29) startForeground(Tts.NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(Tts.NOTIF_ID, n)
    Tts.onAction(intent?.action)
    return START_NOT_STICKY
  }

  fun end() {
    stopForeground(STOP_FOREGROUND_REMOVE)
    stopSelf()
  }

  override fun onDestroy() {
    instance = null
    super.onDestroy()
  }
}
