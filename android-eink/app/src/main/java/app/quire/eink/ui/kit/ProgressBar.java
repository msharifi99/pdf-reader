package app.quire.eink.ui.kit;

import android.content.Context;
import android.graphics.Canvas;
import android.view.View;

/** 4 px high bar: gray track, ink fill. Width comes from layout (e.g. 220 px in the hero). */
public class ProgressBar extends View {
    private float value;

    public ProgressBar(Context c) { super(c); }
    public void setProgress(float f) { value = Math.max(0f, Math.min(1f, f)); invalidate(); }

    @Override protected void onMeasure(int w, int h) {
        int ms = MeasureSpec.getSize(w);
        setMeasuredDimension(MeasureSpec.getMode(w) == MeasureSpec.UNSPECIFIED ? Ink.px(220) : ms, Ink.px(4));
    }

    @Override protected void onDraw(Canvas c) { draw(c, 0, 0, getWidth(), value); }

    /** Draw a bar at (x, y) of width w; also usable from other views' onDraw (list rows). */
    public static void draw(Canvas c, float x, float y, float w, float fraction) {
        float h = Ink.px(4);
        Ink.rect(c, x, y, x + w, y + h, Ink.GRAY);
        Ink.rect(c, x, y, x + w * fraction, y + h, Ink.INK);
    }

    /** Cover progress strip: 6 px paper band on the cover's bottom edge, 1 px ink top rule, ink fill. */
    public static void drawCoverStrip(Canvas c, float left, float bottom, float w, float fraction) {
        float h = Ink.px(6);
        Ink.rect(c, left, bottom - h, left + w, bottom, Ink.PAPER);
        Ink.rect(c, left, bottom - h, left + w, bottom - h + Ink.px(1), Ink.INK);
        Ink.rect(c, left, bottom - h + Ink.px(1), left + w * fraction, bottom, Ink.INK);
    }
}
