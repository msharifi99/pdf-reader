package app.quire.eink.ui.reader;

import android.content.Context;
import android.graphics.Canvas;
import android.view.MotionEvent;
import android.view.View;

import app.quire.eink.R;
import app.quire.eink.eink.Frontlight;
import app.quire.eink.ui.kit.BottomSheet;
import app.quire.eink.ui.kit.Icons;
import app.quire.eink.ui.kit.Ink;

/**
 * Reader › Light: the frontlight level. minus | track | plus. The light follows the finger (the hardware is instant);
 * the track redraws with FAST while dragging and PARTIAL on release. The page above stays visible to judge it by.
 */
public final class LightSheet extends View {
    private static final int H = 112, STEP = 5, TRACK_L = 112, TRACK_R = 646;

    public final BottomSheet sheet;
    private int pct, written = -1;
    private boolean dragging, refused;

    public LightSheet(Context c) {
        super(c);
        pct = Frontlight.get(c);
        sheet = new BottomSheet(c, title());
        sheet.addClose();
        sheet.setContent(this);
    }

    private String title() { return "Light · " + pct + "%"; }

    @Override protected void onMeasure(int ws, int hs) { setMeasuredDimension(MeasureSpec.getSize(ws), Ink.px(H)); }

    private float trackX(int p) { return Ink.pxf(TRACK_L) + (Ink.pxf(TRACK_R) - Ink.pxf(TRACK_L)) * p / 100f; }

    @Override protected void onDraw(Canvas c) {
        float cy = Ink.pxf(H / 2f);
        Ink.rect(c, 0, 0, getWidth(), getHeight(), Ink.PAPER);
        Icons.draw(c, getContext(), R.drawable.ic_minus, Ink.pxf(64), cy, pct > 0 ? Ink.INK : Ink.GRAY);
        Icons.draw(c, getContext(), R.drawable.ic_plus, getWidth() - Ink.pxf(64), cy, pct < 100 ? Ink.INK : Ink.GRAY);
        float x = trackX(pct);
        Ink.rect(c, Ink.pxf(TRACK_L), cy - Ink.pxf(1), Ink.pxf(TRACK_R), cy + Ink.pxf(1), Ink.INK2);
        Ink.rect(c, Ink.pxf(TRACK_L), cy - Ink.pxf(3), x, cy + Ink.pxf(3), Ink.INK);
        Ink.circle(c, x, cy, Ink.pxf(14), Ink.PAPER, false, 0);
        Ink.circle(c, x, cy, Ink.pxf(14), Ink.INK, true, Ink.pxf(Ink.W_STRONG));
    }

    private void apply(int p) {
        pct = Math.max(0, Math.min(100, p));
        int v = Frontlight.toValue(pct);
        if (v != written && !refused) {
            written = v;
            if (!Frontlight.set(getContext(), pct)) refused = true;
        }
        sheet.setTitle(refused ? "Light · Quire isn’t allowed to change it" : title());
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (x < Ink.px(TRACK_L - 16)) { apply(pct - STEP); Ink.refresh(sheet, Ink.PARTIAL); return true; }
                if (x > Ink.px(TRACK_R + 16)) { apply(pct + STEP); Ink.refresh(sheet, Ink.PARTIAL); return true; }
                dragging = true;
                // fall through: a tap on the track jumps there
            case MotionEvent.ACTION_MOVE:
                if (!dragging) return true;
                int p = Math.round((x - Ink.pxf(TRACK_L)) * 100f / (Ink.pxf(TRACK_R) - Ink.pxf(TRACK_L)));
                if (p != pct) { apply(p); Ink.refresh(this, Ink.FAST); }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragging) { dragging = false; Ink.refresh(sheet, Ink.PARTIAL); }   // grayscale again, title included
                return true;
        }
        return true;
    }
}
