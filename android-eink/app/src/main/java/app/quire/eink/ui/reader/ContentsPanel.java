package app.quire.eink.ui.reader;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;

import java.util.List;

import app.quire.eink.R;
import app.quire.eink.engine.TocItem;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.ListRow;
import app.quire.eink.ui.kit.Pager;
import app.quire.eink.ui.kit.PagerFooter;
import app.quire.eink.ui.kit.Segmented;
import app.quire.eink.ui.kit.Tabs;
import app.quire.eink.ui.kit.TopBar;

/**
 * Full-screen Contents | Bookmarks | Highlights panel (DESIGN 4.7). Contents is built here; the other two tabs are
 * {@link ExtraTab}s (E6 implements them; until then {@link EmptyTab} shows the empty-state copy).
 * Pushed as an overlay (Overlays.push, full screen); page keys go to {@link #onKey}.
 */
public final class ContentsPanel extends ViewGroup {
    /** A tab beside Contents. */
    public interface ExtraTab {
        /** Tab title without the count, e.g. "Bookmarks". */
        String title();
        /** Shown after a middle dot when above 0. */
        int count();
        /** Body for the area under the tabs (758 x 864 design px: y 160 to the screen bottom; own pager and footer if needed). Called on every selection. */
        View createBody(Context c, Host host);
        /** The paged view the hardware page keys should turn, or null. */
        Pager keyPager();
    }

    public interface Host {
        /** Jump to a contents entry (closes the panel). */
        void jumpToc(TocItem item);
        /** Jump to a stored position (E6: bookmarks, highlights); closes the panel. */
        void jump(String position, float fraction);
        void close();
        void goTo();
    }

    private static final int PER_PAGE = 10;

    private final TopBar bar;
    private final Tabs tabs;
    private final Pager pager;
    private final PagerFooter footer;
    private final ExtraTab[] extra;
    private final Host host;
    private final EmptyBody noContents;
    private List<TocItem> items;
    private int current = -1, tab;
    private View extraBody;

    public ContentsPanel(Context c, String title, List<TocItem> toc, int currentIndex, ExtraTab bookmarks, ExtraTab highlights, final Host host) {
        super(c);
        this.host = host;
        extra = new ExtraTab[]{bookmarks, highlights};
        setBackgroundDrawable(null);
        setWillNotDraw(false);
        setClickable(true);
        bar = new TopBar(c, title);
        bar.setNav(R.drawable.ic_close, new OnClickListener() { @Override public void onClick(View v) { host.close(); } });
        bar.addAction(R.drawable.ic_goto, new OnClickListener() { @Override public void onClick(View v) { host.goTo(); } });
        tabs = new Tabs(c, new Segmented.OnSelect() { @Override public void onSelect(int i) { select(i); } }, "Contents", "Bookmarks", "Highlights");
        footer = new PagerFooter(c).setCompact(true).setRule(true);
        pager = new Pager(c);
        pager.setBinder(new Pager.Binder() {
            private final OnClickListener click = new OnClickListener() {
                @Override public void onClick(View v) { int i = (Integer) v.getTag(); if (i < items.size()) host.jumpToc(items.get(i)); }
            };
            @Override public View create(Context ctx) { ListRow r = new ListRow(ctx, ""); r.setOnClickListener(click); return r; }
            @Override public void bind(View slot, int i) {
                ListRow r = (ListRow) slot;
                TocItem t = items.get(i);
                r.setTitle(t.title.length() == 0 ? "Untitled" : t.title);
                r.setIndent(32 * Math.min(2, t.level));
                r.setMuted(t.level >= 1);
                r.setCurrent(i == current);
                r.setValue(t.page >= 0 ? String.valueOf(t.page + 1) : null);
                r.setTag(i);
            }
        });
        pager.setFooter(footer);
        pager.setGrid(1, PER_PAGE, 0, Ink.ROW_H, -1, Ink.ROW_H);
        pager.setPadding(0, Ink.px(16), 0, 0);
        noContents = new EmptyBody(c, "No contents", "This book has no table of contents.");
        addView(bar);
        addView(tabs);
        addView(pager);
        addView(footer);
        addView(noContents);
        setToc(toc, currentIndex);
        for (int i = 0; i < 2; i++) refreshTabLabel(i);
        tabs.setSelectedIndex(0);
        select(0, false);
        if (current >= 0) pager.setPage(current / PER_PAGE, false);   // opens on the page holding the current chapter
    }

