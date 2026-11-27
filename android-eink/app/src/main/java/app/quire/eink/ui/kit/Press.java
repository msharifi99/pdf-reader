package app.quire.eink.ui.kit;

import android.view.MotionEvent;
import android.view.View;

/**
 * Pressed-state logic shared by every touchable kit view (DESIGN 2.6): DOWN inverts (FAST), UP inside runs the action,
 * moving more than 16 px or leaving the bounds cancels. The view repaints from {@link #down}.
 */
final class Press {
    interface Owner {
        /** May this point show a pressed state? (false for a stepper's value cell, a disabled cell...) */
        boolean canPress(float x, float y);
        void tap(float x, float y);
    }

    final View v;
    private final Owner owner;
    private final boolean visual;
    /** Debug timing (set by the gallery): last DOWN / UP event times, logged by Ctl.onDraw and the click handlers. */
    static boolean trace;
    static long downAt, upAt;
    boolean down;
    float x0, y0;
    private final Runnable settle = new Runnable() {
        @Override public void run() { if (v.getWindowToken() != null) Ink.refresh(v, Ink.PARTIAL); }
    };

    Press(View v, Owner owner, boolean visual) { this.v = v; this.owner = owner; this.visual = visual; }

    boolean onTouch(MotionEvent e, boolean enabled) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                x0 = e.getX(); y0 = e.getY();
                if (!enabled || !owner.canPress(x0, y0)) return true;   // swallow, no feedback
                down = true;
                if (trace) downAt = e.getEventTime();
                if (visual) Ink.refresh(v, Ink.FAST);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (down) {
                    float s = Ink.px(Ink.PRESS_SLOP);
                    if (Math.abs(e.getX() - x0) > s || Math.abs(e.getY() - y0) > s
                            || e.getX() < 0 || e.getY() < 0 || e.getX() > v.getWidth() || e.getY() > v.getHeight()) cancel();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (down) {
                    down = false;
                    if (trace) upAt = e.getEventTime();
                    if (visual) Ink.refresh(v, Ink.PARTIAL);   // not FAST: the panel mode is sticky, and tap() redraws text
                    owner.tap(x0, y0);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (down) cancel();
                return true;
        }
        return true;
    }

    private void cancel() {
        down = false;
        if (visual) { Ink.refresh(v, Ink.FAST); v.postDelayed(settle, 250); }
    }
}
