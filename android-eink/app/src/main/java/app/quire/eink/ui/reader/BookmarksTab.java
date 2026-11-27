package app.quire.eink.ui.reader;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

import app.quire.eink.R;
import app.quire.eink.annot.BookAnnots;
import app.quire.eink.core.Annotations.Row;
import app.quire.eink.engine.Reader;
import app.quire.eink.ui.common.Fmt;
import app.quire.eink.ui.common.LongPress;
import app.quire.eink.ui.kit.Ctl;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.Pager;
import app.quire.eink.ui.kit.PagerFooter;
import app.quire.eink.ui.kit.PopoverMenu;

/** Contents "Bookmarks" tab (DESIGN 4.7): 96 px rows, "Page 43" + date, the first words of the page; tap jumps, long press deletes. */
public final class BookmarksTab implements ContentsPanel.ExtraTab {
    private static final int ROW_H = 96, PER_PAGE = 8;
    private final AnnotUi ui;
    private final Reader reader;
    private Pager pager;

    public BookmarksTab(AnnotUi ui, Reader reader) { this.ui = ui; this.reader = reader; }

    @Override public String title() { return "Bookmarks"; }
    @Override public int count() { BookAnnots a = ui.annots(); return a == null ? 0 : a.bookmarks().size(); }
    @Override public Pager keyPager() { return pager; }

    /** "Page 43" (fixed) or an estimate from the position in the book (reflowable pages move with the typography). */
    static String where(Row r, Reader reader, boolean fixed) {
        if (fixed) return "Page " + (r.unit + 1);
        if (reader.pagesExact() && reader.pageCount() > 1) return "Page " + (Math.round(r.fraction * (reader.pageCount() - 1)) + 1);
        return Math.round(r.fraction * 100) + "%";
    }

    @Override public View createBody(Context c, final ContentsPanel.Host host) {
        final List<Row> items = new ArrayList<>();
        final Pager pg = pager = new Pager(c);
        final PagerFooter footer = new PagerFooter(c).setCompact(true).setRule(true);
        final ListBody[] body = new ListBody[1];
        final boolean fixed = !reader.isReflowable();
        pg.setBinder(new Pager.Binder() {
            @Override public View create(Context ctx) {
                final BookmarkRow r = new BookmarkRow(ctx);
                r.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { host.jump(r.row.position, r.row.fraction); } });
                return r;
            }
            @Override public void bind(View slot, int i) { BookmarkRow r = (BookmarkRow) slot; r.row = items.get(i); r.label = where(r.row, reader, fixed); r.invalidate(); }
        });
        pg.setFooter(footer);
        pg.setGrid(1, PER_PAGE, 0, ROW_H, -1, ROW_H);
        pg.setPadding(0, Ink.px(8), 0, 0);
        body[0] = new ListBody(c, null, 0, pg, footer, new ContentsPanel.EmptyBody(c, "No bookmarks yet", "Tap the top-right corner of a page to bookmark it."));
        final Runnable fill = new Runnable() { @Override public void run() {
            items.clear();
            BookAnnots a = ui.annots();
            if (a != null) items.addAll(a.bookmarks());
            pg.setCount(items.size());
            body[0].showEmpty(items.isEmpty());
        } };
        fill.run();
        final Runnable prev = ui.onChange;
        ui.onChange = new Runnable() { @Override public void run() { fill.run(); body[0].requestLayout(); body[0].invalidate(); } };
        return body[0];
    }

    private final class BookmarkRow extends Ctl {
        Row row;
        String label = "";
        private final Paint p1, p2, pd;
        private final LongPress lp;

        BookmarkRow(Context c) {
            super(c);
            p1 = Ink.paint(c, Ink.T_BODY_MED);
            p2 = Ink.paint(c, Ink.T_LITERATA);
            p2.setTextSize(Ink.pxf(19));
            pd = Ink.paint(c, Ink.T_META);
            pd.setTextAlign(Paint.Align.RIGHT);
            lp = new LongPress(this, new Runnable() { @Override public void run() { menu(); } });
        }

        private void menu() {
            final Row r = row;
            new PopoverMenu(getContext()).add(R.drawable.ic_trash, "Delete bookmark", new Runnable() { @Override public void run() { ui.delete(r); } })
                    .showBelow(ui.overlays(), this);
        }

        @Override public boolean onTouchEvent(MotionEvent e) { lp.track(e); return super.onTouchEvent(e); }

        @Override protected void paint(Canvas c, int w, int h, boolean inv) {
            if (inv) Ink.rect(c, 0, 0, w, h, Ink.INK);
            if (row == null) return;
            p1.setColor(inv ? Ink.PAPER : Ink.INK);
            pd.setColor(inv ? Ink.PAPER : Ink.INK2);
            p2.setColor(inv ? Ink.PAPER : Ink.INK2);
            c.drawText(label, Ink.px(32), Ink.baseline(p1, h * 0.32f), p1);
            c.drawText(Fmt.day(row.createdAt), w - Ink.px(32), Ink.baseline(pd, h * 0.32f), pd);
            String t = row.text.length() > 0 ? row.text : row.chapter != null && row.chapter.length() > 0 ? row.chapter : "(image)";   // a cover or picture page has no text
            c.drawText(Ink.ellipsize(t, p2, w - Ink.px(64)), Ink.px(32), Ink.baseline(p2, h * 0.7f), p2);
        }
    }
}
