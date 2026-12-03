package app.quire.reader

import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.graphics.Color
import android.graphics.Rect
import android.view.ActionMode
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewParent
import android.view.WindowManager
import android.webkit.WebView
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : TauriActivity() {
  companion object {
    /** The theme's --bg before the first theme change: the two splash colours of DESIGN 2.7. */
    fun defaultBackground(c: Context): Int =
      if ((c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES) 0xFF1B1C1F.toInt() else 0xFFFDF6E3.toInt()
  }

  // The back button goes to the frontend (BackPressed event), never straight to the webview history or a close.
  override val handleBackNavigation: Boolean = false

  /**
   * Predictive back (enableOnBackInvokedCallback): the gesture's start/progress/cancel become events so the frontend can
   * animate; a commit is the plain back press. Disabled (see `android_back_intercept`) the system handles back itself.
   */
  val backCallback = object : OnBackPressedCallback(true) {
    override fun handleOnBackStarted(backEvent: BackEventCompat) {
      QuirePlugin.instance?.pushBackGesture("start", backEvent.progress.toDouble(), backEvent.swipeEdge)
    }

    override fun handleOnBackProgressed(backEvent: BackEventCompat) {
      QuirePlugin.instance?.pushBackGesture("progress", backEvent.progress.toDouble(), backEvent.swipeEdge)
    }

    override fun handleOnBackCancelled() {
      QuirePlugin.instance?.pushBackGesture("cancel")
    }

    override fun handleOnBackPressed() {
      val p = QuirePlugin.instance
      if (p != null) {
        p.pushBackGesture("commit")
        p.pushBack()
      } else moveTaskToBack(true)
    }
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    // Before anything paints: the last theme's background, so a dark theme never flashes white.
    val bg = getSharedPreferences("quire_native", MODE_PRIVATE).getInt("bg", defaultBackground(this))
    window.setBackgroundDrawable(ColorDrawable(bg))
    // Content may extend into the display cutout (the reader hides the bars); insets still arrive as --safe-*.
    window.attributes = window.attributes.also {
      it.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }
    enableEdgeToEdge()
    // ...and the last theme's bar icons and navigation colour (enableEdgeToEdge follows the system theme, not Quire's)
    getSharedPreferences("quire_native", MODE_PRIVATE).let { p ->
      if (p.contains("statusLight")) WindowInsetsControllerCompat(window, window.decorView).let {
        it.isAppearanceLightStatusBars = p.getBoolean("statusLight", false)
        it.isAppearanceLightNavigationBars = p.getBoolean("navLight", false)
      }
      window.navigationBarColor = p.getInt("navColor", Color.TRANSPARENT)
      if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
    }
    super.onCreate(savedInstanceState)
    onBackPressedDispatcher.addCallback(this, backCallback)
  }

  override fun onWebViewCreate(webView: WebView) {
    web = webView
    WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
    webView.setBackgroundColor(getSharedPreferences("quire_native", MODE_PRIVATE).getInt("bg", defaultBackground(this)))
  }

  // With interception off (Library root) the system's default back would finish the activity, and tearing the Rust runtime
  // down aborts the process (FORTIFY: destroyed mutex). Leave for the home screen instead: the app keeps running (sync, read-aloud).
  @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
  override fun onBackPressed() {
    if (backCallback.isEnabled) super.onBackPressed() else moveTaskToBack(true)
  }

  private var web: WebView? = null
  private var wrapping = false

  /**
   * Quire draws its own selection menu: the WebView's floating ActionMode is restarted with a callback whose menu is always
   * empty (no toolbar), which keeps the selection handles and the magnifier.
   */
  override fun onWindowStartingActionMode(callback: ActionMode.Callback, type: Int): ActionMode? {
    val w = web
    if (wrapping || w == null || type != ActionMode.TYPE_FLOATING) return super.onWindowStartingActionMode(callback, type)
    wrapping = true
    try {
      return (window.decorView as ViewParent).startActionModeForChild(w, NoMenu(callback), type)
    } finally {
      wrapping = false
    }
  }

  private class NoMenu(private val c: ActionMode.Callback) : ActionMode.Callback2() {
    override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean = c.onCreateActionMode(mode, menu).also { menu.clear() }
    override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = c.onPrepareActionMode(mode, menu).also { menu.clear() }
    override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean = c.onActionItemClicked(mode, item)
    override fun onDestroyActionMode(mode: ActionMode) = c.onDestroyActionMode(mode)
    override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
      if (c is ActionMode.Callback2) c.onGetContentRect(mode, view, outRect) else super.onGetContentRect(mode, view, outRect)
    }
  }

  override fun dispatchKeyEvent(event: KeyEvent): Boolean {
    val up = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP
    if (up || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
      val first = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0
      if (QuirePlugin.instance?.onVolumeKey(up, first) == true) return true
    }
    return super.dispatchKeyEvent(event)
  }
}
