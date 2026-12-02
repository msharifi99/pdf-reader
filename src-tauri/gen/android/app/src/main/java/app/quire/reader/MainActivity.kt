package app.quire.reader

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge

class MainActivity : TauriActivity() {
  // The back button goes to the frontend (BackPressed event), never straight to the webview history or a close.
  override val handleBackNavigation: Boolean = false

  override fun onCreate(savedInstanceState: Bundle?) {
    enableEdgeToEdge()
    super.onCreate(savedInstanceState)
    onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
      override fun handleOnBackPressed() {
        val p = QuirePlugin.instance
        if (p != null) p.pushBack() else moveTaskToBack(true)
      }
    })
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
