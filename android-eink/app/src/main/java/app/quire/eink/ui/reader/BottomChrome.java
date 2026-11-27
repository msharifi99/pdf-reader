package app.quire.eink.ui.reader;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.MotionEvent;

import app.quire.eink.R;
import app.quire.eink.ui.kit.Icons;
import app.quire.eink.ui.kit.Ink;

/**
 * Reader chrome, bottom bar (DESIGN 4.6, 176 px): chapter + pages left, prev/next chapter around a scrubber with chapter
 * ticks, then the "Page n of m" pill, %, an optional "Back to p. n" chip, clock and battery. The scrubber drags with FAST
 * updates and jumps only on release (no live rendering on e-ink).
 */
public final class BottomChrome extends ZoneView {
    public interface Actions {
        void prevChapter();
        void nextChapter();
        void goTo();
        void backChip();
        /** Scrubber released (or the track tapped) at this 0-based page. */
        void scrub(int page);
    }

    private static final int PREV = 0, NEXT = 1, PILL = 2, CHIP = 3;
    private static final int TRACK_L = 94, TRACK_R = 664, TRACK_CY = 86;

    private final Actions actions;
    private final Paint pMeta, pMetaInk, pChip, pLabel;
    private String left = "", right = "", pill = "", pct = "", clock = "", batt = "", chip;
    private float fraction;
    private float[] ticks = new float[0];
    private int pages = 1, battery = -1;
    private boolean canPrev, canNext, dragging;
    private float dragFrac;
    private final Rect rr = new Rect();
    /** True once the scrubber was dragged since the last hide: the next hide uses FULL (FAST leaves ghosts). */
    public boolean usedFast;

    public BottomChrome(Context c, Actions a) {
        super(c);
        actions = a;
        pMeta = Ink.paint(c, Ink.T_META);
        pMetaInk = Ink.paint(c, Ink.T_META);
        pMetaInk.setColor(Ink.INK);
        pChip = Ink.paint(c, Ink.T_META);
        pChip.setColor(Ink.INK);
        pLabel = Ink.paint(c, Ink.T_META_MED);
        pLabel.setTextAlign(Paint.Align.CENTER);
    }

    /** All the bar's content in one call; invalidates once. */
    public void set(String left, String right, String pill, String pct, String clock, int battery, float fraction, int pages,
                    float[] ticks, boolean canPrev, boolean canNext, String backChip) {
        this.left = left == null ? "" : left;
        this.right = right == null ? "" : right;
        this.pill = pill; this.pct = pct; this.clock = clock; this.battery = battery;
        this.batt = battery < 0 ? "" : battery + "%";
        this.fraction = fraction; this.pages = Math.max(1, pages); this.ticks = ticks;
        this.canPrev = canPrev; this.canNext = canNext; this.chip = backChip;
        invalidate();
    }

    @Override protected void onMeasure(int ws, int hs) { setMeasuredDimension(MeasureSpec.getSize(ws), Ink.px(176)); }

    // ---- geometry ----

    private float pillRight() { return Ink.px(32) + Math.round(pChip.measureText(pill)) + 2 * Ink.px(24); }
    private float pctRight() { return pillRight() + Ink.px(16) + pMeta.measureText(pct); }

    @Override protected void zoneRect(int z, Rect r) {
        int w = getWidth();
        switch (z) {
            case PREV: r.set(Ink.px(14), Ink.px(52), Ink.px(82), Ink.px(120)); break;
            case NEXT: r.set(w - Ink.px(14) - Ink.px(68), Ink.px(52), w - Ink.px(14), Ink.px(120)); break;
            case PILL: r.set(Ink.px(32), Ink.px(116), (int) pillRight(), Ink.px(164)); break;
            default: {
                int l = (int) pctRight() + Ink.px(16);
                r.set(l, Ink.px(116), l + Ink.px(12 + 24 + 4) + Math.round(pChip.measureText(chip == null ? "" : chip)) + Ink.px(16), Ink.px(164));
            }
        }
    }

