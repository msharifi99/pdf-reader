package app.quire.eink.core;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.util.ArrayList;
import java.util.List;

import app.quire.eink.sync.Local;

/**
 * DAO over the {@code annotations} table: highlights (kind "highlight", optional note) and bookmarks (kind "bookmark").
 * Every method is synchronous; callers do writes on the worker (see annot.BookAnnots) and cheap reads anywhere.
 *
 * Column use: position = jump position (reader position string, see engine.Doc.positionOf), text = quote (bookmark: the
 * page's first words), chapter = contents title, fraction = 0..1 for sorting, end_position = anchor
 * {@code unit US prefix US suffix} where unit is the chapter index (reflowable) or page index (fixed) and prefix/suffix are
 * ~32 characters of context around the quote.
 */
public final class Annotations {
    public static final String HIGHLIGHT = "highlight", BOOKMARK = "bookmark";
    private static final char US = '\u001f';

    /** One row. note and style are mutable (UI thread writes, worker reads); id is set once the insert ran (0 before). */
    public static final class Row {
        public volatile long id;
        public final long bookId;
        public final String kind, position, text, chapter, prefix, suffix;
        public final int unit;
        public final float fraction;
        public final long createdAt;
        public volatile int style;
        public volatile String note;

        public Row(long id, long bookId, String kind, String position, String text, String chapter, int unit, String prefix, String suffix,
                   int style, String note, float fraction, long createdAt) {
            this.id = id; this.bookId = bookId; this.kind = kind; this.position = position == null ? "" : position;
            this.text = text == null ? "" : text; this.chapter = chapter == null ? "" : chapter;
            this.unit = unit; this.prefix = prefix == null ? "" : prefix; this.suffix = suffix == null ? "" : suffix;
            this.style = style; this.note = note == null || note.trim().length() == 0 ? null : note;
            this.fraction = fraction; this.createdAt = createdAt;
        }

        public boolean isBookmark() { return BOOKMARK.equals(kind); }
        public boolean hasNote() { return note != null; }
        public String anchor() { return unit + String.valueOf(US) + prefix + US + suffix; }
    }

    /** Parses "unit US prefix US suffix"; unit -1 when malformed. Returns {unit, prefix, suffix}. */
    public static String[] parseAnchor(String a) {
        String[] f = a == null ? new String[0] : a.split(String.valueOf(US), -1);
        if (f.length < 3) return new String[]{"-1", "", ""};
        return f;
    }

    private final Db helper;
    public Annotations(Db helper) { this.helper = helper; }

    private SQLiteDatabase db() { return helper.getWritableDatabase(); }

    private static final String COLS = "id,book_id,kind,position,end_position,text,note,style,chapter,fraction,created_at";

    private static Row read(Cursor c) {
        String[] a = parseAnchor(c.getString(4));
        int unit;
        try { unit = Integer.parseInt(a[0]); } catch (NumberFormatException e) { unit = -1; }
        return new Row(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getString(5), c.getString(8), unit, a[1], a[2],
                c.getInt(7), c.getString(6), c.getFloat(9), c.getLong(10));
    }

    /** All annotations of a book in reading order (fraction, then creation). */
    public List<Row> list(long bookId) {
        List<Row> out = new ArrayList<>();
        Cursor c = db().rawQuery("SELECT " + COLS + " FROM annotations WHERE book_id=? AND deleted=0 ORDER BY fraction, id", new String[]{Long.toString(bookId)});
        try { while (c.moveToNext()) out.add(read(c)); } finally { c.close(); }
        return out;
    }

    /** Inserts r and sets r.id. */
    public void add(Row r) {
        ContentValues v = new ContentValues();
        long now = System.currentTimeMillis();
        v.put("book_id", r.bookId); v.put("kind", r.kind); v.put("position", r.position); v.put("end_position", r.anchor());
        v.put("text", r.text); v.put("note", r.note); v.put("style", r.style); v.put("chapter", r.chapter);
        v.put("fraction", r.fraction); v.put("created_at", r.createdAt > 0 ? r.createdAt : now); v.put("updated_at", now);
        v.put("uuid", Local.newId());
        r.id = db().insert("annotations", null, v);
        if (r.id > 0) Local.recordAnnotation(db(), r.id);
    }

    public void update(Row r) {
        if (r.id <= 0) return;
        ContentValues v = new ContentValues();
        v.put("note", r.note); v.put("style", r.style); v.put("updated_at", System.currentTimeMillis());
        db().update("annotations", v, "id=?", new String[]{Long.toString(r.id)});
        Local.recordAnnotation(db(), r.id, "note", "color");
    }

    /** Soft delete (Quire Sync: a delete has to reach the other Devices); the UI never sees deleted rows. */
    public void delete(long id) {
        if (id <= 0) return;
        db().execSQL("UPDATE annotations SET deleted=1, deleted_at=?, updated_at=? WHERE id=?", new Object[]{System.currentTimeMillis(), System.currentTimeMillis(), id});
        Local.recordAnnotation(db(), id, "deleted");
    }

    public int count(long bookId, String kind) { return (int) scalar("SELECT COUNT(*) FROM annotations WHERE book_id=? AND kind=? AND deleted=0", Long.toString(bookId), kind); }

    /** Books with at least one highlight, with the highlight count of each: {bookId, count}. */
    public List<long[]> booksWithHighlights() {
        List<long[]> out = new ArrayList<>();
        Cursor c = db().rawQuery("SELECT a.book_id, COUNT(*) FROM annotations a JOIN books b ON b.id=a.book_id WHERE a.kind='highlight' AND a.deleted=0 GROUP BY a.book_id ORDER BY a.book_id", null);
        try { while (c.moveToNext()) out.add(new long[]{c.getLong(0), c.getLong(1)}); } finally { c.close(); }
        return out;
    }

    private long scalar(String sql, String... args) {
        Cursor c = db().rawQuery(sql, args);
        try { return c.moveToFirst() ? c.getLong(0) : 0; } finally { c.close(); }
    }
}
