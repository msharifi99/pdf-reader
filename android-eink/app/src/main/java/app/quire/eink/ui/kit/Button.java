package app.quire.eink.ui.kit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/**
 * Primary (ink fill, one per view), secondary (2 px ink border) and text (no box, 64 px target) buttons.
 * Use the factories: Button.primary(ctx, "Resume", l).
 */
public class Button extends Ctl {
    public static final int PRIMARY = 0, SECONDARY = 1, TEXT = 2;
    private final int kind;
    private String label;
    private int minW;
    private final Paint p;

    public static Button primary(Context c, String label, View.OnClickListener l) { return new Button(c, PRIMARY, label, l); }
    public static Button secondary(Context c, String label, View.OnClickListener l) { return new Button(c, SECONDARY, label, l); }
    public static Button text(Context c, String label, View.OnClickListener l) { return new Button(c, TEXT, label, l); }

    public Button(Context c, int kind, String label, View.OnClickListener l) {
        super(c);
        this.kind = kind;
        this.label = label;
        p = Ink.paint(c, Ink.T_BODY_MED);
        p.setTextAlign(Paint.Align.CENTER);
        if (l != null) setOnClickListener(l);
    }

    /** Change the label ("Opening..."). Relayouts. */
    public void setLabel(String s) { label = s; requestLayout(); invalidate(); }
    public void setMinWidth(int designPx) { minW = Ink.px(designPx); requestLayout(); }

    @Override protected void onMeasure(int w, int h) {
        int want = Math.max(minW, Math.round(p.measureText(label)) + 2 * Ink.px(24));
        setMeasuredDimension(fit(want, w), fit(Ink.px(kind == TEXT ? Ink.TARGET : Ink.BUTTON_H), h));
    }

    @Override protected void paint(Canvas c, int w, int h, boolean inv) {
        boolean on = isEnabled();
        int fg, bg, border;
        if (kind == PRIMARY) { boolean solid = !inv; bg = solid ? Ink.INK : Ink.PAPER; fg = on ? (solid ? Ink.PAPER : Ink.INK) : Ink.GRAY; border = solid ? 0 : Ink.INK; }
        else if (kind == SECONDARY) { bg = inv ? Ink.INK : Ink.PAPER; fg = on ? (inv ? Ink.PAPER : Ink.INK) : Ink.GRAY; border = Ink.INK; }
        else { bg = inv ? Ink.INK : 0; fg = on ? (inv ? Ink.PAPER : Ink.INK) : Ink.GRAY; border = 0; }
        if (kind == TEXT) {
            if (inv) Ink.rect(c, 0, 0, w, h, Ink.INK);
        } else {
            float r = Ink.px(Ink.R_BUTTON);
            Ink.box(c, 0, 0, w, h, r, border != 0 ? Ink.px(Ink.W_STRONG) : 0, border, bg);
        }
        p.setColor(fg);
        c.drawText(label, w / 2f, Ink.baseline(p, h / 2f), p);
    }
}
