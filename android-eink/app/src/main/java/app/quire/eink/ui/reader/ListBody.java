package app.quire.eink.ui.reader;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.Pager;
import app.quire.eink.ui.kit.PagerFooter;

/** Body of a Contents tab: an optional header row, a Pager with its footer, and an empty state shown instead when there is nothing to list. */
final class ListBody extends ViewGroup {
    final Pager pager;
    final PagerFooter footer;
    private final View header, empty;
    private final int headerH;

    ListBody(Context c, View header, int headerH, Pager pager, PagerFooter footer, View empty) {
        super(c);
        this.header = header; this.headerH = headerH; this.pager = pager; this.footer = footer; this.empty = empty;
        setBackgroundDrawable(null);
        if (header != null) addView(header);
        addView(pager); addView(footer); addView(empty);
        showEmpty(false);
    }

    void showEmpty(boolean on) {
        pager.setVisibility(on ? GONE : VISIBLE);
        footer.setVisibility(on ? GONE : VISIBLE);
        empty.setVisibility(on ? VISIBLE : GONE);
    }

    @Override protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws), h = MeasureSpec.getSize(hs), hh = Ink.px(headerH), fh = Ink.px(Ink.FOOTER_H);
        int ew = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY);
        if (header != null) header.measure(ew, MeasureSpec.makeMeasureSpec(hh, MeasureSpec.EXACTLY));
        pager.measure(ew, MeasureSpec.makeMeasureSpec(h - hh - fh, MeasureSpec.EXACTLY));
        footer.measure(ew, MeasureSpec.makeMeasureSpec(fh, MeasureSpec.EXACTLY));
        empty.measure(ew, MeasureSpec.makeMeasureSpec(h - hh, MeasureSpec.EXACTLY));
        setMeasuredDimension(w, h);
    }

    @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
        int w = r - l, h = b - t, hh = Ink.px(headerH), fh = Ink.px(Ink.FOOTER_H);
        if (header != null) header.layout(0, 0, w, hh);
        pager.layout(0, hh, w, h - fh);
        footer.layout(0, h - fh, w, h);
        empty.layout(0, hh, w, h);
    }
}
