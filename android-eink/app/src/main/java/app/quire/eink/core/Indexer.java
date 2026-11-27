package app.quire.eink.core;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;

import com.artifex.mupdf.fitz.Location;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.quire.eink.engine.Doc;

/**
 * Library full-text index (fts_pages + index_state + index_meta). One book at a time, in slices of about 25 ms on the
 * single MuPDF worker at Worker.INDEX priority, with a pause between slices (about 60 % duty) so the second core and the
 * battery get a rest. It only runs while the app is in the foreground and the reader has not turned a page for IDLE_MS.
 *
 * Unit stored in fts_pages.page: the chapter for reflowable books, the page index for fixed layout. Each row is one page's
 * text in SearchText.forIndex form. Resumable: index_meta.next_unit/next_page advance in the same transaction as the rows.
 * States (index_state.state): 1 partial, 2 done, 3 skipped/failed (index_meta.reason says why: no_text, comic, big, failed).
 */
public final class Indexer {
    public static final int VERSION = 1;
    private static final String TAG = "QuireIndex";
    private static final long SLICE_MS = 25, GAP_MS = 15, IDLE_MS = 5000;
    private static final int W = 758, H = 1024, MAX_UNITS = 2000, MAX_PAGES = 3000, SAMPLE = 5, ROW_CAP = 30000;
    private static final long MAX_BYTES = 400L << 20;

    /** A full-text hit for the library screen. */
    public static final class Hit {
        public long bookId; public int unit; public boolean fixed; public String title, author; public SearchText.Snip snip; public String token;
    }

    private final BookStore books;
    private final Worker worker;
    private final Handler ui;
    private boolean fg, running, tableOk;
    private volatile long lastTouch;
    private Job cur;
    private final Runnable step = new Runnable() { @Override public void run() { Indexer.this.step(); } };
    private final Runnable resume = new Runnable() { @Override public void run() { worker.post(Worker.INDEX, step); } };

    public Indexer(BookStore books, Worker worker) { this.books = books; this.worker = worker; this.ui = worker.ui; }

    // ---- policy hooks ----------------------------------------------------------------------------------------------

    /** The reader showed a page: hold off for IDLE_MS. */
    public void touch() { lastTouch = SystemClock.elapsedRealtime(); }

    public synchronized void setForeground(boolean on) { fg = on; if (on) kick(); }

    /** Start (or continue) indexing. Cheap when already running. */
    public synchronized void kick() {
        if (running || !fg) return;
        running = true;
        worker.post(Worker.INDEX, step);
    }

    private synchronized void stop() { running = false; }

    private void step() {
        boolean again = true;
        try {
            if (!fg) { closeCur(); stop(); return; }
            long idle = SystemClock.elapsedRealtime() - lastTouch;
            // again = false: the finally block must not post a second resume (that doubled the step chains on every
            // wait, flooding the INDEX queue with "nothing to index" passes and starving in-book search)
            if (lastTouch != 0 && idle < IDLE_MS) { again = false; ui.postDelayed(resume, IDLE_MS - idle + 50); return; }
            if (cur == null) {
                cur = next();
                if (cur == null) { stop(); again = false; return; }
            }
            if (!cur.slice(SLICE_MS)) closeCur();
        } catch (Throwable t) {
            Log.w(TAG, "index step failed: " + t);
            if (cur != null) cur.fail("failed");
            closeCur();
        } finally {
            if (again && running) ui.postDelayed(resume, GAP_MS);
        }
    }

    private void closeCur() { if (cur != null) { cur.close(); cur = null; } }

    // ---- DB -----------------------------------------------------------------------------------------------------------

    private SQLiteDatabase db() {
        SQLiteDatabase d = books.db();
        if (!tableOk) {
            d.execSQL("CREATE TABLE IF NOT EXISTS index_meta(book_id INTEGER PRIMARY KEY REFERENCES books(id) ON DELETE CASCADE," +
                    "fingerprint TEXT, next_unit INTEGER NOT NULL DEFAULT 0, next_page INTEGER NOT NULL DEFAULT 0," +
                    "attempts INTEGER NOT NULL DEFAULT 0, reason TEXT)");
            tableOk = true;
        }
        return d;
    }

    /** {books done, books total}: done = indexed or skipped under the current version and fingerprint. */
    public int[] status() {
        SQLiteDatabase d = db();
        int[] r = new int[2];
        Cursor c = d.rawQuery("SELECT COUNT(*), SUM(CASE WHEN s.state IN (2,3) AND s.version=? AND m.fingerprint=b.fingerprint THEN 1 ELSE 0 END) " +
                "FROM books b LEFT JOIN index_state s ON s.book_id=b.id LEFT JOIN index_meta m ON m.book_id=b.id WHERE b.hidden=0 AND b.missing=0",
                new String[]{Integer.toString(VERSION)});
        try { if (c.moveToFirst()) { r[1] = c.getInt(0); r[0] = c.getInt(1); } } finally { c.close(); }
        return r;
    }

