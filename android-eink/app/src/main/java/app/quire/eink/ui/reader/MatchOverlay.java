package app.quire.eink.ui.reader;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import app.quire.eink.ui.kit.Ink;

/** Transparent layer above the page that boxes a search match (3 px ink rectangle, 2 px outset). Never takes touches. */
public final class MatchOverlay extends View {
    private float[] rects = new float[0];
    private final Paint p = new Paint();

    public MatchOverlay(Context c) {
        super(c);
        p.setColor(Ink.INK);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3);
        setWillNotDraw(false);
        setClickable(false);
    }

    /** Boxes as l,t,r,b screen px (one per line fragment of the match); null clears. Refreshes PARTIAL. */
    public void set(float[] r) {
        rects = r == null ? new float[0] : r;
        invalidate();
        Ink.refresh(this, Ink.PARTIAL);
    }

    public boolean has() { return rects.length > 0; }

    @Override protected void onDraw(Canvas c) {
        for (int i = 0; i + 3 < rects.length; i += 4) c.drawRect(rects[i] - 3.5f, rects[i + 1] - 3.5f, rects[i + 2] + 3.5f, rects[i + 3] + 3.5f, p);
    }
}
