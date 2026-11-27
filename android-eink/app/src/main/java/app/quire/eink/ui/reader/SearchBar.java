package app.quire.eink.ui.reader;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.view.ViewGroup;

import app.quire.eink.R;
import app.quire.eink.ui.kit.IconButton;
import app.quire.eink.ui.kit.Ink;

/** The bottom search bar (DESIGN 4.9, 72 px): previous, "3 of 23", next, the query, close. */
public final class SearchBar extends ViewGroup {
    private final IconButton prev, next, close;
    private final Paint pCount, pQuery;
    private String count = "", query = "", shown = "";
    private static final int INSET = 14;   // DESIGN 2.4: chrome icon rows inset 14 px

    public SearchBar(Context c, final Runnable onPrev, final Runnable onNext, final Runnable onClose) {
        super(c);
        setWillNotDraw(false);
        setClickable(true);
        prev = new IconButton(c, R.drawable.ic_chev_left, new OnClickListener() { @Override public void onClick(View v) { onPrev.run(); } });
        next = new IconButton(c, R.drawable.ic_chev_right, new OnClickListener() { @Override public void onClick(View v) { onNext.run(); } });
        close = new IconButton(c, R.drawable.ic_close, new OnClickListener() { @Override public void onClick(View v) { onClose.run(); } });
        addView(prev);
        addView(next);
        addView(close);
        pCount = Ink.paint(c, Ink.T_BODY_MED);
        pCount.setTextAlign(Paint.Align.CENTER);
        pQuery = Ink.paint(c, Ink.T_BODY);   // same size as the count, ink-2: readable, but quieter than "3 of 23"
        pQuery.setColor(Ink.INK2);
    }

    public void set(String count, String query, boolean hasPrev, boolean hasNext) {
        this.count = count;
        this.query = query;
        prev.setEnabled(hasPrev);
        next.setEnabled(hasNext);
        fit();
        invalidate();
    }

    @Override protected void onMeasure(int ws, int hs) {
        int box = MeasureSpec.makeMeasureSpec(Ink.px(Ink.ICON_BOX), MeasureSpec.EXACTLY);
        for (int i = 0; i < 3; i++) getChildAt(i).measure(box, MeasureSpec.makeMeasureSpec(Ink.px(72), MeasureSpec.EXACTLY));
        setMeasuredDimension(MeasureSpec.getSize(ws), Ink.px(72));
    }

    @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
        int box = Ink.px(Ink.ICON_BOX), w = r - l, h = b - t;
        int in = Ink.px(INSET);
        prev.layout(in, 0, in + box, h);
        next.layout(in + box + Ink.px(116), 0, in + 2 * box + Ink.px(116), h);
        close.layout(w - in - box, 0, w - in, h);
        fit();
    }

    private float queryX() { return Ink.px(INSET) + 2 * Ink.px(Ink.ICON_BOX) + Ink.px(116) + Ink.px(20); }

    /** Ellipsize the query once per change, not per draw. */
    private void fit() {
        float room = getWidth() - Ink.px(INSET) - Ink.px(Ink.ICON_BOX) - Ink.px(12) - queryX();
        shown = room <= 0 ? "" : Ink.ellipsize("“" + query + "”", pQuery, room);
    }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        Ink.rect(c, 0, 0, w, h, Ink.PAPER);
        Ink.rect(c, 0, 0, w, Ink.px(1), Ink.INK);
        c.drawText(count, Ink.px(INSET) + Ink.px(Ink.ICON_BOX) + Ink.px(58), Ink.baseline(pCount, h / 2f), pCount);
        c.drawText(shown, queryX(), Ink.baseline(pQuery, h / 2f), pQuery);
    }
}
