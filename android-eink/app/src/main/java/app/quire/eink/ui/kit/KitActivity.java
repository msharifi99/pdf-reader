package app.quire.eink.ui.kit;

import android.app.Activity;
import android.content.Intent;
import android.view.KeyEvent;

import app.quire.eink.eink.Keys;

/**
 * Optional base for kit screens: owns the overlay stack, routes BACK (popover, sheet or dialog first) and the hardware
 * page keys (to {@link #keyPager} when no overlay is open), and switches Activity transitions off.
 */
public abstract class KitActivity extends Activity {
    public final Overlays overlays = new Overlays(this);
    /** The paged view in front; page keys turn it. */
    protected Pager keyPager;

    /** BACK with no overlay open. Return true if handled (e.g. hide chrome); false = finish(). */
    protected boolean onBack() { return false; }

    @Override public void onBackPressed() {
        if (overlays.back() || onBack()) return;
        finish();
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent e) {
        if (overlays.eatsKey(keyCode)) return true;
        if (keyPager != null && keyPager.onKey(keyCode, e)) return true;
        return super.onKeyDown(keyCode, e);
    }

    @Override public boolean onKeyUp(int keyCode, KeyEvent e) {
        if (Keys.pageDelta(keyCode) != 0 && (overlays.isOpen() || keyPager != null)) return true;
        return super.onKeyUp(keyCode, e);
    }

    @Override public void startActivity(Intent i) { super.startActivity(i); overridePendingTransition(0, 0); }
    @Override public void finish() { super.finish(); overridePendingTransition(0, 0); }
}
