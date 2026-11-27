package app.quire.eink.sync;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The database side of sync, the e-ink port of the desktop's sync/local.rs: the outbox and per-field clocks written
 * next to each domain write, and server records applied with per-field last-writer-wins (ADR 0003).
 *
 * Ids on the wire: a book is its server Book ID (books.sync_id), progress uses the Book ID, annotations and
 * collections their uuid column, a membership "collection uuid:book sync_id". Every record* call is a no-op until
 * this Device is paired and for books that aren't Synced Books.
 */
public final class Local {
    private Local() {}

    /** Told about every recorded change (entity name), so the engine can schedule a sync (D12: 30 s after an annotation). */
    public interface OnRecord { void recorded(String entity); }
    public static volatile OnRecord onRecord;

    // ---- sync_state -------------------------------------------------------------------------------------------

    public static String state(SQLiteDatabase db, String key) { return str(db, "SELECT value FROM sync_state WHERE key=?", key); }

    public static void setState(SQLiteDatabase db, String key, String value) {
        if (value == null) db.execSQL("DELETE FROM sync_state WHERE key=?", new Object[]{key});
        else db.execSQL("INSERT OR REPLACE INTO sync_state(key,value) VALUES(?,?)", new Object[]{key, value});
    }

    public static String device(SQLiteDatabase db) { return state(db, "device_id"); }

    public static String deviceName(SQLiteDatabase db) {
        String n = state(db, "device_name");
        return n == null ? "E-reader" : n;
    }

    public static Hlc.Clock loadClock(SQLiteDatabase db) {
        String dev = device(db);
        if (dev == null) return null;
        long off = 0;
        try { off = Long.parseLong(state(db, "clock_offset")); } catch (RuntimeException ignored) {}
        return new Hlc.Clock(dev, Hlc.parse(state(db, "clock_last")), off);
    }

    public static void saveClock(SQLiteDatabase db, Hlc.Clock c) {
        setState(db, "clock_last", c.last().toString());
        setState(db, "clock_offset", Long.toString(c.offsetMs()));
    }

    // ---- small SQL helpers ------------------------------------------------------------------------------------

    static String str(SQLiteDatabase db, String sql, Object... args) {
        Cursor c = db.rawQuery(sql, strings(args));
        try { return c.moveToFirst() && !c.isNull(0) ? c.getString(0) : null; } finally { c.close(); }
    }

    static long num(SQLiteDatabase db, String sql, Object... args) {
        Cursor c = db.rawQuery(sql, strings(args));
        try { return c.moveToFirst() && !c.isNull(0) ? c.getLong(0) : -1; } finally { c.close(); }
    }

    static String[] strings(Object[] a) {
        String[] s = new String[a.length];
        for (int i = 0; i < a.length; i++) s[i] = String.valueOf(a[i]);
        return s;
    }

    public static String newId() { return UUID.randomUUID().toString(); }

    // ---- recording local changes ------------------------------------------------------------------------------

    /** Record changed fields of one synced entity: stamp them, remember each field's HLC, add (or fold into) the outbox op. */
    public static void record(SQLiteDatabase db, String entity, String id, Map<String, Object> vals) { recordAt(db, entity, id, vals, 0); }

