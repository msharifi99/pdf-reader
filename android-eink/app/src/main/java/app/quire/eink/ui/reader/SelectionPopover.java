package app.quire.eink.ui.reader;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

import app.quire.eink.R;
import app.quire.eink.ui.kit.Icons;
import app.quire.eink.ui.kit.Ink;

/**
 * The selection popover (DESIGN 4.10): four style swatches ("Ab" in each style), a divider, then up to three actions
 * (icon over a small label). 2 px ink border, radius 8, 12 px paper halo. The style of an existing highlight is framed.
 * With no actions it is the bare swatch row (Highlights tab "Change style"). A plain view: the owner places it.
 */
public final class SelectionPopover extends View {
    public static final int NOTE = 0, COPY = 1, SEARCH = 2, DELETE = 3;

    public interface Listener {
        void style(int style);
        void action(int action);
    }

    private static final int[] ICON = {R.drawable.ic_note, R.drawable.ic_copy, R.drawable.ic_search, R.drawable.ic_trash};
    private static final String[] LABEL = {"Note", "Copy", "Search", "Delete"};

    private final int[] actions;
    private final int marked;
    private final Listener listener;
    private final Paint pAb, pLabel;
    private int down = -1;
    private float downX, downY;

    /** marked = style to frame (an existing highlight) or -1. */
    public SelectionPopover(Context c, int marked, int[] actions, Listener l) {
        super(c);
        this.marked = marked; this.actions = actions; this.listener = l;
        setWillNotDraw(false);
        pAb = Ink.paint(c, Ink.T_LITERATA);
        pAb.setTextSize(Ink.pxf(24));
        pLabel = Ink.paint(c, Ink.T_BADGE);
        pLabel.setTextSize(Ink.pxf(15));
        pLabel.setColor(Ink.INK);
        pLabel.setTextAlign(Paint.Align.CENTER);
    }

    public static int halo() { return Ink.px(Ink.HALO); }
    private int bw() { return Ink.px(Ink.W_STRONG); }
    private int swatchW() { return Ink.px(68); }

    /** Width and height including the halo. */
    public int fullWidth() {
        int inner = actions.length == 0 ? 4 * 68 : 694;
        return Ink.px(inner) + 2 * halo();
    }
    public int fullHeight() { return Ink.px(84) + 2 * halo(); }

    @Override protected void onMeasure(int ws, int hs) { setMeasuredDimension(fullWidth(), fullHeight()); }

    private float dividerX() { return halo() + bw() + 4 * swatchW() + Ink.px(4); }

    /** Cell under x: 0..3 swatches, 4.. actions, -1 none. */
    private int cellAt(float x, float y) {
        float left = halo() + bw(), right = getWidth() - halo() - bw();
        if (x < left || x > right || y < halo() || y > getHeight() - halo()) return -1;
        if (x < left + 4 * swatchW()) return (int) ((x - left) / swatchW());
        if (actions.length == 0) return -1;
        float ax = dividerX() + Ink.px(4);
        if (x < ax) return -1;
        int i = (int) ((x - ax) / ((right - ax) / actions.length));
        return 4 + Math.min(actions.length - 1, i);
    }

    private float cellLeft(int cell) {
        float left = halo() + bw();
        if (cell < 4) return left + cell * swatchW();
        float ax = dividerX() + Ink.px(4), cw = (getWidth() - halo() - bw() - ax) / actions.length;
        return ax + (cell - 4) * cw;
    }

    private float cellWidth(int cell) { return cell < 4 ? swatchW() : (getWidth() - halo() - bw() - dividerX() - Ink.px(4)) / actions.length; }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight(), hl = halo(), b = bw();
        Ink.rect(c, 0, 0, w, h, Ink.PAPER);
        Ink.box(c, hl, hl, w - hl, h - hl, Ink.px(Ink.R_SEG), b, Ink.INK, Ink.PAPER);
        float cy = h / 2f;
        for (int i = 0; i < 4; i++) {
            float cx = cellLeft(i) + swatchW() / 2f;
            if (i == down) Ink.box(c, cellLeft(i), hl + b, cellLeft(i) + swatchW(), h - hl - b, 0, 0, 0, Ink.INK);
            if (i == marked && i != down) Ink.box(c, cx - Ink.px(30), cy - Ink.px(32), cx + Ink.px(30), cy + Ink.px(32), Ink.px(6), Ink.px(3), Ink.INK, 0);
            StyleGlyph.draw(c, pAb, i, cx, cy, i == down ? Ink.PAPER : Ink.INK, i == down);
        }
        if (actions.length == 0) return;
        Ink.rect(c, dividerX(), cy - Ink.px(28), dividerX() + Ink.px(1), cy + Ink.px(28), Ink.INK);
        for (int k = 0; k < actions.length; k++) {
            int cell = 4 + k;
            float cl = cellLeft(cell), cw = cellWidth(cell), cx = cl + cw / 2f;
            boolean inv = cell == down;
            if (inv) Ink.box(c, cl, hl + b, cl + cw, h - hl - b, 0, 0, 0, Ink.INK);
            Icons.draw(c, getContext(), ICON[actions[k]], cx, cy - Ink.px(12), inv ? Ink.PAPER : Ink.INK);
            pLabel.setColor(inv ? Ink.PAPER : Ink.INK);
            c.drawText(LABEL[actions[k]], cx, cy + Ink.px(26), pLabel);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX(); downY = e.getY();
                down = cellAt(downX, downY);
                if (down >= 0) Ink.refresh(this, Ink.FAST);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (down >= 0 && (Math.abs(e.getX() - downX) > Ink.px(Ink.PRESS_SLOP) || Math.abs(e.getY() - downY) > Ink.px(Ink.PRESS_SLOP))) { down = -1; Ink.refresh(this, Ink.FAST); }
                return true;
            case MotionEvent.ACTION_UP: {
                int cell = down;
                if (cell >= 0) {
                    down = -1;
                    Ink.refresh(this, Ink.PARTIAL);
                    if (listener != null) { if (cell < 4) listener.style(cell); else listener.action(actions[cell - 4]); }
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                if (down >= 0) { down = -1; Ink.refresh(this, Ink.FAST); }
                return true;
        }
        return true;
    }
}
