package app.quire.eink.annot;

import android.util.Log;

import com.artifex.mupdf.fitz.Location;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import app.quire.eink.core.Annotations;
import app.quire.eink.core.Annotations.Row;
import app.quire.eink.core.Worker;
import app.quire.eink.engine.Doc;
import app.quire.eink.engine.FixedStyle;
import app.quire.eink.engine.PageChars;
import app.quire.eink.engine.Reader;

/**
 * The annotations of the open book, kept in memory (copy-on-write list, newest snapshot readable from any thread) and
 * written through to the DB on the worker. Also the reader's overlay provider: it places the highlights of a page's
 * chapter (or page) on the rendered page.
 */
public final class BookAnnots implements Reader.OverlayProvider {
    private static final String TAG = "QuireAnnot";
    private static final Comparator<Row> ORDER = new Comparator<Row>() {
        @Override public int compare(Row a, Row b) { return a.fraction < b.fraction ? -1 : a.fraction > b.fraction ? 1 : a.createdAt < b.createdAt ? -1 : a.createdAt > b.createdAt ? 1 : 0; }
    };

    public final long bookId;
    private final Annotations dao;
    private final Worker worker;
    private volatile List<Row> all = Collections.emptyList();

    public BookAnnots(Annotations dao, Worker worker, long bookId) { this.dao = dao; this.worker = worker; this.bookId = bookId; }

    /** Worker thread: read the book's annotations. */
    public void load() { all = Collections.unmodifiableList(dao.list(bookId)); }

    public List<Row> all() { return all; }

    public List<Row> highlights() { return filter(false); }
    public List<Row> bookmarks() { return filter(true); }

    private List<Row> filter(boolean bookmarks) {
        List<Row> out = new ArrayList<>();
        for (Row r : all) if (r.isBookmark() == bookmarks) out.add(r);
        return out;
    }

    // ---- changes (UI thread; the DB write follows on the worker) -------------------------------------------------

    private Row add(Row r) {
        synchronized (this) {
            List<Row> n = new ArrayList<>(all);
            n.add(r);
            Collections.sort(n, ORDER);
            all = Collections.unmodifiableList(n);
        }
        write(r);
        return r;
    }

    private void write(final Row r) {
        worker.post(Worker.COVER, new Runnable() { @Override public void run() {
            try { if (r.id <= 0) dao.add(r); else dao.update(r); } catch (Throwable t) { Log.w(TAG, "write failed: " + t); }
        } });
    }

    public Row addHighlight(String quote, String prefix, String suffix, int unit, String position, String chapter, float fraction, int style, String note) {
        return add(new Row(0, bookId, Annotations.HIGHLIGHT, position, quote, chapter, unit, prefix, suffix, style, note, fraction, System.currentTimeMillis()));
    }

    public Row addBookmark(String label, int unit, String position, String chapter, float fraction) {
        return add(new Row(0, bookId, Annotations.BOOKMARK, position, label, chapter, unit, "", "", 0, null, fraction, System.currentTimeMillis()));
    }

    public void setStyle(Row r, int style) { r.style = style; write(r); }

    public void setNote(Row r, String note) { r.note = note == null || note.trim().length() == 0 ? null : note.trim(); write(r); }

    public void remove(final Row r) {
        synchronized (this) {
            List<Row> n = new ArrayList<>(all);
            n.remove(r);
            all = Collections.unmodifiableList(n);
        }
        worker.post(Worker.COVER, new Runnable() { @Override public void run() { try { dao.delete(r.id); } catch (Throwable t) { Log.w(TAG, "delete failed: " + t); } } });
    }

    /** The bookmark that sits on the page with this exact position string (same layout), or null. */
    public Row bookmarkAt(String position) {
        if (position == null) return null;
        for (Row r : all) if (r.isBookmark() && r.position.equals(position)) return r;
        return null;
    }

    // ---- overlay (worker) ----------------------------------------------------------------------------------------

    @Override public Object compute(Doc doc, Location loc, int strip, FixedStyle fs) {
        int unit = doc.unitOf(loc);
        List<Row> rows = null;
        boolean needText = false;
        for (Row r : all) {
            if (r.unit != unit) continue;
            if (rows == null) rows = new ArrayList<>();
            rows.add(r);
            needText |= !r.isBookmark() || doc.reflowable;
        }
        if (rows == null) return null;
        PageMarks pm = new PageMarks();
        if (needText) pm.chars = doc.chars(loc, strip, fs);
        PageChars pc = pm.chars;
        for (Row r : rows) {
            if (r.isBookmark()) {
                if (!doc.reflowable) { pm.bookmarked = true; pm.bookmark = r; continue; }
                String key = Match.norm(r.text);
                if (key.length() > 20) key = key.substring(0, 20);
                if (key.length() > 0 ? pc.text.contains(key) : r.position.equals(doc.positionOf(loc))) { pm.bookmarked = true; pm.bookmark = r; }   // a text-less page: by position string
                continue;
            }
            List<int[]> ranges = Match.locate(pc.text, r.text, r.prefix, r.suffix);
            for (int[] rg : ranges) {
                float[] rects = pc.rects(rg[0], rg[1] - 1);
                if (rects.length == 0) continue;
                boolean partial = rg[1] - rg[0] < Match.norm(r.text).length();
                boolean head = partial && rg[0] > 0;   // the first half of a highlight that crosses a page break: the note dot waits for the second
                float left = Float.MAX_VALUE;
                for (int i = 0; i < rects.length; i += 5) left = Math.min(left, rects[i]);
                float bar = doc.reflowable ? Math.max(4, pc.minLeft() - 22) : Math.max(4, left - 12);
                pm.marks.add(new PageMarks.Mark(r, rects, bar, r.hasNote() && !head));
            }
        }
        return pm.marks.isEmpty() && !pm.bookmarked ? null : pm;
    }
}
