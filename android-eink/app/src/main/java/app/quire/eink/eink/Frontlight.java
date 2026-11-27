package app.quire.eink.eink;

import android.content.ContentResolver;
import android.content.Context;
import android.provider.Settings;
import android.util.Log;

/**
 * Frontlight level as 0-100 %. On the Fidibook the light follows the system screen brightness (rk28_bl, inverted PWM),
 * so this writes the system setting: the level stays when you leave Quire, like the vendor's own control.
 * The curve is one hardware step per percent plus a quadratic part: fine steps at the dim end (night reading), and
 * every percent still changes the light.
 */
public final class Frontlight {
    private static final String TAG = "QuireLight";
    // 0 and 1 make the driver write 0, the same value as full brightness (255): ambiguous, so 5 is the floor.
    static final int MIN = 5, MAX = 255;

    private Frontlight() {}

    private static final int Q = MAX - MIN - 100;   // the quadratic part's share of the range

    public static int toValue(int pct) {
        int p = Math.max(0, Math.min(100, pct));
        float f = p / 100f;
        return MIN + p + Math.round(Q * f * f);
    }

    /** Inverse of toValue: solves Q*f^2 + 100*f = value - MIN. */
    public static int toPct(int value) {
        double d = Math.max(0, value - MIN), f = (-100 + Math.sqrt(100.0 * 100 + 4.0 * Q * d)) / (2.0 * Q);
        return (int) Math.max(0, Math.min(100, Math.round(100 * f)));
    }

    public static int get(Context c) {
        return toPct(Settings.System.getInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128));
    }

    /** False when the system refused the write. */
    public static boolean set(Context c, int pct) {
        ContentResolver r = c.getContentResolver();
        try {
            Settings.System.putInt(r, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            Settings.System.putInt(r, Settings.System.SCREEN_BRIGHTNESS, toValue(pct));
            return true;
        } catch (SecurityException e) {
            Log.w(TAG, "brightness write refused: " + e);
            return false;
        }
    }
}
