package app.quire.eink.ui.settings;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

import app.quire.eink.core.Settings;
import app.quire.eink.ui.kit.Ctl;
import app.quire.eink.ui.kit.Ink;

/** Tap-zone picker (DESIGN 4.12): the three layouts drawn large (200 x 270), the chosen one framed with 3 px. */
final class ZonePicker extends Ctl {
    private static final String[] NAMES = {"Left third", "Halves", "Top / bottom"};
    private final Settings st;
    private final Paint pLabel, pZone;

    ZonePicker(Context c, Settings st) {
        super(c, false);
        this.st = st;
        pLabel = Ink.paint(c, Ink.T_META);
        pLabel.setColor(Ink.INK);
        pLabel.setTextAlign(Paint.Align.CENTER);
        pZone = Ink.paint(c, Ink.T_MICRO);
        pZone.setColor(Ink.INK);   // labels sit on tint: ink-2 on tint is not allowed (DESIGN 2.1)
        pZone.setTextAlign(Paint.Align.CENTER);
    }

    @Override protected void onMeasure(int w, int h) { setMeasuredDimension(fit(Ink.screenW(), w), fit(Ink.px(340), h)); }

    /** The "previous page" region of a layout inside a w x h page diagram at (l, t). */
    static RectF prevRect(int mode, boolean mirror, float l, float t, float w, float h) {
        if (mode == Settings.TAP_TOP_BOTTOM) return new RectF(l, t, l + w, t + h / 2f);
        float e = mode == Settings.TAP_HALVES ? w / 2f : w / 3f;
        return mirror ? new RectF(l + w - e, t, l + w, t + h) : new RectF(l, t, l + e, t + h);
    }

    /** Page diagram: gray = back, paper = forward, black box = chrome toggle. */
    static void drawZones(Canvas c, float l, float t, float w, float h, int mode, boolean mirror, float stroke, int prevFill) {
        Ink.rect(c, l, t, l + w, t + h, Ink.PAPER);
        RectF p = prevRect(mode, mirror, l, t, w, h);
        Ink.rect(c, p.left, p.top, p.right, p.bottom, prevFill);
        Ink.rect(c, l + w * 0.334f, t + h * 0.333f, l + w * 0.666f, t + h * 0.667f, Ink.INK);
        Ink.box(c, l, t, l + w, t + h, Ink.px(3), stroke, Ink.INK, 0);
    }

    private float x0() { return Ink.px(32); }
    private float pitch() { return Ink.px(247); }

    @Override public void tap(float x, float y) {
        int i = (int) ((x - x0() + (pitch() - Ink.px(200)) / 2f) / pitch());
        i = Math.max(0, Math.min(2, i));
        if (i != st.tapZones()) {
            st.setTapZones(i);
            Ink.refresh(this, Ink.PARTIAL);
        }
        super.tap(x, y);
    }

    @Override protected void paint(Canvas c, int w, int h, boolean inv) {
        float dw = Ink.px(200), dh = Ink.px(270), top = Ink.px(10);
        boolean mirror = st.tapMirror();
        for (int i = 0; i < 3; i++) {
            float x = x0() + i * pitch();
            boolean sel = st.tapZones() == i;
            drawZones(c, x, top, dw, dh, i, mirror, Ink.px(2), Ink.TINT);
            RectF p = prevRect(i, mirror, x, top, dw, dh);
            float py = i == 2 ? top + dh * 0.2f : top + dh * 0.14f;
            c.drawText("Back", (p.left + p.right) / 2f, Ink.baseline(pZone, py), pZone);
            float nx = i == 2 ? x + dw / 2f : mirror ? (x + p.left) / 2f : (p.right + x + dw) / 2f;
            c.drawText("Next", nx, Ink.baseline(pZone, i == 2 ? top + dh * 0.84f : top + dh * 0.14f), pZone);
            if (sel) Ink.box(c, x - Ink.px(6), top - Ink.px(6), x + dw + Ink.px(6), top + dh + Ink.px(6), Ink.px(6), Ink.px(3), Ink.INK, 0);
            c.drawText(NAMES[i], x + dw / 2f, Ink.baseline(pLabel, top + dh + Ink.px(34)), pLabel);
        }
    }
}