    /** Settings "Rebuild search index": forget everything and start over. */
    public void rebuild() {
        SQLiteDatabase d = db();
        d.beginTransaction();
        try {
            d.execSQL("DELETE FROM fts_pages");
            d.execSQL("DELETE FROM index_state");
            d.execSQL("DELETE FROM index_meta");
            d.setTransactionSuccessful();
        } finally { d.endTransaction(); }
        kick();
    }

    private void clearBook(SQLiteDatabase d, long id) {
        d.execSQL("DELETE FROM fts_pages WHERE book_id=?", new Object[]{id});
        d.execSQL("DELETE FROM index_state WHERE book_id=?", new Object[]{id});
        d.execSQL("DELETE FROM index_meta WHERE book_id=?", new Object[]{id});
    }

    private void setState(SQLiteDatabase d, long id, int state, int pages) {
        d.execSQL("INSERT OR REPLACE INTO index_state(book_id,state,pages,version,updated_at) VALUES(?,?,?,?,?)",
                new Object[]{id, state, pages, VERSION, System.currentTimeMillis()});
    }

    /** The next book that needs work (most recently read first), or null. Skips comics and oversized files on the spot. */
    private Job next() {
        SQLiteDatabase d = db();
        d.execSQL("DELETE FROM fts_pages WHERE book_id NOT IN (SELECT id FROM books)");
        for (int guard = 0; guard < 200; guard++) {
            Cursor c = d.rawQuery("SELECT b.id,b.path,b.fingerprint,b.format,b.size,m.fingerprint,m.next_unit,m.next_page,m.attempts,s.version " +
                    "FROM books b LEFT JOIN index_state s ON s.book_id=b.id LEFT JOIN index_meta m ON m.book_id=b.id " +
                    "WHERE b.hidden=0 AND b.missing=0 AND (s.book_id IS NULL OR s.version<>? OR s.state IN (0,1) OR m.fingerprint IS NULL OR m.fingerprint<>b.fingerprint) " +
                    "ORDER BY b.last_opened_at DESC, b.id LIMIT 1", new String[]{Integer.toString(VERSION)});
            long id; String path, fp, fmt, mfp; long size; int unit, page, attempts, ver;
            try {
                if (!c.moveToFirst()) { int[] st = status(); Log.i(TAG, "nothing to index: " + st[0] + " of " + st[1]); return null; }
                id = c.getLong(0); path = c.getString(1); fp = c.getString(2); fmt = c.getString(3); size = c.getLong(4);
                mfp = c.getString(5); unit = c.getInt(6); page = c.getInt(7); attempts = c.getInt(8); ver = c.isNull(9) ? -1 : c.getInt(9);
            } finally { c.close(); }
            boolean fresh = mfp == null || !mfp.equals(fp) || ver != VERSION;
            if (fresh) { clearBook(d, id); unit = 0; page = 0; attempts = 0; }
            String f = fmt == null ? "" : fmt.toLowerCase();
            String skip = f.equals("cbz") || f.equals("cbr") || f.matches("png|jpe?g|tiff?|gif|bmp") ? "comic"
                    : size > MAX_BYTES ? "big" : !new File(path).exists() ? "failed" : attempts >= 3 ? "failed" : null;
            if (skip != null) { markSkipped(d, id, fp, skip); continue; }
            d.execSQL("INSERT OR REPLACE INTO index_meta(book_id,fingerprint,next_unit,next_page,attempts,reason) VALUES(?,?,?,?,?,NULL)",
                    new Object[]{id, fp, unit, page, attempts + 1});
            setState(d, id, 1, 0);
            Log.i(TAG, "indexing book " + id + " fmt=" + f + " size=" + size + (fresh ? "" : " resume@" + unit));
            return new Job(id, path, f, unit, page);
        }
        return null;
    }

    private void markSkipped(SQLiteDatabase d, long id, String fp, String reason) {
        d.execSQL("INSERT OR REPLACE INTO index_meta(book_id,fingerprint,next_unit,next_page,attempts,reason) VALUES(?,?,0,0,0,?)", new Object[]{id, fp, reason});
        setState(d, id, 3, 0);
        Log.i(TAG, "book " + id + " skipped: " + reason);
    }

    // ---- one book --------------------------------------------------------------------------------------------------

    private final class Job {
        final long id; final String path; final boolean pdfLike;
        Doc doc; boolean reflow, opened;
        int unit, page, units, inUnit = -1, pages, rows;
        final ArrayList<Object[]> buf = new ArrayList<>();   // {unit, text}
        boolean sampling;
        long t0 = SystemClock.elapsedRealtime();

        Job(long id, String path, String fmt, int unit, int page) {
            this.id = id; this.path = path; this.unit = unit; this.page = page;
            pdfLike = !fmt.equals("epub") && !fmt.equals("mobi") && !fmt.equals("azw3") && !fmt.equals("fb2");
            sampling = unit == 0 && page == 0;
        }

