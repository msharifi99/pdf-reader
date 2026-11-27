package app.quire.eink.ui.kit;

import android.content.Context;
import android.graphics.Canvas;
import android.view.MotionEvent;
import android.view.View;

/** Base of the custom-drawn, pressable kit controls. Subclasses implement {@link #paint}; clicks go to OnClickListener. */
public abstract class Ctl extends View implements Press.Owner {
    final Press press;

    protected Ctl(Context c) { this(c, true); }

    /** visual=false: no pressed inversion of this view (switches, whose row shows it). */
    protected Ctl(Context c, boolean visual) {
        super(c);
        press = new Press(this, this, visual);
        setBackgroundDrawable(null);
        setSoundEffectsEnabled(false);
        setHapticFeedbackEnabled(false);
        setFocusable(false);
        setWillNotDraw(false);
    }

    /** Subclasses draw the control; inv = pressed (draw inverted). */
    protected abstract void paint(Canvas c, int w, int h, boolean inv);

    @Override protected final void onDraw(Canvas c) {
        if (Press.trace && press.down && Press.downAt != 0) {
            android.util.Log.i("KitPress", "down->draw " + (android.os.SystemClock.uptimeMillis() - Press.downAt) + " ms");
            Press.downAt = 0;
        }
        paint(c, getWidth(), getHeight(), press.down);
    }

    @Override public boolean onTouchEvent(MotionEvent e) { return press.onTouch(e, isEnabled()); }

    @Override public boolean canPress(float x, float y) { return true; }

    /** Default tap = click listener. Multi-part controls override and use x/y. */
    @Override public void tap(float x, float y) { performClick(); }

    @Override public void setEnabled(boolean on) { super.setEnabled(on); invalidate(); }
    @Override public void setSelected(boolean on) { super.setSelected(on); invalidate(); }

    /** Desired size in device px, honouring exact/at-most specs. */
    protected static int fit(int desired, int spec) {
        int mode = MeasureSpec.getMode(spec), size = MeasureSpec.getSize(spec);
        if (mode == MeasureSpec.EXACTLY) return size;
        if (mode == MeasureSpec.AT_MOST) return Math.min(desired, size);
        return desired;
    }
}
