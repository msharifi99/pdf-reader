package app.quire.eink.ui.common;

import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import app.quire.eink.ui.kit.Ink;

/**
 * Long-press (500 ms, DESIGN 2.6) for kit views. Call track(e) from onTouchEvent before super. When it fires, the view
 * gets an ACTION_CANCEL (so the kit's pressed inversion is restored) and then the action runs.
 */
public final class LongPress {
    private final View v;
    private final Runnable action;
    private float x0, y0;
    private final Runnable fire = new Runnable() {
        @Override public void run() {
            long t = SystemClock.uptimeMillis();
            MotionEvent c = MotionEvent.obtain(t, t, MotionEvent.ACTION_CANCEL, x0, y0, 0);
            v.onTouchEvent(c);
            c.recycle();
            action.run();
        }
    };

    public LongPress(View v, Runnable action) { this.v = v; this.action = action; }

    public void track(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                x0 = e.getX(); y0 = e.getY();
                v.postDelayed(fire, ViewConfiguration.getLongPressTimeout());
                break;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(e.getX() - x0) > Ink.px(Ink.PRESS_SLOP) || Math.abs(e.getY() - y0) > Ink.px(Ink.PRESS_SLOP)) v.removeCallbacks(fire);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                v.removeCallbacks(fire);
                break;
        }
    }
}
