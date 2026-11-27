package app.quire.eink.ui.reader;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayList;
import java.util.List;

import app.quire.eink.R;
import app.quire.eink.annot.BookAnnots;
import app.quire.eink.core.Annotations.Row;
import app.quire.eink.engine.Reader;
import app.quire.eink.ui.common.Fmt;
import app.quire.eink.ui.common.LongPress;
import app.quire.eink.ui.kit.Chip;
import app.quire.eink.ui.kit.IconButton;
import app.quire.eink.ui.kit.Icons;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.Overlays;
import app.quire.eink.ui.kit.Pager;
import app.quire.eink.ui.kit.PagerFooter;
import app.quire.eink.ui.kit.PopoverMenu;

/**
 * Contents "Highlights" tab (DESIGN 4.7): filter chips (All, Highlights, Notes) with an export button, then variable-height
 * items packed per page: style sample, quote (Literata, 4 lines), note, "p. 15 · Chapter 2 · 3 Nov". Tap jumps, long press
 * opens Edit note / Change style / Copy / Delete.
 */
public final class HighlightsTab implements ContentsPanel.ExtraTab {
    private static final int ALL = 0, PLAIN = 1, NOTES = 2;
    private static final int HEADER_H = 80, PAGE_H = 864 - HEADER_H - 60 - 16;

    private final AnnotUi ui;
    private final Reader reader;
    private Pager pager;

    public HighlightsTab(AnnotUi ui, Reader reader) { this.ui = ui; this.reader = reader; }

    @Override public String title() { return "Highlights"; }
    @Override public int count() { BookAnnots a = ui.annots(); return a == null ? 0 : a.highlights().size(); }
    @Override public Pager keyPager() { return pager; }

    private static final class Item { Row row; StaticLayout quote, note; String meta; int h; }

    @Override public View createBody(final Context c, final ContentsPanel.Host host) {
        final Pager pg = pager = new Pager(c);
        final PagerFooter footer = new PagerFooter(c).setCompact(true).setRule(true);
        final List<List<Item>> pages = new ArrayList<>();
        final int[] filter = {ALL};
        final boolean fixed = !reader.isReflowable();
        final ListBody[] body = new ListBody[1];
        final Header[] head = new Header[1];

        final TextPaint pq = new TextPaint(Ink.paint(c, Ink.T_LITERATA));
        final TextPaint pn = new TextPaint(Ink.paint(c, Ink.T_BODY));
        pn.setTextSize(Ink.pxf(19));
        final Paint pm = Ink.paint(c, Ink.T_MICRO);
        pm.setColor(Ink.INK2);
        final int qw = Ink.px(726 - 80), nw = Ink.px(726 - 112);

        final Runnable fill = new Runnable() { @Override public void run() {
            pages.clear();
            BookAnnots a = ui.annots();
            List<Item> cur = new ArrayList<>();
            int used = 0;
            if (a != null) for (Row r : a.highlights()) {
                if (filter[0] == PLAIN && r.hasNote() || filter[0] == NOTES && !r.hasNote()) continue;
                Item it = new Item();
                it.row = r;
                it.quote = layout(r.text, pq, qw, 4, 1.45f);
                it.note = r.hasNote() ? layout(r.note, pn, nw, 3, 1.45f) : null;
                String where = BookmarksTab.where(r, reader, fixed).replace("Page ", "p. ");
                it.meta = where + (r.chapter.length() > 0 ? " · " + r.chapter : "") + " · " + Fmt.day(r.createdAt);
                it.h = it.quote.getHeight() + (it.note != null ? Ink.px(8) + it.note.getHeight() : 0) + Ink.px(8) + Math.round(pm.getTextSize() * 1.3f);
                if (!cur.isEmpty() && used + it.h > Ink.px(PAGE_H)) { pages.add(cur); cur = new ArrayList<>(); used = 0; }
                cur.add(it);
                used += it.h + Ink.px(24);
            }
            if (!cur.isEmpty()) pages.add(cur);
            pg.setCount(pages.size());
            if (body[0] != null) body[0].showEmpty(pages.isEmpty() && filter[0] == ALL);
        } };

        pg.setBinder(new Pager.Binder() {
            @Override public View create(Context ctx) { return new ItemsPage(ctx, pq, pn, pm, host); }
            @Override public void bind(View slot, int i) { ((ItemsPage) slot).set(i < pages.size() ? pages.get(i) : new ArrayList<Item>()); }
        });
        pg.setFooter(footer);
        pg.setGrid(1, 1, 0, PAGE_H, -1, PAGE_H);
        pg.setPadding(0, Ink.px(16), 0, 0);
        head[0] = new Header(c, filter, new Runnable() { @Override public void run() { fill.run(); pg.setPage(0, false); pg.requestLayout(); pg.invalidate(); head[0].invalidate(); Ink.refresh(body[0], Ink.PARTIAL); } });
        body[0] = new ListBody(c, head[0], HEADER_H, pg, footer, new ContentsPanel.EmptyBody(c, "No highlights yet", "Long-press a word to start one."));
        fill.run();
        ui.onChange = new Runnable() { @Override public void run() { int p = pg.page(); fill.run(); pg.setPage(Math.min(p, pg.pageCount() - 1), false); pg.requestLayout(); body[0].invalidate(); } };
        return body[0];
    }