    /** {@code atMs} > 0: stamp with this past time (a change made before pairing competes by when it really happened). */
    static void recordAt(SQLiteDatabase db, String entity, String id, Map<String, Object> vals, long atMs) {
        if (vals.isEmpty() || id == null) return;
        db.beginTransaction();
        try {
            Hlc.Clock clock = loadClock(db);
            if (clock == null) return;
            Hlc hlc;
            if (atMs > 0) hlc = new Hlc(atMs, 0, clock.device());
            else {
                hlc = clock.now(System.currentTimeMillis());
                saveClock(db, clock);
            }
            String h = hlc.toString();
            Merge.Fields fields = new Merge.Fields();
            for (Map.Entry<String, Object> e : vals.entrySet()) {
                db.execSQL("INSERT OR REPLACE INTO sync_meta(entity,entity_id,field,hlc) VALUES(?,?,?,?)", new Object[]{entity, id, e.getKey(), h});
                fields.put(e.getKey(), new Merge.Register(e.getValue(), hlc));
            }
            String old = str(db, "SELECT fields FROM sync_outbox WHERE entity=? AND entity_id=?", entity, id);
            // A fresh op_id when folding: if the old op is in flight, the server must not treat this one as its retry.
            String opId = newId();
            if (old != null) {
                Merge.Fields merged;
                try { merged = Merge.Fields.fromJson(Json.parse(old)); } catch (RuntimeException e) { merged = new Merge.Fields(); }
                merged.putAll(fields);
                db.execSQL("UPDATE sync_outbox SET fields=?, op_id=? WHERE entity=? AND entity_id=?", new Object[]{Json.write(merged.toJson()), opId, entity, id});
            } else {
                db.execSQL("INSERT INTO sync_outbox(op_id,entity,entity_id,fields) VALUES(?,?,?,?)", new Object[]{opId, entity, id, Json.write(fields.toJson())});
            }
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
        OnRecord l = onRecord;
        if (l != null) l.recorded(entity);
    }

    public static String bookSyncId(SQLiteDatabase db, long bookId) { return str(db, "SELECT sync_id FROM books WHERE id=?", bookId); }

    static String formatOf(SQLiteDatabase db, long bookId) {
        String f = str(db, "SELECT format FROM books WHERE id=?", bookId);
        return f == null ? "" : f;
    }

    public static boolean paired(SQLiteDatabase db) { return device(db) != null; }

    /** Progress (and the read status it implies) of a book changed here. */
    public static void recordProgress(SQLiteDatabase db, long bookId) { recordProgressAt(db, bookId, false); }

    static void recordProgressAt(SQLiteDatabase db, long bookId, boolean atUpdatedAt) {
        String sid = bookSyncId(db, bookId);
        if (sid == null || !paired(db)) return;
        Cursor c = db.rawQuery("SELECT position, fraction, updated_at FROM progress WHERE book_id=?", new String[]{Long.toString(bookId)});
        String pos; double fraction; long at;
        try {
            if (!c.moveToFirst()) return;
            pos = c.getString(0); fraction = c.getDouble(1); at = c.getLong(2);
        } finally { c.close(); }
        Map<String, Object> p = Convert.toPortable(formatOf(db, bookId), pos, fraction, null);
        p.put("device_id", device(db));
        p.put("device_name", deviceName(db));
        recordAt(db, Merge.PROGRESS, sid, Json.map("position", p), atUpdatedAt && at > 0 ? at : 0);
    }

    /** unread | reading | finished, from the progress row. */
    public static String status(SQLiteDatabase db, long bookId) {
        Cursor c = db.rawQuery("SELECT finished, fraction FROM progress WHERE book_id=?", new String[]{Long.toString(bookId)});
        try {
            if (!c.moveToFirst()) return "unread";
            return c.getInt(0) != 0 ? "finished" : c.getDouble(1) > 0 ? "reading" : "unread";
        } finally { c.close(); }
    }

    public static void recordStatus(SQLiteDatabase db, long bookId) {
        String sid = bookSyncId(db, bookId);
        if (sid != null) record(db, Merge.BOOK, sid, Json.map("status", status(db, bookId)));
    }

    public static void recordTitleAuthor(SQLiteDatabase db, long bookId) {
        String sid = bookSyncId(db, bookId);
        if (sid == null) return;
        Cursor c = db.rawQuery("SELECT title, author FROM books WHERE id=?", new String[]{Long.toString(bookId)});
        try { if (c.moveToFirst()) record(db, Merge.BOOK, sid, Json.map("title", c.getString(0), "author", c.getString(1))); } finally { c.close(); }
    }

    /** An annotation was created ({@code only} empty = every field) or some of its fields changed. */
    public static void recordAnnotation(SQLiteDatabase db, long annotId, String... only) {
        if (!paired(db)) return;
        Cursor c = db.rawQuery("SELECT a.uuid, a.kind, a.position, a.end_position, a.text, a.note, a.style, a.fraction, a.created_at, a.deleted, b.sync_id, b.format " +
                "FROM annotations a JOIN books b ON b.id=a.book_id WHERE a.id=?", new String[]{Long.toString(annotId)});
        Map<String, Object> all;
        String uuid;
        try {
            if (!c.moveToFirst() || c.isNull(10) || c.isNull(0)) return;
            uuid = c.getString(0);
            String[] a = app.quire.eink.core.Annotations.parseAnchor(c.getString(3));
            int unit;
            try { unit = Integer.parseInt(a[0]); } catch (NumberFormatException e) { unit = -1; }
            String note = c.getString(5);
            all = Json.map("book_id", c.getString(10), "kind", c.getString(1), "color", Convert.color(c.getInt(6)),
                    "anchor", Convert.anchorToPortable(c.getString(11), c.getString(2), unit, c.getDouble(7), c.getString(4), a[1], a[2]),
                    "note", note == null || note.trim().isEmpty() ? null : note, "created_at", c.getLong(8), "deleted", c.getInt(9) != 0);
        } finally { c.close(); }
        if (only.length > 0) {
            Map<String, Object> some = Json.map();
            for (String k : only) if (all.containsKey(k)) some.put(k, all.get(k));
            all = some;
        }
        record(db, Merge.ANNOTATION, uuid, all);
    }

    public static String collectionUuid(SQLiteDatabase db, long id) { return str(db, "SELECT uuid FROM collections WHERE id=?", id); }

    public static void recordCollection(SQLiteDatabase db, String uuid, String name, boolean deleted) {
        if (uuid == null) return;
        Map<String, Object> v = Json.map("deleted", deleted);
        if (name != null) v.put("name", name);
        record(db, Merge.COLLECTION, uuid, v);
    }

    public static void recordMembership(SQLiteDatabase db, long collectionId, long bookId, boolean member) {
        String sid = bookSyncId(db, bookId), cid = collectionUuid(db, collectionId);
        if (sid != null && cid != null) record(db, Merge.COLLECTION_BOOK, cid + ":" + sid, Json.map("member", member));
    }

    /** Everything a book carries, recorded when it joins the Remote Library (Add to Library, or matched at pairing). */
    public static void recordBookSnapshot(SQLiteDatabase db, long bookId) {
        String sid = bookSyncId(db, bookId);
        if (sid == null || !paired(db)) return;
        Map<String, Object> v = Json.map("status", status(db, bookId), "deleted", false);
        Cursor c = db.rawQuery("SELECT title, author, title_user FROM books WHERE id=?", new String[]{Long.toString(bookId)});
        try {
            if (c.moveToFirst() && c.getInt(2) != 0) { v.put("title", c.getString(0)); v.put("author", c.getString(1)); }
        } finally { c.close(); }
        record(db, Merge.BOOK, sid, v);
        // Stamped with when it was read, so the more recent reading wins against what the server already has.
        recordProgressAt(db, bookId, true);
        for (long a : ids(db, "SELECT id FROM annotations WHERE book_id=? AND deleted=0", bookId)) recordAnnotation(db, a);
        for (long cid : ids(db, "SELECT collection_id FROM collection_books WHERE book_id=?", bookId)) {
            String u = collectionUuid(db, cid);
            if (u != null && num(db, "SELECT 1 FROM sync_meta WHERE entity=? AND entity_id=? LIMIT 1", Merge.COLLECTION, u) < 0) {
                recordCollection(db, u, str(db, "SELECT name FROM collections WHERE id=?", cid), false);
            }
            recordMembership(db, cid, bookId, true);
        }
    }

    /** At pairing: every collection (they're small and belong to the whole library). */
    public static void recordAllCollections(SQLiteDatabase db) {
        Cursor c = db.rawQuery("SELECT uuid, name FROM collections", null);
        List<String[]> l = new ArrayList<>();
        try { while (c.moveToNext()) l.add(new String[]{c.getString(0), c.getString(1)}); } finally { c.close(); }
        for (String[] r : l) recordCollection(db, r[0], r[1], false);
    }

    static List<Long> ids(SQLiteDatabase db, String sql, Object... args) {
        List<Long> out = new ArrayList<>();
        Cursor c = db.rawQuery(sql, strings(args));
        try { while (c.moveToNext()) out.add(c.getLong(0)); } finally { c.close(); }
        return out;
    }

    // ---- applying server records ------------------------------------------------------------------------------

    /** What applying a page changed. */
    public static final class Effects {
        public boolean library;
        /** Local book ids whose annotations changed (an open reader reloads them). */
        public final List<Long> annotated = new ArrayList<>();
        /** Progress another Device moved: {bookId} and its Device name. */
        public final List<Object[]> moved = new ArrayList<>();
        public final List<Long> readElsewhere = new ArrayList<>();
        public boolean covers;

        void annotated(long id) { library = true; if (!annotated.contains(id)) annotated.add(id); }
    }

    static String meta(SQLiteDatabase db, String entity, String id, String field) {
        return str(db, "SELECT hlc FROM sync_meta WHERE entity=? AND entity_id=? AND field=?", entity, id, field);
    }

    /** The incoming registers that beat what this Device holds; their HLCs become the new per-field clocks. */
    static Merge.Fields winners(SQLiteDatabase db, Merge.Record rec) {
        Merge.Fields out = new Merge.Fields();
        for (Map.Entry<String, Merge.Register> e : rec.fields.entrySet()) {
            String h = e.getValue().hlc.toString(), old = meta(db, rec.entity, rec.id, e.getKey());
            if (old == null || h.compareTo(old) > 0) {
                db.execSQL("INSERT OR REPLACE INTO sync_meta(entity,entity_id,field,hlc) VALUES(?,?,?,?)", new Object[]{rec.entity, rec.id, e.getKey(), h});
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    static Object val(Merge.Record r, String k) { return Merge.value(r.fields, k); }

    static boolean defer(SQLiteDatabase db, Merge.Record rec) {
        db.execSQL("INSERT OR REPLACE INTO sync_pending(entity,entity_id,record) VALUES(?,?,?)", new Object[]{rec.entity, rec.id, Json.write(rec.toJson())});
        return false;
    }

    static long localBook(SQLiteDatabase db, String syncId) { return syncId == null ? -1 : num(db, "SELECT id FROM books WHERE sync_id=?", syncId); }

    /** Apply one server record. False when it has to wait for another record (kept in sync_pending). */
    public static boolean apply(SQLiteDatabase db, Merge.Record rec, Effects fx, File libraryDir) {
        switch (rec.entity) {
            case Merge.BOOK: return applyBook(db, rec, fx, libraryDir);
            case Merge.PROGRESS: return applyProgress(db, rec, fx);
            case Merge.ANNOTATION: return applyAnnotation(db, rec, fx);
            case Merge.COLLECTION: return applyCollection(db, rec, fx);
            case Merge.COLLECTION_BOOK: return applyMembership(db, rec, fx);
            default: winners(db, rec); return true;   // reading sessions: this app keeps no session log
        }
    }

    /** Retry deferred records after a page. Returns how many still wait. */
    public static int retryPending(SQLiteDatabase db, Effects fx, File libraryDir) {
        List<String> rows = new ArrayList<>();
        Cursor c = db.rawQuery("SELECT record FROM sync_pending", null);
        try { while (c.moveToNext()) rows.add(c.getString(0)); } finally { c.close(); }
        int left = 0;
        for (String raw : rows) {
            Merge.Record rec;
            try { rec = Merge.Record.fromJson(Json.parse(raw)); } catch (RuntimeException e) { continue; }
            db.execSQL("DELETE FROM sync_pending WHERE entity=? AND entity_id=?", new Object[]{rec.entity, rec.id});
            if (!apply(db, rec, fx, libraryDir)) left++;   // deferred before its winners were stored, so it still wins
        }
        return left;
    }

    static boolean applyBook(SQLiteDatabase db, Merge.Record rec, Effects fx, File libraryDir) {
        long local = localBook(db, rec.id);
        if (local < 0) {
            if (Boolean.TRUE.equals(val(rec, "purged"))) return true;
            // A Local Book with the same content (its SHA-256 computed just before, see SyncEngine.prepareMatches)
            // becomes this Synced Book; its annotations and collections join it (PRD user story 5).
            Object sha = val(rec, "sha256");
            long matched = sha instanceof String ? num(db, "SELECT id FROM books WHERE sync_id IS NULL AND sha256=? AND hidden=0 LIMIT 1", sha) : -1;
            if (matched >= 0) {
                db.execSQL("UPDATE books SET sync_id=? WHERE id=?", new Object[]{rec.id, matched});
                Merge.Fields w = winners(db, rec);
                applyBookFields(db, matched, w, fx, libraryDir);
                recordBookSnapshot(db, matched);
                fx.library = true;
                return true;
            }
            String format = val(rec, "format") instanceof String ? (String) val(rec, "format") : "pdf";
            Object title = val(rec, "title");
            ContentValues v = new ContentValues();
            v.put("path", "sync:" + rec.id);
            v.put("fingerprint", "");
            v.put("format", format);
            v.put("title", title instanceof String && !((String) title).trim().isEmpty() ? (String) title : "Untitled");
            v.put("author", val(rec, "author") instanceof String ? (String) val(rec, "author") : "");
            v.put("size", val(rec, "size") instanceof Long ? (Long) val(rec, "size") : 0L);
            v.put("added_at", val(rec, "added_at") instanceof Long ? (Long) val(rec, "added_at") : System.currentTimeMillis());
            v.put("cover_state", 3);   // no file to take a cover from; the server's cover arrives later
            v.put("sync_id", rec.id);
            v.put("sha256", sha instanceof String ? (String) sha : null);
            v.put("download_state", "cloud");
            v.put("owned_file", 0);
            local = db.insert("books", null, v);
            fx.library = true;
        }
        Merge.Fields w = winners(db, rec);
        applyBookFields(db, local, w, fx, libraryDir);
        return true;
    }

    static void applyBookFields(SQLiteDatabase db, long id, Merge.Fields w, Effects fx, File libraryDir) {
        Object[] idArg = {id};
        for (Map.Entry<String, Merge.Register> e : w.entrySet()) {
            Object v = e.getValue().value;
            switch (e.getKey()) {
                case "title":
                    if (v instanceof String && !((String) v).trim().isEmpty()) db.execSQL("UPDATE books SET title=?, title_user=1 WHERE id=?", new Object[]{v, id});
                    fx.library = true;
                    break;
                case "author":
                    db.execSQL("UPDATE books SET author=?, title_user=1 WHERE id=?", new Object[]{v instanceof String ? v : "", id});
                    fx.library = true;
                    break;
                case "status":
                    if ("finished".equals(v)) {
                        db.execSQL("INSERT OR IGNORE INTO progress(book_id) VALUES(?)", idArg);
                        db.execSQL("UPDATE progress SET finished=1 WHERE book_id=?", idArg);
                    } else if (v instanceof String) db.execSQL("UPDATE progress SET finished=0 WHERE book_id=?", idArg);
                    fx.library = true;
                    break;
                case "cover_rev":
                    if (v instanceof Long) {
                        db.execSQL("UPDATE books SET cover_rev=? WHERE id=?", new Object[]{v, id});
                        db.execSQL("UPDATE books SET cover_state=3 WHERE id=? AND download_state IN ('cloud','queued','downloading')", idArg);
                        fx.covers = true;
                    }
                    break;
                case "size":
                    if (v instanceof Long) db.execSQL("UPDATE books SET size=? WHERE id=? AND download_state IN ('cloud','queued','downloading')", new Object[]{v, id});
                    break;
                case "deleted":
                    setTrashed(db, id, Boolean.TRUE.equals(v), libraryDir);
                    fx.library = true;
                    break;
                case "purged":
                    if (Boolean.TRUE.equals(v)) { purge(db, id, libraryDir); fx.library = true; }
                    break;
                default:
            }
        }
    }

    /** In or out of the server Trash on this Device. Quire's own download is deleted; a file of mine is never touched. */
    public static void setTrashed(SQLiteDatabase db, long id, boolean trashed, File libraryDir) {
        db.execSQL("UPDATE books SET trashed=? WHERE id=?", new Object[]{trashed ? 1 : 0, id});
        if (trashed) dropDownload(db, id, libraryDir);
    }

    /** Delete Quire's downloaded copy (never a file in my folders). The book stays, in the cloud. */
    public static void dropDownload(SQLiteDatabase db, long id, File libraryDir) {
        Cursor c = db.rawQuery("SELECT path, owned_file, sync_id FROM books WHERE id=?", new String[]{Long.toString(id)});
        String path, sid; boolean owned;
        try {
            if (!c.moveToFirst()) return;
            path = c.getString(0); owned = c.getInt(1) != 0; sid = c.getString(2);
        } finally { c.close(); }
        if (owned || sid == null) return;
        File f = new File(path);
        if (isInside(f, libraryDir)) f.delete();
        db.execSQL("UPDATE books SET path=?, download_state='cloud', missing=0 WHERE id=?", new Object[]{"sync:" + sid, id});
    }

    static boolean isInside(File f, File dir) {
        try { return f.getCanonicalPath().startsWith(dir.getCanonicalPath() + File.separator); } catch (java.io.IOException e) { return false; }
    }

    static void purge(SQLiteDatabase db, long id, File libraryDir) {
        if (num(db, "SELECT owned_file FROM books WHERE id=?", id) == 1) {
            // My own file: it simply stays a Local Book.
            db.execSQL("UPDATE books SET sync_id=NULL, trashed=0, download_state='local', upload_state=NULL WHERE id=?", new Object[]{id});
        } else {
            dropDownload(db, id, libraryDir);
            db.execSQL("DELETE FROM fts_pages WHERE book_id=?", new Object[]{id});
            db.execSQL("DELETE FROM books WHERE id=?", new Object[]{id});
        }
    }

    static boolean applyProgress(SQLiteDatabase db, Merge.Record rec, Effects fx) {
        long book = localBook(db, rec.id);
        if (book < 0) return defer(db, rec);
        Merge.Fields w = winners(db, rec);
        Merge.Register r = w.get("position");
        if (r == null || r.value == null) return true;
        String pos = Convert.fromPortable(formatOf(db, book), r.value);
        double fraction = Convert.fraction(r.value);
        long here = -1;
        Cursor c = db.rawQuery("SELECT fraction FROM progress WHERE book_id=?", new String[]{Long.toString(book)});
        double old = 0;
        try { if (c.moveToFirst()) { here = 1; old = c.getDouble(0); } } finally { c.close(); }
        // Already there (another Device echoing a position it got from here): nothing moved.
        boolean moved = here < 0 || Math.abs(old - fraction) > 0.0005;
        db.execSQL("INSERT OR IGNORE INTO progress(book_id) VALUES(?)", new Object[]{book});
        db.execSQL("UPDATE progress SET position=?, fraction=?, updated_at=? WHERE book_id=?", new Object[]{pos, fraction, System.currentTimeMillis(), book});
        fx.library = true;
        Object dev = Json.get(r.value, "device_id");
        if (moved && dev != null && !dev.equals(device(db))) {
            // Read elsewhere just now: it is the book to continue here too.
            db.execSQL("UPDATE books SET last_opened_at=MAX(last_opened_at, ?) WHERE id=?", new Object[]{r.hlc.wallMs, book});
            Object name = Json.get(r.value, "device_name");
            fx.moved.add(new Object[]{book, name instanceof String ? name : "another Device"});
            fx.readElsewhere.add(book);
        }
        return true;
    }

    static void writeAnchor(ContentValues v, Convert.Placed p) {
        v.put("position", p.position);
        v.put("end_position", p.unit + "\u001f" + p.prefix + "\u001f" + p.suffix);
        v.put("text", p.text);
        v.put("fraction", p.fraction);
    }

    static boolean applyAnnotation(SQLiteDatabase db, Merge.Record rec, Effects fx) {
        long exists = num(db, "SELECT id FROM annotations WHERE uuid=?", rec.id);
        boolean gone = Boolean.TRUE.equals(val(rec, "deleted")) || val(rec, "merged_into") instanceof String;
        long book = exists >= 0 ? num(db, "SELECT book_id FROM annotations WHERE id=?", exists) : localBook(db, Json.str(val(rec, "book_id")));
        if (book < 0) {
            if (gone) { winners(db, rec); return true; }
            return defer(db, rec);
        }
        Merge.Fields w = winners(db, rec);
        if (w.isEmpty()) return true;
        String format = formatOf(db, book);
        long now = System.currentTimeMillis();
        if (exists < 0) {
            if (gone) return true;
            ContentValues v = new ContentValues();
            v.put("uuid", rec.id);
            v.put("book_id", book);
            Object kind = val(rec, "kind");
            v.put("kind", "bookmark".equals(kind) ? "bookmark" : "highlight");
            writeAnchor(v, Convert.anchorFromPortable(format, val(rec, "anchor")));
            v.put("note", Json.str(val(rec, "note")));
            v.put("style", Convert.style(val(rec, "color")));
            v.put("chapter", "");
            v.put("created_at", val(rec, "created_at") instanceof Long ? (Long) val(rec, "created_at") : now);
            v.put("updated_at", now);
            db.insert("annotations", null, v);
            fx.annotated(book);
            return true;
        }
        ContentValues v = new ContentValues();
        for (Map.Entry<String, Merge.Register> e : w.entrySet()) {
            Object x = e.getValue().value;
            switch (e.getKey()) {
                case "kind": v.put("kind", "bookmark".equals(x) ? "bookmark" : "highlight"); break;
                case "color": v.put("style", Convert.style(x)); break;
                case "note": v.put("note", Json.str(x)); break;
                case "anchor": if (x != null) writeAnchor(v, Convert.anchorFromPortable(format, x)); break;
                case "deleted":
                    v.put("deleted", Boolean.TRUE.equals(x) ? 1 : 0);
                    if (Boolean.TRUE.equals(x)) v.put("deleted_at", now); else v.putNull("deleted_at");
                    break;
                case "merged_into": if (x instanceof String) { v.put("deleted", 1); v.put("deleted_at", now); } break;
                default:
            }
        }
        if (v.size() > 0) {
            v.put("updated_at", now);
            db.update("annotations", v, "id=?", new String[]{Long.toString(exists)});
            fx.annotated(book);
        }
        return true;
    }

    static boolean applyCollection(SQLiteDatabase db, Merge.Record rec, Effects fx) {
        long exists = num(db, "SELECT id FROM collections WHERE uuid=?", rec.id);
        boolean gone = Boolean.TRUE.equals(val(rec, "deleted")) || val(rec, "merged_into") instanceof String;
        if (gone) {
            winners(db, rec);
            if (exists >= 0) { db.execSQL("DELETE FROM collections WHERE id=?", new Object[]{exists}); fx.library = true; }
            return true;
        }
        Object n = val(rec, "name");
        String name = n instanceof String ? ((String) n).trim() : "";
        if (name.isEmpty()) return true;
        // Same name as another local collection: the server merges them (D14); wait for its merge record.
        if (num(db, "SELECT 1 FROM collections WHERE name=? AND (uuid IS NULL OR uuid<>?)", name, rec.id) >= 0) return defer(db, rec);
        Merge.Fields w = winners(db, rec);
        if (exists < 0) {
            db.execSQL("INSERT INTO collections(name, created_at, uuid) VALUES(?,?,?)", new Object[]{name, System.currentTimeMillis(), rec.id});
            fx.library = true;
        } else if (w.containsKey("name")) {
            db.execSQL("UPDATE collections SET name=? WHERE id=?", new Object[]{name, exists});
            fx.library = true;
        }
        if (w.containsKey("keep_offline_devices")) {
            Object set = Merge.value(w, "keep_offline_devices");
            setKeepOffline(db, exists >= 0 ? exists : num(db, "SELECT id FROM collections WHERE uuid=?", rec.id), set instanceof List ? (List<?>) set : null);
            fx.library = true;
        }
        return true;
    }

    /** Story 15: store a collection's synced "Keep offline" Device set and whether it holds this Device. */
    public static void setKeepOffline(SQLiteDatabase db, long collection, List<?> set) {
        String dev = device(db);
        db.execSQL("UPDATE collections SET keep_offline=?, offline_here=? WHERE id=?",
                new Object[]{set == null ? null : Json.write(set), dev != null && set != null && set.contains(dev) ? 1 : 0, collection});
    }

    static boolean applyMembership(SQLiteDatabase db, Merge.Record rec, Effects fx) {
        int c = rec.id.indexOf(':');
        if (c < 0) return true;
        String cid = rec.id.substring(0, c);
        long book = localBook(db, rec.id.substring(c + 1));
        if (book < 0) return defer(db, rec);
        long col = num(db, "SELECT id FROM collections WHERE uuid=?", cid);
        if (col < 0) {
            if (meta(db, Merge.COLLECTION, cid, "deleted") != null) { winners(db, rec); return true; }
            return defer(db, rec);
        }
        Merge.Register m = winners(db, rec).get("member");
        if (m != null) {
            if (Boolean.TRUE.equals(m.value)) db.execSQL("INSERT OR IGNORE INTO collection_books(collection_id, book_id) VALUES(?,?)", new Object[]{col, book});
            else db.execSQL("DELETE FROM collection_books WHERE collection_id=? AND book_id=?", new Object[]{col, book});
            fx.library = true;
        }
        return true;
    }
}