    /** New contents (page counts arrived while the panel was open). */
    public void setToc(List<TocItem> toc, int currentIndex) {
        items = toc;
        current = currentIndex;
        pager.setCount(toc.size());
        if (tab == 0 && getWindowToken() != null) select(0);   // the panel was opened before the counts finished: swap "No contents" for the list
    }

    /** E6: call after the counts changed. */
    public void refreshTabLabel(int i) {
        ExtraTab t = extra[i];
        int n = t.count();
        tabs.setLabel(i + 1, t.title() + (n > 0 ? " · " + n : ""));
    }

    /** Hardware page keys: turn the paged view of the open tab. Returns true if consumed. */
    public boolean onKey(int keyCode, KeyEvent e) {
        Pager p = tab == 0 ? pager : extra[tab - 1].keyPager();
        return p != null && p.onKey(keyCode, e);
    }

    private void select(int i) { select(i, true); }

    private void select(int i, boolean refresh) {
        tab = i;
        if (extraBody != null) { removeView(extraBody); extraBody = null; }
        boolean toc = i == 0;
        boolean has = items.size() > 0;
        pager.setVisibility(toc && has ? VISIBLE : GONE);
        footer.setVisibility(toc && has ? VISIBLE : GONE);
        noContents.setVisibility(toc && !has ? VISIBLE : GONE);
        if (!toc) { extraBody = extra[i - 1].createBody(getContext(), host); addView(extraBody); }
        requestLayout();
        if (refresh) Ink.refresh(this, Ink.PARTIAL);
    }

    @Override protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws), h = MeasureSpec.getSize(hs);
        int bodyH = h - Ink.px(160);
        bar.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(Ink.px(96), MeasureSpec.EXACTLY));
        tabs.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(Ink.px(64), MeasureSpec.EXACTLY));
        pager.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(bodyH - Ink.px(Ink.FOOTER_H), MeasureSpec.EXACTLY));
        footer.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(Ink.px(Ink.FOOTER_H), MeasureSpec.EXACTLY));
        noContents.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(bodyH, MeasureSpec.EXACTLY));
        if (extraBody != null) extraBody.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(bodyH, MeasureSpec.EXACTLY));
        setMeasuredDimension(w, h);
    }

    @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
        int w = r - l, h = b - t, top = Ink.px(160);
        bar.layout(0, 0, w, Ink.px(96));
        tabs.layout(0, Ink.px(96), w, top);
        pager.layout(0, top, w, h - Ink.px(Ink.FOOTER_H));
        footer.layout(0, h - Ink.px(Ink.FOOTER_H), w, h);
        noContents.layout(0, top, w, h);
        if (extraBody != null) extraBody.layout(0, top, w, h);
    }

    @Override protected void onDraw(Canvas c) { Ink.rect(c, 0, 0, getWidth(), getHeight(), Ink.PAPER); }

    /** Centered empty state: Literata 600 28 title, Inter 21 ink-2 line (DESIGN 4.7). */
    public static final class EmptyBody extends View {
        private final Paint pT, pB;
        private final String title, body;
        private StaticLayout lay;

        public EmptyBody(Context c, String title, String body) {
            super(c);
            this.title = title; this.body = body;
            setWillNotDraw(false);
            pT = Ink.paint(c, Ink.T_TITLE);
            pT.setTextAlign(Paint.Align.CENTER);
            pB = Ink.paint(c, Ink.T_BODY);
            pB.setColor(Ink.INK2);
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), tw = w - 2 * Ink.px(64);
            if (lay == null || lay.getWidth() != tw) lay = new StaticLayout(body, new TextPaint(pB), tw, Layout.Alignment.ALIGN_CENTER, 1.45f, 0, false);
            float cy = getHeight() * 0.38f;
            c.drawText(title, w / 2f, Ink.baseline(pT, cy), pT);
            c.save();
            c.translate(Ink.px(64), cy + Ink.px(28));
            lay.draw(c);
            c.restore();
        }
    }

    /** Placeholder tab with the DESIGN empty-state copy; E6 replaces it with the real list. */
    public static final class EmptyTab implements ExtraTab {
        private final String title, head, body;
        public EmptyTab(String title, String head, String body) { this.title = title; this.head = head; this.body = body; }
        @Override public String title() { return title; }
        @Override public int count() { return 0; }
        @Override public View createBody(Context c, Host host) { return new EmptyBody(c, head, body); }
        @Override public Pager keyPager() { return null; }
    }
}