    @Override protected int zoneAt(float x, float y) {
        for (int z = PREV; z <= CHIP; z++) {
            if (z == CHIP && chip == null) continue;
            zoneRect(z, rr);
            if (rr.contains((int) x, (int) y)) return z;
        }
        return -1;
    }

    @Override protected boolean zoneEnabled(int z) { return z == PREV ? canPrev : z == NEXT ? canNext : true; }

    @Override protected void onZone(int z) {
        if (z == PREV) actions.prevChapter();
        else if (z == NEXT) actions.nextChapter();
        else if (z == PILL) actions.goTo();
        else actions.backChip();
    }

    // ---- scrubber ----

    private boolean inTrack(float x, float y) {
        return x >= Ink.px(TRACK_L - 12) && x <= Ink.px(TRACK_R + 12) && y >= Ink.px(52) && y <= Ink.px(120);
    }

    private float fracAt(float x) { return Math.max(0f, Math.min(1f, (x - Ink.px(TRACK_L)) / (float) Ink.px(TRACK_R - TRACK_L))); }

    private int pageOf(float f) { return Math.round(f * (pages - 1)); }

    private void scrubRefresh(int mode) {
        if (mode == Ink.FAST) usedFast = true;
        Ink.refresh(this, mode, new Rect(0, Ink.px(2), getWidth(), Ink.px(120)));   // row 1 (where the label goes) and the scrubber row
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN && inTrack(e.getX(), e.getY()) && zoneAt(e.getX(), e.getY()) < 0) {
            dragging = true;
            dragFrac = fracAt(e.getX());
            scrubRefresh(Ink.FAST);
            return true;
        }
        if (dragging) {
            if (a == MotionEvent.ACTION_MOVE) { dragFrac = fracAt(e.getX()); scrubRefresh(Ink.FAST); }
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                dragging = false;
                fraction = dragFrac;
                scrubRefresh(Ink.PARTIAL);
                if (a == MotionEvent.ACTION_UP) actions.scrub(pageOf(dragFrac));
            }
            return true;
        }
        return super.onTouchEvent(e);
    }

    // ---- drawing ----

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        Ink.rect(c, 0, 0, w, h, Ink.PAPER);
        Ink.rect(c, 0, 0, w, Ink.px(1), Ink.INK);
        // row 1: chapter left, pages left right
        pMeta.setTextAlign(Paint.Align.LEFT);
        float y1 = Ink.baseline(pMeta, Ink.pxf(30)), rw = pMeta.measureText(right);
        if (!dragging) {   // while dragging, the "p. n" label takes row 1's band instead of overlapping it
            c.drawText(Ink.ellipsize(left, pMeta, w - Ink.px(64) - rw - Ink.px(24)), Ink.px(32), y1, pMeta);
            c.drawText(right, w - Ink.px(32) - rw, y1, pMeta);
        }
        // row 2: prev chapter, scrubber, next chapter
        zoneRect(PREV, rr);
        icon(c, R.drawable.ic_prev_chapter, rr, pressed(PREV), canPrev);
        zoneRect(NEXT, rr);
        icon(c, R.drawable.ic_next_chapter, rr, pressed(NEXT), canNext);
        float tl = Ink.px(TRACK_L), tr = Ink.px(TRACK_R), cy = Ink.px(TRACK_CY), f = dragging ? dragFrac : fraction;
        float kx = tl + f * (tr - tl);
        Ink.rect(c, tl, cy - Ink.px(2), tr, cy + Ink.px(2), Ink.GRAY);
        Ink.rect(c, tl, cy - Ink.px(2), kx, cy + Ink.px(2), Ink.INK);
        for (float t : ticks) {
            float x = tl + t * (tr - tl);
            Ink.rect(c, x - Ink.px(1), cy - Ink.px(8), x + Ink.px(1), cy + Ink.px(8), Ink.INK2);
        }
        Ink.circle(c, kx, cy, Ink.px(12), Ink.INK, false, 0);
        if (dragging) {
            String s = "p. " + (pageOf(dragFrac) + 1);
            float tw = pLabel.measureText(s) + 2 * Ink.px(18);
            float lx = Math.max(Ink.px(32), Math.min(w - Ink.px(32) - tw, kx - tw / 2f)), ly = Ink.px(12);
            Ink.box(c, lx, ly, lx + tw, ly + Ink.px(36), Ink.px(6), Ink.px(2), Ink.INK, Ink.PAPER);
            pLabel.setColor(Ink.INK);
            c.drawText(s, lx + tw / 2f, Ink.baseline(pLabel, ly + Ink.px(18)), pLabel);
        }
        // row 3: page pill, %, back chip; clock and battery on the right
        float cy3 = Ink.pxf(140);
        zoneRect(PILL, rr);
        boolean pi = pressed(PILL);
        Ink.box(c, rr.left, rr.top + Ink.px(4), rr.right, rr.bottom - Ink.px(4), (rr.height() - Ink.px(8)) / 2f, Ink.px(1), Ink.INK, pi ? Ink.INK : Ink.PAPER);
        pChip.setColor(pi ? Ink.PAPER : Ink.INK);
        pChip.setTextAlign(Paint.Align.CENTER);
        c.drawText(pill, (rr.left + rr.right) / 2f, Ink.baseline(pChip, cy3), pChip);
        pChip.setTextAlign(Paint.Align.LEFT);
        c.drawText(pct, pillRight() + Ink.px(16), Ink.baseline(pMeta, cy3), pMeta);
        if (chip != null) {
            zoneRect(CHIP, rr);
            boolean pc = pressed(CHIP);
            Ink.box(c, rr.left, rr.top + Ink.px(4), rr.right, rr.bottom - Ink.px(4), (rr.height() - Ink.px(8)) / 2f, Ink.px(1), Ink.INK, pc ? Ink.INK : Ink.PAPER);
            int fg = pc ? Ink.PAPER : Ink.INK;
            Icons.draw(c, getContext(), R.drawable.ic_back, rr.left + Ink.px(24), cy3, fg, Ink.px(24));
            pChip.setColor(fg);
            c.drawText(chip, rr.left + Ink.px(12 + 24 + 4), Ink.baseline(pChip, cy3), pChip);
        }
        pMetaInk.setTextAlign(Paint.Align.RIGHT);
        float x = w - Ink.px(32);
        if (batt.length() > 0) {
            c.drawText(batt, x, Ink.baseline(pMetaInk, cy3), pMetaInk);
            x -= pMetaInk.measureText(batt) + Ink.px(8);
            float ix = x - Ink.px(16), top = cy3 - Ink.px(16), lft = ix - Ink.px(16);
            Icons.draw(c, getContext(), R.drawable.ic_battery, ix, cy3, Ink.INK);
            // the icon ships with a full inner bar (x 6-19, y 13-18 of 32): paper over the part that is empty
            Ink.rect(c, lft + Ink.px(6) + Ink.px(14) * Math.max(0, Math.min(100, battery)) / 100f, top + Ink.px(13), lft + Ink.px(20), top + Ink.px(19), Ink.PAPER);
            x = lft - Ink.px(8);
        }
        c.drawText(clock, x, Ink.baseline(pMetaInk, cy3), pMetaInk);
    }

    private void icon(Canvas c, int res, Rect r, boolean inv, boolean on) {
        if (inv) Ink.box(c, r.left, r.top, r.right, r.bottom, Ink.px(Ink.R_BUTTON), 0, 0, Ink.INK);
        Icons.draw(c, getContext(), res, r.exactCenterX(), r.exactCenterY(), inv ? Ink.PAPER : on ? Ink.INK : Ink.GRAY);
    }
}
