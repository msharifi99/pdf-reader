package app.quire.eink.core;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.os.Handler;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import app.quire.eink.sync.Local;

/**
 * Library queries and writes. Everything is synchronous and cheap (indexed SQLite); call from the worker or a
 * short background job, never from the UI thread for big pages. Reads on the UI thread are fine only for single rows.
 * Any write that changes what the library shows calls {@link #changed()}: listeners run on the UI thread, at most
 * once per {@link #NOTIFY_MS} (each e-ink repaint is expensive).
 */
public final class BookStore {
    public static final long NOTIFY_MS = 500;
    /** Progress samples longer than this (an idle page) are ignored for the pace estimate. */
    private static final int MAX_PAGE_SECONDS = 600;

    public interface Listener { void onLibraryChanged(); }

    /** A collection and the number of (visible) books in it. */
    public static final class BookCollection {
        public final long id; public final String name; public int count;   // count: the add-to-collection sheet adjusts it live
        /** Kept offline on this Device (sync story 15). */
        public final boolean offline;
        BookCollection(long id, String name, int count, boolean offline) { this.id = id; this.name = name; this.count = count; this.offline = offline; }
    }

    private static final String COLS = "b.id,b.path,b.format,b.title,b.author,b.size,b.added_at,b.last_opened_at," +
            "b.page_count_hint,b.cover_state,b.missing,b.hidden,p.position,p.fraction,p.finished,p.reading_seconds," +
            "p.sec_per_fraction,p.hist_n,b.sync_id,b.download_state,b.upload_state,b.kept";
    private static final String FROM = " FROM books b LEFT JOIN progress p ON p.book_id=b.id";

    private final Db helper;
    private final Handler ui;
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private boolean notifyPending;
    private long lastNotify;

    public BookStore(Db helper, Handler ui) { this.helper = helper; this.ui = ui; }

    SQLiteDatabase db() { return helper.getWritableDatabase(); }

    /** Opens (and creates/migrates) the DB. Call once from the worker at startup. */
    public void warm() { db(); }

    // ---- change notification (UI thread, coalesced) ----

    public void addListener(Listener l) { if (!listeners.contains(l)) listeners.add(l); }
    public void removeListener(Listener l) { listeners.remove(l); }

