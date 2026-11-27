package app.quire.eink.ui.kit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/**
 * Pill, 44 px high drawn inside a 64 px tall target view (so chip rows have a 64 px pitch, or overlap the views by 10 px).
 * Selected (View.setSelected) = inverted. The screen decides what selecting means.
 */
public class Chip extends Ctl {
    private String label;
    private int icon;
    private final Paint p;

    public Chip(Context c, String label, View.OnClickListener l) { this(c, label, 0, l); }

    /** icon = R.drawable.ic_* drawn before the label (sort chip), or 0. */
    public Chip(Context c, String label, int icon, View.OnClickListener l) {
        super(c);
        this.label = label;
        this.icon = icon;
        p = Ink.paint(c, Ink.T_META);
        p.setColor(Ink.INK);
        if (l != null) setOnClickListener(l);
    }

    public void setLabel(String s) { label = s; requestLayout(); invalidate(); }

    @Override protected void onMeasure(int w, int h) {
        int want = Math.round(p.measureText(label)) + 2 * Ink.px(18) + (icon != 0 ? Ink.px(32 + 8) : 0);
        setMeasuredDimension(fit(want, w), fit(Ink.px(Ink.TARGET), h));
    }

    @Override protected void paint(Canvas c, int w, int h, boolean inv) {
        boolean filled = isSelected() != inv;
        float ch = Ink.px(Ink.CHIP_H), top = (h - ch) / 2f;
        Ink.box(c, 0, top, w, top + ch, ch / 2f, filled ? 0 : Ink.px(Ink.W_HAIR), Ink.INK2, filled ? Ink.INK : Ink.PAPER);
        int fg = filled ? Ink.PAPER : isEnabled() ? Ink.INK : Ink.GRAY;
        p.setColor(fg);
        float x = Ink.px(18);
        if (icon != 0) { Icons.draw(c, getContext(), icon, x + Ink.px(16), h / 2f, fg); x += Ink.px(32 + 8); }
        c.drawText(label, x, Ink.baseline(p, h / 2f), p);
    }
}
