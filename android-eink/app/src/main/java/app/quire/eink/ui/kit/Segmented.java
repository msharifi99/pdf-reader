package app.quire.eink.ui.kit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

/**
 * Segmented control: 56 px, 2 px ink border, radius 8, cells divided by 1 px ink, selected cell inverted.
 * A cell is a String (label, Inter 500 18), an Integer (R.drawable.ic_* icon) or a {@link Glyph} (code-drawn, 28-40 px).
 */
public class Segmented extends Ctl {
    public interface Glyph { void draw(Canvas c, float cx, float cy, int color); }
    public interface OnSelect { void onSelect(int index); }

    protected final Object[] cells;
    protected float[] weights;
    protected boolean[] off;
    protected int sel = -1;
    protected OnSelect listener;
    private final float[] edges;
    private final Path clip = new Path();
    private final RectF rr = new RectF();
    protected final Paint pMed, pReg;

    public static Segmented text(Context c, String... labels) { return new Segmented(c, (Object[]) labels); }
    public static Segmented icons(Context c, int... res) {
        Object[] o = new Object[res.length];
        for (int i = 0; i < o.length; i++) o[i] = Integer.valueOf(res[i]);
        return new Segmented(c, o);
    }
    public static Segmented glyphs(Context c, Glyph... g) { return new Segmented(c, (Object[]) g); }

    /** Mixed cells (String / Integer icon / Glyph). */
    public Segmented(Context c, Object... cells) {
        super(c);
        this.cells = cells;
        weights = new float[cells.length];
        java.util.Arrays.fill(weights, 1f);
        off = new boolean[cells.length];
        edges = new float[cells.length + 1];
        pMed = Ink.paint(c, Ink.T_META_MED);
        pMed.setTextAlign(Paint.Align.CENTER);
        pReg = Ink.paint(c, Ink.T_META);
        pReg.setColor(Ink.INK);
        pReg.setTextAlign(Paint.Align.CENTER);
    }

    public Segmented setWeights(float... w) { weights = w; requestLayout(); return this; }
    public Segmented setOnSelect(OnSelect l) { listener = l; return this; }
    public void setSelectedIndex(int i) { sel = i; invalidate(); }
    public int getSelectedIndex() { return sel; }
    public void setCellEnabled(int i, boolean on) { off[i] = !on; invalidate(); }

    protected boolean selectable(int i) { return true; }
    protected Paint paintFor(int i) { return pMed; }

    @Override protected void onMeasure(int w, int h) {
        float tot = 0, per = 0;
        for (int i = 0; i < cells.length; i++) {
            tot += weights[i];
            float nat = cells[i] instanceof String ? paintFor(i).measureText((String) cells[i]) + 2 * Ink.px(18) : Ink.px(Ink.TARGET);
            per = Math.max(per, nat / weights[i]);
        }
        setMeasuredDimension(fit(Math.round(per * tot), w), fit(Ink.px(Ink.SEG_H), h));
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        float tot = 0;
        for (float f : weights) tot += f;
        float x = 0;
        for (int i = 0; i < cells.length; i++) { edges[i] = Math.round(x); x += w * weights[i] / tot; }
        edges[cells.length] = w;
        clip.reset();
        float r = Ink.px(Ink.R_SEG);
        rr.set(0, 0, w, h);
        clip.addRoundRect(rr, r, r, Path.Direction.CW);
    }

    protected int cellAt(float x) {
        for (int i = 0; i < cells.length; i++) if (x < edges[i + 1]) return i;
        return cells.length - 1;
    }

    @Override public boolean canPress(float x, float y) { int i = cellAt(x); return !off[i] && selectable(i); }

    @Override public void tap(float x, float y) {
        int i = cellAt(x);
        sel = i;
        if (listener != null) listener.onSelect(i);
        performClick();
    }

    @Override protected void paint(Canvas c, int w, int h, boolean inv) {
        float rad = Ink.px(Ink.R_SEG), bw = Ink.px(Ink.W_STRONG);
        Ink.box(c, 0, 0, w, h, rad, 0, 0, Ink.PAPER);
        int pressedCell = inv ? cellAt(press.x0) : -1;
        c.save();
        c.clipPath(clip);
        for (int i = 0; i < cells.length; i++) {
            if (inv(i, pressedCell)) Ink.rect(c, edges[i], 0, edges[i + 1], h, Ink.INK);
            if (i > 0) Ink.rect(c, edges[i], 0, edges[i] + Ink.px(Ink.W_HAIR), h, Ink.INK);
        }
        c.restore();
        Ink.box(c, 0, 0, w, h, rad, bw, Ink.INK, 0);
        for (int i = 0; i < cells.length; i++) {
            int fg = inv(i, pressedCell) ? Ink.PAPER : off[i] ? Ink.GRAY : Ink.INK;
            float cx = (edges[i] + edges[i + 1]) / 2f, cy = h / 2f;
            Object o = cells[i];
            if (o instanceof String) { Paint p = paintFor(i); p.setColor(fg); c.drawText((String) o, cx, Ink.baseline(p, cy), p); }
            else if (o instanceof Integer) Icons.draw(c, getContext(), (Integer) o, cx, cy, fg);
            else ((Glyph) o).draw(c, cx, cy, fg);
        }
    }

    private boolean inv(int i, int pressedCell) { return (i == sel) != (i == pressedCell); }
}
