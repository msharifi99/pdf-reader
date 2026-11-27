package app.quire.eink.ui.kit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;

/** Text tabs (Contents / Bookmarks 3 / Highlights 12): 64 px, equal cells, 4 px ink underline on the selected one, 1 px ink-2 rule. */
public class Tabs extends Ctl {
    private final String[] labels;
    private int sel;
    private Segmented.OnSelect listener;
    private final Paint pMed, pReg;

    public Tabs(Context c, Segmented.OnSelect l, String... labels) {
        super(c);
        this.labels = labels;
        listener = l;
        pMed = Ink.paint(c, Ink.T_BODY_MED);
        pReg = Ink.paint(c, Ink.T_BODY);
        pReg.setColor(Ink.INK2);
        pMed.setTextAlign(Paint.Align.CENTER);
        pReg.setTextAlign(Paint.Align.CENTER);
    }

    public void setLabel(int i, String s) { labels[i] = s; invalidate(); }
    public void setSelectedIndex(int i) { sel = i; invalidate(); }
    public int getSelectedIndex() { return sel; }

    @Override protected void onMeasure(int w, int h) { setMeasuredDimension(fit(Ink.screenW(), w), fit(Ink.px(Ink.TARGET), h)); }

    private int cellAt(float x) { return Math.max(0, Math.min(labels.length - 1, (int) (x * labels.length / getWidth()))); }

    @Override public void tap(float x, float y) {
        int i = cellAt(x);
        if (i != sel) { sel = i; if (listener != null) listener.onSelect(i); }
        performClick();
    }

    @Override protected void paint(Canvas c, int w, int h, boolean inv) {
        float cw = w / (float) labels.length;
        int pressed = inv ? cellAt(press.x0) : -1;
        for (int i = 0; i < labels.length; i++) {
            float l = i * cw, cx = l + cw / 2f;
            boolean dark = i == pressed;
            if (dark) Ink.rect(c, l, 0, l + cw, h - Ink.px(1), Ink.INK);
            Paint p = i == sel ? pMed : pReg;
            p.setColor(dark ? Ink.PAPER : i == sel ? Ink.INK : Ink.INK2);
            c.drawText(labels[i], cx, Ink.baseline(p, (h - Ink.px(4)) / 2f), p);
        }
        Ink.rect(c, 0, h - Ink.px(1), w, h, Ink.INK2);
        Ink.rect(c, sel * cw + Ink.px(24), h - Ink.px(4), (sel + 1) * cw - Ink.px(24), h, Ink.INK);
    }
}