        /** @return true while there is more to do. */
        boolean slice(long budget) throws Exception {
            long end = SystemClock.elapsedRealtime() + budget;
            if (doc == null) {
                doc = new Doc(path, null, W, H);
                reflow = doc.reflowable;
                if (reflow) { doc.layout(28 * 72f / Doc.DPI); units = doc.chapterCount(); }
                else { doc.countSome(Long.MAX_VALUE); units = Math.min(MAX_UNITS, doc.pageCount()); }
                if (units == 0) { fail("no_text"); return false; }
            }
            boolean done = false;
            while (SystemClock.elapsedRealtime() < end || sampling) {
                if (unit >= units || pages >= MAX_PAGES) { done = true; break; }
                Location loc;
                if (reflow) {
                    if (inUnit < 0) { inUnit = doc.pagesInChapter(unit); if (inUnit == 0) { unit++; inUnit = -1; page = 0; continue; } }
                    if (page >= inUnit) { unit++; page = 0; inUnit = -1; continue; }
                    loc = new Location(unit, page++);
                } else loc = doc.locOf(unit++);
                String t = SearchText.forIndex(SearchText.norm(doc.pageText(loc)));
                pages++;
                if (t.length() > 0) buf.add(new Object[]{reflow ? loc.chapter : unit - 1, t.length() > ROW_CAP ? t.substring(0, ROW_CAP) : t});
                if (sampling && !reflow && pages >= SAMPLE) {   // fixed layout: no text on the first pages means a scan
                    sampling = false;
                    if (buf.isEmpty()) { fail("no_text"); return false; }
                } else if (sampling && reflow && pages >= SAMPLE) sampling = false;
            }
            flush(done);
            return !done;
        }

        void flush(boolean done) {
            SQLiteDatabase d = db();
            d.beginTransaction();
            try {
                if (!buf.isEmpty()) {
                    SQLiteStatement st = d.compileStatement("INSERT INTO fts_pages(book_id,page,text) VALUES(?,?,?)");
                    try {
                        for (Object[] r : buf) { st.bindLong(1, id); st.bindLong(2, (Integer) r[0]); st.bindString(3, (String) r[1]); st.execute(); }
                    } finally { st.close(); }
                    rows += buf.size();
                    buf.clear();
                }
                d.execSQL("UPDATE index_meta SET next_unit=?,next_page=?,attempts=0 WHERE book_id=?", new Object[]{unit, reflow ? page : 0, id});
                setState(d, id, done ? 2 : 1, rows);
                d.setTransactionSuccessful();
            } finally { d.endTransaction(); }
            if (done) Log.i(TAG, "book " + id + " done: " + rows + " page rows in " + (SystemClock.elapsedRealtime() - t0) + " ms (wall)");
        }

        void fail(String reason) {
            SQLiteDatabase d = db();
            d.beginTransaction();
            try {
                d.execSQL("DELETE FROM fts_pages WHERE book_id=?", new Object[]{id});
                d.execSQL("UPDATE index_meta SET reason=? WHERE book_id=?", new Object[]{reason, id});
                setState(d, id, 3, 0);
                d.setTransactionSuccessful();
            } finally { d.endTransaction(); }
            Log.i(TAG, "book " + id + " skipped: " + reason);
        }

        void close() { if (doc != null) { try { doc.close(); } catch (Throwable ignored) {} doc = null; } }
    }

    // ---- library search ----------------------------------------------------------------------------------------------

    /** Full-text hits for a query (AND of words, "word*" = prefix), at most 300, books in index order. Run off the UI thread. */
    public List<Hit> search(String query) {
        List<Hit> out = new ArrayList<>();
        String q = SearchText.ftsQuery(query);
        if (q == null) return out;
        List<SearchText.Term> terms = SearchText.terms(query);
        SQLiteDatabase d = db();
        Map<Long, String[]> live = new HashMap<>();
        Cursor bc = d.rawQuery("SELECT id,title,author,format FROM books WHERE hidden=0 AND missing=0", null);
        try { while (bc.moveToNext()) live.put(bc.getLong(0), new String[]{bc.getString(1), bc.getString(2), bc.getString(3)}); } finally { bc.close(); }
        Cursor c;
        try { c = d.rawQuery("SELECT book_id,page,text FROM fts_pages WHERE fts_pages MATCH ? LIMIT 600", new String[]{q}); }
        catch (RuntimeException e) { Log.w(TAG, "fts query failed: " + e); return out; }
        try {
            while (c.moveToNext() && out.size() < 300) {
                String[] b = live.get(c.getLong(0));
                if (b == null) continue;
                SearchText.Found f = SearchText.find(c.getString(2), terms, 50, 90);
                if (f == null) continue;
                Hit h = new Hit();
                h.bookId = c.getLong(0); h.unit = c.getInt(1); h.title = b[0]; h.author = b[1]; h.fixed = !b[2].toLowerCase().matches("epub|mobi|azw3?|fb2"); h.snip = f.snip; h.token = f.token;
                out.add(h);
            }
        } finally { c.close(); }
        return out;
    }
}