    private static StaticLayout layout(String text, TextPaint p, int w, int maxLines, float spacing) {
        StaticLayout l = new StaticLayout(text, p, w, Layout.Alignment.ALIGN_NORMAL, spacing, 0, false);
        if (l.getLineCount() <= maxLines) return l;
        String cut = text.substring(0, Math.max(0, l.getLineEnd(maxLines - 1) - 2)).trim() + "…";
        return new StaticLayout(cut, p, w, Layout.Alignment.ALIGN_NORMAL, spacing, 0, false);
    }

    /** Chips row and the export button. */
    private final class Header extends ViewGroup {
        private final Chip[] chips = new Chip[3];
        private final IconButton export;

        Header(Context c, final int[] filter, final Runnable changed) {
            super(c);
            setBackgroundDrawable(null);
            String[] names = {"All", "Highlights", "Notes"};
            for (int i = 0; i < 3; i++) {
                final int f = i;
                chips[i] = new Chip(c, names[i], new View.OnClickListener() { @Override public void onClick(View v) {
                    if (filter[0] == f) return;
                    filter[0] = f;
                    for (int k = 0; k < 3; k++) chips[k].setSelected(k == f);
                    changed.run();
                } });
                chips[i].setSelected(i == filter[0]);
                addView(chips[i]);
            }
            export = new IconButton(c, R.drawable.ic_export, new View.OnClickListener() { @Override public void onClick(View v) { ui.export(); } });
            addView(export);
        }

        @Override protected void onMeasure(int ws, int hs) {
            int w = MeasureSpec.getSize(ws);
            for (Chip ch : chips) ch.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(Ink.px(64), MeasureSpec.EXACTLY));
            export.measure(MeasureSpec.makeMeasureSpec(Ink.px(68), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(Ink.px(64), MeasureSpec.EXACTLY));
            setMeasuredDimension(w, Ink.px(HEADER_H));
        }