    /** Any thread. Schedules one coalesced callback to the listeners. */
    public void changed() {
        synchronized (this) {
            if (notifyPending) return;
            notifyPending = true;
        }
        long wait = Math.max(0, lastNotify + NOTIFY_MS - SystemClock.elapsedRealtime());
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                synchronized (BookStore.this) { notifyPending = false; }
                lastNotify = SystemClock.elapsedRealtime();
                for (Listener l : listeners) l.onLibraryChanged();
            }
        }, wait);
    }

    // ---- reading ----

    private static Book row(Cursor c) {
        return new Book(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getLong(5),
                c.getLong(6), c.getLong(7), c.getInt(8), c.getInt(9), c.getInt(10) != 0, c.getInt(11) != 0,
                c.getString(12), c.getFloat(13), c.getInt(14) != 0, c.getLong(15), c.getDouble(16), c.getInt(17),
                c.getString(18), c.getString(19), c.getString(20), c.getInt(21) != 0);
    }

    private List<Book> queryBooks(String where, String[] args, String order, String limit) {
        List<Book> out = new ArrayList<>();
        Cursor c = db().rawQuery("SELECT " + COLS + FROM + " WHERE " + where + (order == null ? "" : " ORDER BY " + order)
                + (limit == null ? "" : " LIMIT " + limit), args);
        try { while (c.moveToNext()) out.add(row(c)); } finally { c.close(); }
        return out;
    }

    /** One page of the library for the given sort/filter/search. */
    public List<Book> list(LibQuery q) {
        List<String> args = new ArrayList<>();
        String where = q.where(args);
        String limit = q.limit > 0 ? q.limit + " OFFSET " + Math.max(0, q.offset) : null;
        return queryBooks(where, args.toArray(new String[0]), q.orderBy(), limit);
    }

    /** Total matches (ignores offset/limit), for "Page 1 of 6" and "All books 42". */
    public int count(LibQuery q) {
        List<String> args = new ArrayList<>();
        Cursor c = db().rawQuery("SELECT COUNT(*)" + FROM + " WHERE " + q.where(args), args.toArray(new String[0]));
        try { return c.moveToFirst() ? c.getInt(0) : 0; } finally { c.close(); }
    }

    /** The most recently read unfinished book that is still on disk, or null. */
    public Book continueReading() {
        List<Book> l = queryBooks("b.hidden=0 AND b.trashed=0 AND b.missing=0 AND b.last_opened_at>0 AND COALESCE(p.finished,0)=0 " +
                "AND COALESCE(p.fraction,0)<1", null, "b.last_opened_at DESC", "1");
        return l.isEmpty() ? null : l.get(0);
    }

    public Book get(long id) {
        List<Book> l = queryBooks("b.id=?", new String[]{Long.toString(id)}, null, "1");
        return l.isEmpty() ? null : l.get(0);
    }

    public Book getByPath(String path) {
        List<Book> l = queryBooks("b.path=?", new String[]{path}, null, "1");
        if (l.isEmpty()) {
            // /sdcard is a symlink to /mnt/sdcard; the scanner stores the resolved form
            try {
                String canon = new java.io.File(path).getCanonicalPath();
                if (!canon.equals(path)) l = queryBooks("b.path=?", new String[]{canon}, null, "1");
            } catch (java.io.IOException ignored) {}
        }
        return l.isEmpty() ? null : l.get(0);
    }

    /** Distinct formats present (for deciding whether to show the format badge), e.g. ["epub","pdf"]. */
    public List<String> formats() {
        List<String> out = new ArrayList<>();
        Cursor c = db().rawQuery("SELECT DISTINCT format FROM books WHERE hidden=0", null);
        try { while (c.moveToNext()) out.add(c.getString(0)); } finally { c.close(); }
        return out;
    }

    // ---- progress ----

    /**
     * Saves the reading position. {@code readSeconds} = time spent since the previous save (0 if unknown); it feeds
     * the pace estimate behind "3 h 43 min left" (only small forward moves count). Also marks the book as the most
     * recently read. Cheap, but a disk write: post to the worker from the reader.
     */
    public void setProgress(long bookId, String position, float fraction, boolean finished, int readSeconds) {
        SQLiteDatabase d = db();
        long now = System.currentTimeMillis();
        fraction = Math.max(0f, Math.min(1f, fraction));
        d.beginTransaction();
        try {
            double spf = 0; int hist = 0; float old = 0;
            String oldStatus = Local.status(d, bookId);
            Cursor c = d.rawQuery("SELECT fraction,sec_per_fraction,hist_n FROM progress WHERE book_id=?",
                    new String[]{Long.toString(bookId)});
            try { if (c.moveToFirst()) { old = c.getFloat(0); spf = c.getDouble(1); hist = c.getInt(2); } } finally { c.close(); }
            float df = fraction - old;
            int secs = Math.max(0, Math.min(readSeconds, MAX_PAGE_SECONDS));
            if (secs > 0 && df > 0 && df <= 0.05f) {
                double sample = secs / df;
                spf = hist == 0 ? sample : spf * 0.8 + sample * 0.2;
                hist++;
            }
            d.execSQL("INSERT OR IGNORE INTO progress(book_id) VALUES(?)", new Object[]{bookId});
            d.execSQL("UPDATE progress SET position=?,fraction=?,finished=?,updated_at=?,reading_seconds=reading_seconds+?," +
                    "sec_per_fraction=?,hist_n=? WHERE book_id=?",
                    new Object[]{position, (double) fraction, finished ? 1 : 0, now, secs, spf, hist, bookId});
            d.execSQL("UPDATE books SET last_opened_at=? WHERE id=?", new Object[]{now, bookId});
            Local.recordProgress(d, bookId);
            if (!oldStatus.equals(Local.status(d, bookId))) Local.recordStatus(d, bookId);
            d.setTransactionSuccessful();
        } finally { d.endTransaction(); }
        changed();
    }

    /** Mark opened now (Resume / open a book) so it becomes the continue-reading book. */
    public void markOpened(long bookId) {
        db().execSQL("UPDATE books SET last_opened_at=? WHERE id=?", new Object[]{System.currentTimeMillis(), bookId});
        changed();
    }

    /** "Mark as finished" (fraction 1) or "Mark as unread" (progress row removed, back to New). */
    public void setFinished(long bookId, boolean finished) {
        SQLiteDatabase d = db();
        if (finished) {
            d.execSQL("INSERT OR IGNORE INTO progress(book_id) VALUES(?)", new Object[]{bookId});
            d.execSQL("UPDATE progress SET finished=1,fraction=1,updated_at=? WHERE book_id=?",
                    new Object[]{System.currentTimeMillis(), bookId});
            Local.recordStatus(d, bookId);
        } else resetProgress(bookId);
        changed();
    }

    /** "Reset progress": forgets position, pace and the opened state. */
    public void resetProgress(long bookId) {
        SQLiteDatabase d = db();
        d.execSQL("DELETE FROM progress WHERE book_id=?", new Object[]{bookId});
        d.execSQL("UPDATE books SET last_opened_at=0 WHERE id=?", new Object[]{bookId});
        if (Local.bookSyncId(d, bookId) != null) {
            d.execSQL("INSERT OR IGNORE INTO progress(book_id, updated_at) VALUES(?, ?)", new Object[]{bookId, System.currentTimeMillis()});
            Local.recordProgress(d, bookId);   // back to the start on every Device
            Local.recordStatus(d, bookId);
        }
        changed();
    }

    // ---- book edits ----

    public void setHidden(long bookId, boolean hidden) {
        db().execSQL("UPDATE books SET hidden=? WHERE id=?", new Object[]{hidden ? 1 : 0, bookId});
        changed();
    }

    /** User edit: scans and metadata extraction never overwrite it afterwards. */
    public void setTitleAuthor(long bookId, String title, String author) {
        db().execSQL("UPDATE books SET title=?,author=?,title_user=1 WHERE id=?", new Object[]{title, author, bookId});
        Local.recordTitleAuthor(db(), bookId);
        changed();
    }

    /** "Locate file...": point a (missing) book at a new file. Keeps progress and highlights. */
    public void relink(long bookId, String newPath) {
        java.io.File f = new java.io.File(newPath);
        ContentValues v = new ContentValues();
        v.put("path", newPath); v.put("missing", 0); v.put("size", f.length()); v.put("mtime", f.lastModified());
        v.put("fingerprint", Scanner.fingerprint(f)); v.put("format", Names.extension(newPath));
        db().update("books", v, "id=?", new String[]{Long.toString(bookId)});
        changed();
    }

    /** Permanently drops the row (and progress, annotations, collection links via cascade). The file is untouched. */
    public void deleteBook(long bookId) {
        db().execSQL("DELETE FROM fts_pages WHERE book_id=?", new Object[]{bookId});
        db().execSQL("DELETE FROM books WHERE id=?", new Object[]{bookId});
        changed();
    }

    // ---- per-book typography override (flat JSON in books.typography; null = use the global one) ----

    public String getBookTypography(long bookId) {
        Cursor c = db().rawQuery("SELECT typography FROM books WHERE id=?", new String[]{Long.toString(bookId)});
        try { return c.moveToFirst() ? c.getString(0) : null; } finally { c.close(); }
    }

    public void setBookTypography(long bookId, String jsonOrNull) {
        db().execSQL("UPDATE books SET typography=? WHERE id=?", new Object[]{jsonOrNull, bookId});
    }

    // ---- collections ----

    /** All collections with counts, by name. */
    public List<BookCollection> collections() {
        List<BookCollection> out = new ArrayList<>();
        Cursor c = db().rawQuery("SELECT c.id,c.name,(SELECT COUNT(*) FROM collection_books cb JOIN books b ON b.id=cb.book_id " +
                "WHERE cb.collection_id=c.id AND b.hidden=0 AND b.trashed=0), c.offline_here FROM collections c ORDER BY c.name COLLATE LOCALIZED", null);
        try { while (c.moveToNext()) out.add(new BookCollection(c.getLong(0), c.getString(1), c.getInt(2), c.getInt(3) == 1)); } finally { c.close(); }
        return out;
    }

    /** Creates a collection; returns its id, or the existing id if the name (case-insensitive) is taken. */
    public long createCollection(String name) {
        name = name.trim();
        ContentValues v = new ContentValues();
        String uuid = Local.newId();
        v.put("name", name); v.put("created_at", System.currentTimeMillis()); v.put("uuid", uuid);
        long id = db().insertWithOnConflict("collections", null, v, SQLiteDatabase.CONFLICT_IGNORE);
        if (id >= 0) Local.recordCollection(db(), uuid, name, false);
        if (id < 0) {
            Cursor c = db().rawQuery("SELECT id FROM collections WHERE name=?", new String[]{name});
            try { if (c.moveToFirst()) id = c.getLong(0); } finally { c.close(); }
        }
        changed();
        return id;
    }

    /** @return false if another collection already has that name. */
    public boolean renameCollection(long id, String name) {
        try {
            db().execSQL("UPDATE collections SET name=? WHERE id=?", new Object[]{name.trim(), id});
        } catch (SQLiteException e) { return false; }
        Local.recordCollection(db(), Local.collectionUuid(db(), id), name.trim(), false);
        changed();
        return true;
    }

    public void deleteCollection(long id) {
        Local.recordCollection(db(), Local.collectionUuid(db(), id), null, true);
        db().execSQL("DELETE FROM collections WHERE id=?", new Object[]{id});
        changed();
    }

    public void addToCollection(long collectionId, long bookId) {
        db().execSQL("INSERT OR IGNORE INTO collection_books(collection_id,book_id) VALUES(?,?)", new Object[]{collectionId, bookId});
        Local.recordMembership(db(), collectionId, bookId, true);
        changed();
    }

    public void removeFromCollection(long collectionId, long bookId) {
        db().execSQL("DELETE FROM collection_books WHERE collection_id=? AND book_id=?", new Object[]{collectionId, bookId});
        Local.recordMembership(db(), collectionId, bookId, false);
        changed();
    }

    /** Ids of the collections this book is in (for the check toggles in "Add to collection..."). */
    public List<Long> collectionsOf(long bookId) {
        List<Long> out = new ArrayList<>();
        Cursor c = db().rawQuery("SELECT collection_id FROM collection_books WHERE book_id=?", new String[]{Long.toString(bookId)});
        try { while (c.moveToNext()) out.add(c.getLong(0)); } finally { c.close(); }
        return out;
    }
}
