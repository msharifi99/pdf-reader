package app.quire.eink.ui.reader;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;

import app.quire.eink.R;
import app.quire.eink.ui.kit.Icons;
import app.quire.eink.ui.kit.Ink;

/**
 * Body of the Go to page dialog (DESIGN 4.11): subtitle, number field and its own 3 x 4 keypad (598 px wide).
 * Keys 1-9, backspace, 0, Go. Range is 1..total; out of range shows "Enter 1-total" and disables Go.
 */
public final class GoToView extends ZoneView {
    public interface OnGo { void go(int page1); }

    public static final int W = 598, H = 28 + 12 + 80 + 16 + 4 * 72 + 3 * 8;
    private static final int BACK = 9, ZERO = 10, GO = 11;

    private final int total, now;
    private final OnGo onGo;
    private final StringBuilder digits = new StringBuilder();
    private final Paint pSub, pNum, pKey;
    private final Rect r = new Rect();

    public GoToView(Context c, int total, int nowPage1, OnGo onGo) {
        super(c);
        this.total = Math.max(1, total); this.now = nowPage1; this.onGo = onGo;
        pSub = Ink.paint(c, Ink.T_META);
        pNum = Ink.paint(c, Ink.T_BODY_MED);
        pNum.setTextSize(Ink.pxf(40));
        pNum.setTextAlign(Paint.Align.RIGHT);
        pKey = Ink.paint(c, Ink.T_BODY_MED);
        pKey.setTextSize(Ink.pxf(28));
        pKey.setTextAlign(Paint.Align.CENTER);
    }

    private int value() { try { return digits.length() == 0 ? -1 : Integer.parseInt(digits.toString()); } catch (NumberFormatException e) { return Integer.MAX_VALUE; } }

    private boolean valid() { int v = value(); return v >= 1 && v <= total; }

    @Override protected void onMeasure(int ws, int hs) { setMeasuredDimension(Ink.px(W), Ink.px(H)); }

    @Override protected void zoneRect(int z, Rect r) {
        int x = (z % 3) * Ink.px(194 + 8), y = Ink.px(28 + 12 + 80 + 16) + (z / 3) * Ink.px(72 + 8);
        r.set(x, y, x + Ink.px(194), y + Ink.px(72));
    }

    @Override protected int zoneAt(float x, float y) {
        float top = Ink.px(28 + 12 + 80 + 16);
        if (y < top) return -1;
        int row = (int) ((y - top) / Ink.px(72 + 8)), col = (int) (x / Ink.px(194 + 8));
        if (row > 3 || col > 2) return -1;
        int z = row * 3 + col;
        zoneRect(z, r);
        return r.contains((int) x, (int) y) ? z : -1;
    }

    @Override protected boolean zoneEnabled(int z) { return z != GO || valid(); }

    @Override protected void onZone(int z) {
        if (z == BACK) { if (digits.length() > 0) digits.deleteCharAt(digits.length() - 1); }
        else if (z == GO) { if (valid()) onGo.go(value()); return; }
        else if (digits.length() < 6) { int d = z == ZERO ? 0 : z + 1; if (!(digits.length() == 0 && d == 0)) digits.append(d); }
        Ink.refresh(this, Ink.PARTIAL, new Rect(0, 0, getWidth(), Ink.px(28 + 12 + 80)));   // subtitle and field
    }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth();
        Ink.rect(c, 0, 0, w, getHeight(), Ink.PAPER);
        boolean bad = digits.length() > 0 && !valid();
        pSub.setColor(bad ? Ink.INK : Ink.INK2);
        c.drawText(bad ? "Enter 1–" + total : "1–" + total + " · now on " + now, 0, Ink.baseline(pSub, Ink.pxf(14)), pSub);
        float fy = Ink.px(40);
        Ink.box(c, 0, fy, w, fy + Ink.px(80), Ink.px(Ink.R_BUTTON), Ink.px(2), Ink.INK, Ink.PAPER);
        boolean empty = digits.length() == 0;
        pNum.setColor(empty ? Ink.GRAY : Ink.INK);
        c.drawText(empty ? String.valueOf(now) : digits.toString(), w - Ink.px(24), Ink.baseline(pNum, fy + Ink.pxf(40)), pNum);
        for (int z = 0; z < 12; z++) {
            zoneRect(z, r);
            boolean down = pressed(z), go = z == GO, on = !go || valid();
            boolean fill = go ? !down && on : down;   // Go is the primary key: inverted unless pressed
            int fg = fill ? Ink.PAPER : on ? Ink.INK : Ink.GRAY;
            Ink.box(c, r.left, r.top, r.right, r.bottom, Ink.px(Ink.R_BUTTON), go && on ? 0 : Ink.px(go ? 2 : 1), on ? Ink.INK : Ink.INK2, fill ? Ink.INK : down ? Ink.INK : Ink.PAPER);
            if (z == BACK) Icons.draw(c, getContext(), R.drawable.ic_back, r.exactCenterX(), r.exactCenterY(), down ? Ink.PAPER : Ink.INK);
            else {
                pKey.setColor(fg);
                String s = go ? "Go" : String.valueOf(z == ZERO ? 0 : z + 1);
                c.drawText(s, r.exactCenterX(), Ink.baseline(pKey, r.exactCenterY()), pKey);
            }
        }
    }
}