        @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
            int x = Ink.px(32);
            for (Chip c : chips) { c.layout(x, Ink.px(16), x + c.getMeasuredWidth(), Ink.px(80)); x += c.getMeasuredWidth() + Ink.px(12); }
            export.layout(r - l - Ink.px(14) - Ink.px(68), Ink.px(16), r - l - Ink.px(14), Ink.px(80));
        }
    }

    /** One page of items, drawn directly. */
    private final class ItemsPage extends View {
        private List<Item> items = new ArrayList<>();
        private final TextPaint pq, pn;
        private final Paint pm, ab;
        private final ContentsPanel.Host host;
        private final LongPress lp;
        private int pressed = -1;
        private float x0, y0;

        ItemsPage(Context c, TextPaint pq, TextPaint pn, Paint pm, ContentsPanel.Host host) {
            super(c);
            this.pq = pq; this.pn = pn; this.pm = pm; this.host = host;
            setWillNotDraw(false);
            ab = Ink.paint(c, Ink.T_LITERATA);
            ab.setTextSize(Ink.pxf(22));
            lp = new LongPress(this, new Runnable() { @Override public void run() { pressed = -1; menu(itemAt(y0)); } });
        }

        void set(List<Item> l) { items = l; pressed = -1; invalidate(); }

        private int top(int i) { int y = 0; for (int k = 0; k < i; k++) y += items.get(k).h + Ink.px(24); return y; }

        private int itemAt(float y) {
            int t = 0;
            for (int i = 0; i < items.size(); i++) {
                int b = t + items.get(i).h + Ink.px(24);
                if (y >= t - Ink.px(4) && y < b) return i;
                t = b;
            }
            return -1;
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth();
            for (int i = 0; i < items.size(); i++) {
                Item it = items.get(i);
                int y = top(i);
                boolean inv = i == pressed;
                if (inv) Ink.rect(c, 0, y - Ink.px(12), w, y + it.h + Ink.px(12), Ink.INK);
                int fg = inv ? Ink.PAPER : Ink.INK, fg2 = inv ? Ink.PAPER : Ink.INK2;
                StyleGlyph.draw(c, ab, it.row.style, Ink.px(32 + 5) + ab.measureText("Ab") / 2f, y + Ink.px(18), fg, inv);
                it.quote.getPaint().setColor(fg);
                c.save(); c.translate(Ink.px(80), y); it.quote.draw(c); c.restore();
                int ny = y + it.quote.getHeight();
                if (it.note != null) {
                    ny += Ink.px(8);
                    Icons.draw(c, getContext(), R.drawable.ic_note, Ink.px(80 + 12), ny + Ink.px(14), fg, Ink.px(24));
                    it.note.getPaint().setColor(fg);
                    c.save(); c.translate(Ink.px(112), ny); it.note.draw(c); c.restore();
                    ny += it.note.getHeight();
                }
                pm.setColor(fg2);
                c.drawText(Ink.ellipsize(it.meta, pm, w - Ink.px(80 + 32)), Ink.px(80), ny + Ink.px(8) + pm.getTextSize(), pm);
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            lp.track(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x0 = e.getX(); y0 = e.getY();
                    pressed = itemAt(y0);
                    if (pressed >= 0) Ink.refresh(this, Ink.FAST);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (pressed >= 0 && (Math.abs(e.getY() - y0) > Ink.px(Ink.PRESS_SLOP) || Math.abs(e.getX() - x0) > Ink.px(Ink.PRESS_SLOP))) { pressed = -1; Ink.refresh(this, Ink.FAST); postDelayed(settle, 250); }
                    return true;
                case MotionEvent.ACTION_UP: {
                    int i = pressed;
                    pressed = -1;
                    if (i >= 0 && i < items.size()) { Row r = items.get(i).row; Ink.refresh(this, Ink.PARTIAL); host.jump(r.position, r.fraction); }
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                    if (pressed >= 0) { pressed = -1; Ink.refresh(this, Ink.FAST); postDelayed(settle, 250); }
                    return true;
            }
            return true;
        }

        private final Runnable settle = new Runnable() { @Override public void run() { if (getWindowToken() != null) Ink.refresh(ItemsPage.this, Ink.PARTIAL); } };

        private void menu(int i) {
            if (i < 0 || i >= items.size()) return;
            final Row r = items.get(i).row;
            final int[] loc = new int[2];
            getLocationInWindow(loc);
            final int y = loc[1] + top(i);
            View anchor = new View(getContext()) {
                @Override public void getLocationInWindow(int[] out) { out[0] = 0; out[1] = y; }
            };
            anchor.layout(0, 0, 10, Ink.px(40));
            new PopoverMenu(getContext())
                    .add(R.drawable.ic_edit, "Edit note…", new Runnable() { @Override public void run() { ui.editNote(r); } })
                    .add(R.drawable.ic_highlight, "Change style", new Runnable() { @Override public void run() { styleMenu(r, y); } })
                    .add(R.drawable.ic_copy, "Copy", new Runnable() { @Override public void run() { ui.copyRow(r); } })
                    .add(R.drawable.ic_trash, "Delete", new Runnable() { @Override public void run() { ui.confirmDelete(r); } })
                    .showBelow(ui.overlays(), anchor);
        }

        private void styleMenu(final Row r, int y) {
            final SelectionPopover[] ref = new SelectionPopover[1];
            ref[0] = new SelectionPopover(getContext(), r.style, new int[0], new SelectionPopover.Listener() {
                @Override public void style(int s) { ui.overlays().pop(ref[0], false); ui.setStyle(r, s); }
                @Override public void action(int a) { }
            });
            int halo = SelectionPopover.halo();
            ui.overlays().push(ref[0], Gravity.TOP | Gravity.LEFT, Ink.px(32) - halo, Math.max(0, y - halo), Overlays.WRAP, Overlays.WRAP, true, null);
        }
    }
}
