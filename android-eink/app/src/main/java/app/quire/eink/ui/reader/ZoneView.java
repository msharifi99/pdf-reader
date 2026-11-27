package app.quire.eink.ui.reader;

import android.content.Context;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;

import app.quire.eink.ui.kit.Ink;

/**
 * A custom-drawn view with a few tap zones (keypad keys, bottom-bar buttons). Same press rules as the kit (DESIGN 2.6):
 * DOWN inverts the zone (FAST), UP inside runs it, moving > 16 px or leaving the zone cancels. Subclasses draw
 * pressed(z) inverted and implement the three zone methods.
 */
abstract class ZoneView extends View {
    private int down = -1;
    private float x0, y0;
    private final Rect tmp = new Rect();
    private final Runnable settle = new Runnable() {
        @Override public void run() { if (getWindowToken() != null) Ink.refresh(ZoneView.this, Ink.PARTIAL, new Rect(0, 0, getWidth(), getHeight())); }
    };

    ZoneView(Context c) {
        super(c);
        setWillNotDraw(false);
        setBackgroundDrawable(null);
        setSoundEffectsEnabled(false);
        setHapticFeedbackEnabled(false);
    }

    /** Zone index under (x, y), or -1. */
    protected abstract int zoneAt(float x, float y);
    protected abstract void zoneRect(int zone, Rect out);
    protected abstract void onZone(int zone);
    protected boolean zoneEnabled(int zone) { return true; }
    protected final boolean pressed(int zone) { return zone == down; }

    @Override public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                x0 = x; y0 = y;
                int z = zoneAt(x, y);
                if (z >= 0 && zoneEnabled(z)) { down = z; zoneRect(z, tmp); Ink.refresh(this, Ink.FAST, tmp); }
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                if (down >= 0 && (Math.abs(x - x0) > Ink.px(Ink.PRESS_SLOP) || Math.abs(y - y0) > Ink.px(Ink.PRESS_SLOP) || zoneAt(x, y) != down)) release(false);
                return true;
            case MotionEvent.ACTION_UP:
                if (down >= 0) release(true);
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (down >= 0) release(false);
                return true;
        }
        return true;
    }

    private void release(boolean fire) {
        int z = down;
        down = -1;
        zoneRect(z, tmp);
        removeCallbacks(settle);
        if (fire) { Ink.refresh(this, Ink.PARTIAL, tmp); onZone(z); return; }   // the page turn must not draw in A2
        Ink.refresh(this, Ink.FAST, tmp);
        postDelayed(settle, 250);
    }
}
