package app.quire.eink.ui.kit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.view.ViewGroup;

import app.quire.eink.R;

/** 60 px footer: chevron buttons at x 14 / 676 and "Page 1 of 6" (or "1 of 14" compact). Bind it to a Pager. */
public class PagerFooter extends ViewGroup {
    private final IconButton prev, next;
    private final Paint p;
    private int page = 0, count = 1;
    private boolean compact, rule;
    private Pager pager;

    public PagerFooter(Context c) {
        super(c);
        setWillNotDraw(false);
        setBackgroundDrawable(null);
        p = Ink.paint(c, Ink.T_META);
        p.setTextAlign(Paint.Align.CENTER);
        prev = new IconButton(c, R.drawable.ic_chev_left, new View.OnClickListener() {
            @Override public void onClick(View v) { if (pager != null) pager.prev(); }
        });
        next = new IconButton(c, R.drawable.ic_chev_right, new View.OnClickListener() {
            @Override public void onClick(View v) { if (pager != null) pager.next(); }
        });
        addView(prev);
        addView(next);
        set(0, 1);
    }

    /** "1 of 14" instead of "Page 1 of 6" (panels). */
    public PagerFooter setCompact(boolean on) { compact = on; invalidate(); return this; }
    /** 1 px ink-2 rule on top (panels such as Contents). */
    public PagerFooter setRule(boolean on) { rule = on; invalidate(); return this; }

    /** Pager calls this on every page change; chevrons disable at the ends. */
    void bind(Pager pg) { pager = pg; }

    /** page is 0-based. */
    public void set(int page, int count) {
        this.page = page; this.count = Math.max(1, count);
        prev.setEnabled(page > 0);
        next.setEnabled(page < this.count - 1);
        invalidate();
    }

    @Override protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getMode(ws) == MeasureSpec.UNSPECIFIED ? Ink.screenW() : MeasureSpec.getSize(ws);
        int h = Ink.px(Ink.FOOTER_H);
        int cs = MeasureSpec.makeMeasureSpec(Ink.px(Ink.ICON_BOX), MeasureSpec.EXACTLY), hh = MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY);
        prev.measure(cs, hh);
        next.measure(cs, hh);
        setMeasuredDimension(w, h);
    }

    @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
        int box = Ink.px(Ink.ICON_BOX);
        prev.layout(Ink.px(14), 0, Ink.px(14) + box, getHeight());
        next.layout(getWidth() - Ink.px(14) - box, 0, getWidth() - Ink.px(14), getHeight());
    }

    @Override protected void onDraw(Canvas c) {
        if (rule) Ink.rect(c, 0, 0, getWidth(), Ink.px(1), Ink.INK2);
        String s = compact ? (page + 1) + " of " + count : "Page " + (page + 1) + " of " + count;
        c.drawText(s, getWidth() / 2f, Ink.baseline(p, getHeight() / 2f), p);
    }
}
