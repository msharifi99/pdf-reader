package app.quire.eink.sync;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import app.quire.eink.core.BookStore;
import app.quire.eink.core.Covers;
import app.quire.eink.core.Db;
import app.quire.eink.core.Scanner;
import app.quire.eink.core.Settings;

/**
 * Quire Sync on e-ink (PRD phase 3). One background thread runs sync rounds: exchange ops and changes, upload books
 * added to the Remote Library, exchange again, fetch covers of books that are only in the cloud, download by the
 * rules, evict past the storage limit. D12 triggers: app start, Wi-Fi connects, a book opens or closes, 30 s after
 * an annotation, every 10 min while Wi-Fi is up. No persistent connection (battery).
 */
public final class SyncEngine {
    private static final String TAG = "QuireSync";
    public static final String OFF = "off", IDLE = "idle", SYNCING = "syncing", OFFLINE = "offline", ERROR = "error", REVOKED = "revoked";
    private static final long PERIOD_MS = 10 * 60 * 1000, ANNOTATION_DELAY_MS = 30 * 1000;
    private static final int MAX_OPS = 500;

    /** What Settings › Sync and the library header show. Immutable snapshot. */
    public static final class Status {
        public final String state, message, deviceName, serverUrl, lanUrl, via;
        public final long lastSync;
        public final int pending;

        Status(String state, String message, String deviceName, String serverUrl, String lanUrl, String via, long lastSync, int pending) {
            this.state = state; this.message = message; this.deviceName = deviceName; this.serverUrl = serverUrl; this.lanUrl = lanUrl;
            this.via = via; this.lastSync = lastSync; this.pending = pending;
        }

        public boolean paired() { return !OFF.equals(state); }
    }

    /** UI-thread callbacks. */
    public abstract static class Listener {
        public void onStatus(Status s) {}
        /** Another Device moved the reading position of this book (already saved here). */
        public void onProgressMoved(long bookId, String deviceName) {}
        /** Annotations of this book changed (an open reader reloads them). */
        public void onAnnotations(long bookId) {}
        /** state: downloading | done | failed | cancelled. */
        public void onDownload(long bookId, long done, long total, String state, String message) {}
    }

    private final Context app;
    private final Db helper;
    private final BookStore books;
    private final Covers covers;
    private final Settings settings;
    private final Handler ui;
    private final Handler bg;
    private final SharedPreferences secret;
    public final File libraryDir;
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Set<Long> cancel = new HashSet<>();
    private final AtomicBoolean cancelCurrent = new AtomicBoolean();
    private volatile long downloadingId = -1;
    private volatile Status status;
    private volatile String via;
    private volatile long nextRoundAt = Long.MAX_VALUE;
    private volatile boolean wifi;
    /** The book open in the reader: never evicted. */
    public volatile long openBookId = -1;

    public SyncEngine(Context app, Db helper, BookStore books, Covers covers, Settings settings, Handler ui) {
        this.app = app; this.helper = helper; this.books = books; this.covers = covers; this.settings = settings; this.ui = ui;
        HandlerThread t = new HandlerThread("quire-sync", Process.THREAD_PRIORITY_BACKGROUND);
        t.start();
        bg = new Handler(t.getLooper());
        secret = app.getSharedPreferences("quire-sync", Context.MODE_PRIVATE);
        libraryDir = new File(Environment.getExternalStorageDirectory(), "Quire/Library");
        status = new Status(OFF, null, null, null, null, null, 0, 0);
    }

    private SQLiteDatabase db() { return helper.getWritableDatabase(); }

    public Status status() { return status; }

    public void addListener(Listener l) { if (!listeners.contains(l)) listeners.add(l); }
    public void removeListener(Listener l) { listeners.remove(l); }

    // ---- start and triggers -----------------------------------------------------------------------------------

    /** After the DB is warm (QuireApp). */
    public void start() {
        try {
            InputStream in = app.getAssets().open("sync/roots.pem");
            try { Api.initTls(in); } finally { in.close(); }
        } catch (Exception e) { Log.e(TAG, "TLS roots", e); }
        Local.onRecord = new Local.OnRecord() {
            @Override public void recorded(String entity) { if (Merge.ANNOTATION.equals(entity)) syncIn(ANNOTATION_DELAY_MS); }
        };
        app.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { onNetwork(); }
        }, new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION));
        bg.post(new Runnable() { @Override public void run() { refreshStatus(null, null); } });
        onNetwork();
        syncIn(0);
    }

    private void onNetwork() {
        NetworkInfo n = ((ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE)).getActiveNetworkInfo();
        boolean up = n != null && n.isConnected();
        if (up && !wifi) syncIn(2000);   // Wi-Fi just came up
        wifi = up;
    }

    private final Runnable round = new Runnable() {
        @Override public void run() {
            nextRoundAt = Long.MAX_VALUE;
            try { round(); } catch (Throwable t) { Log.e(TAG, "round failed", t); refreshStatus(ERROR, String.valueOf(t.getMessage())); }
            if (wifi && status.paired()) syncIn(PERIOD_MS);
        }
    };

    /** Run a round in {@code ms} (sooner wins over a later one already scheduled). */
    public void syncIn(long ms) {
        long at = android.os.SystemClock.uptimeMillis() + ms;
        synchronized (this) {
            if (at >= nextRoundAt) return;
            nextRoundAt = at;
        }
        bg.removeCallbacks(round);
        bg.postAtTime(round, at);
    }

    public void syncNow() { syncIn(0); }

    /** A book opened or closed in the reader (D12). */
    public void bookOpened(long id) { openBookId = id; syncNow(); }
    public void bookClosed(long id) { if (openBookId == id) openBookId = -1; syncNow(); }

    // ---- status -----------------------------------------------------------------------------------------------

    private void refreshStatus(String state, String message) {
        SQLiteDatabase d = db();
        String dev = Local.device(d);
        String s = state;
        if (dev == null) s = OFF;
        else if (s == null) s = Local.state(d, "revoked") != null ? REVOKED : status.paired() ? status.state : IDLE;
        String msg = state == null && s.equals(status.state) ? status.message : message;
        long last = 0;
        try { last = Long.parseLong(Local.state(d, "last_sync")); } catch (RuntimeException ignored) {}
        int pending = (int) Math.max(0, Local.num(d, "SELECT COUNT(*) FROM sync_outbox"));
        final Status st = new Status(s, msg, Local.deviceName(d), Local.state(d, "server_url"), Local.state(d, "lan_url"), via, last, pending);
        Status old = status;
        status = st;
        if (old.state.equals(st.state) && eq(old.message, st.message) && old.lastSync == st.lastSync && old.pending == st.pending) return;
        ui.post(new Runnable() { @Override public void run() { for (Listener l : listeners) l.onStatus(st); } });
    }

    private static boolean eq(Object a, Object b) { return a == null ? b == null : a.equals(b); }

    // ---- pairing ----------------------------------------------------------------------------------------------

    public interface Done { void done(String error); }

    static String normalizeUrl(String u) throws IllegalArgumentException {
        String s = u == null ? "" : u.trim().replaceAll("/+$", "");
        if (s.isEmpty()) throw new IllegalArgumentException("Enter the server address.");
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "https://" + s;
        if (s.indexOf('.', s.indexOf("//") + 2) < 0 && !s.contains("localhost")) throw new IllegalArgumentException("That doesn't look like a server address.");
        return s;
    }

    /** Pair with a code from the server's web page. {@code done} runs on the UI thread with null or the error to show. */
    public void pair(final String serverUrl, final String lanUrl, final String code, final String deviceName, final Done done) {
        bg.post(new Runnable() { @Override public void run() {
            String err = null;
            try {
                String server = normalizeUrl(serverUrl);
                String lan = lanUrl == null || lanUrl.trim().isEmpty() ? null : normalizeUrl(lanUrl);
                if (server.equals(lan)) lan = null;
                String name = deviceName == null ? "" : deviceName.trim();
                if (name.isEmpty()) throw new IllegalArgumentException("Give this Device a name.");
                String base = lan != null && Api.reachable(lan) ? lan : server;
                Object res;
                try { res = Api.pair(base, code == null ? "" : code.trim(), name); }
                catch (Api.Failure f) {
                    if (f.kind == Api.Failure.UNAUTHORIZED || f.status == 400 || f.status == 404) throw new IllegalArgumentException("That pairing code isn't valid (they work once, for 10 minutes).");
                    throw new IllegalArgumentException(f.userMessage());
                }
                String dev = Json.str(Json.get(res, "device_id")), token = Json.str(Json.get(res, "token"));
                if (dev == null || token == null) throw new IllegalArgumentException("The server's answer was incomplete.");
                secret.edit().putString("token", token).commit();
                SQLiteDatabase d = db();
                d.beginTransaction();
                try {
                    d.execSQL("DELETE FROM sync_state");
                    d.execSQL("DELETE FROM sync_meta");
                    d.execSQL("DELETE FROM sync_outbox");
                    d.execSQL("DELETE FROM sync_pending");
                    Local.setState(d, "device_id", dev);
                    Local.setState(d, "device_name", name);
                    Local.setState(d, "server_url", server);
                    Local.setState(d, "lan_url", lan);
                    Local.setState(d, "cursor", "0");
                    d.execSQL("UPDATE collections SET keep_offline=NULL, offline_here=0");   // the server sends the sets again
                    Local.recordAllCollections(d);
                    d.setTransactionSuccessful();
                } finally { d.endTransaction(); }
                refreshStatus(IDLE, null);
                syncNow();
            } catch (IllegalArgumentException e) {
                err = e.getMessage();
            } catch (Throwable t) {
                Log.e(TAG, "pair", t);
                err = "Pairing failed: " + t.getMessage();
            }
            final String e = err;
            ui.post(new Runnable() { @Override public void run() { done.done(e); } });
        } });
    }

    /** Stop syncing. Books whose file is here stay as Local Books; books only in the cloud disappear. */
    public void unpair(final Runnable done) {
        bg.post(new Runnable() { @Override public void run() {
            SQLiteDatabase d = db();
            d.beginTransaction();
            try {
                for (long id : Local.ids(d, "SELECT id FROM books WHERE sync_id IS NOT NULL AND download_state IN ('cloud','queued','downloading')")) {
                    d.execSQL("DELETE FROM fts_pages WHERE book_id=?", new Object[]{id});
                    d.execSQL("DELETE FROM books WHERE id=?", new Object[]{id});
                }
                d.execSQL("DELETE FROM books WHERE trashed=1 AND owned_file=0");
                d.execSQL("UPDATE books SET sync_id=NULL, trashed=0, upload_state=NULL, kept=0");
                d.execSQL("UPDATE collections SET keep_offline=NULL, offline_here=0");
                d.execSQL("DELETE FROM sync_state");
                d.execSQL("DELETE FROM sync_meta");
                d.execSQL("DELETE FROM sync_outbox");
                d.execSQL("DELETE FROM sync_pending");
                d.setTransactionSuccessful();
            } finally { d.endTransaction(); }
            secret.edit().remove("token").commit();
            via = null;
            refreshStatus(OFF, null);
            books.changed();
            if (done != null) ui.post(done);
        } });
    }

    // ---- library actions (any thread; work runs on the sync thread) -------------------------------------------

    public void addToLibrary(final long bookId) {
        bg.post(new Runnable() { @Override public void run() {
            db().execSQL("UPDATE books SET upload_state='queued' WHERE id=? AND sync_id IS NULL AND download_state='local'", new Object[]{bookId});
            books.changed();
            syncNow();
        } });
    }

    /** "Remove from Library" (server Trash on every Device), or restore it. */
    public void removeFromLibrary(final long bookId, final boolean restore) {
        bg.post(new Runnable() { @Override public void run() {
            SQLiteDatabase d = db();
            String sid = Local.bookSyncId(d, bookId);
            if (sid == null) return;
            Local.record(d, Merge.BOOK, sid, Json.map("deleted", !restore));
            Local.setTrashed(d, bookId, !restore, libraryDir);
            books.changed();
            syncNow();
        } });
    }

    public void keepOnDevice(final long bookId, final boolean keep) {
        bg.post(new Runnable() { @Override public void run() {
            db().execSQL("UPDATE books SET kept=? WHERE id=?", new Object[]{keep ? 1 : 0, bookId});
            if (keep) db().execSQL("UPDATE books SET download_state='queued' WHERE id=? AND download_state='cloud'", new Object[]{bookId});
            books.changed();
            if (keep) syncNow();
        } });
    }

    /** "Keep offline on this Device" for a collection (story 15): its books download here and are never evicted. */
    public void keepCollectionOffline(final long collectionId, final boolean keep) {
        bg.post(new Runnable() { @Override public void run() {
            SQLiteDatabase d = db();
            String dev = Local.device(d), uuid = null, cur = null;
            if (dev == null) return;
            Cursor c = d.rawQuery("SELECT uuid, keep_offline FROM collections WHERE id=?", new String[]{Long.toString(collectionId)});
            try { if (c.moveToFirst()) { uuid = c.getString(0); cur = c.getString(1); } } finally { c.close(); }
            if (uuid == null) return;
            List<String> set = new ArrayList<>();
            try {
                List<Object> l = cur == null ? null : Json.arr(Json.parse(cur));
                if (l != null) for (Object o : l) if (o instanceof String && !o.equals(dev)) set.add((String) o);
            } catch (RuntimeException ignored) {}
            if (keep) set.add(dev);
            java.util.Collections.sort(set);
            Local.setKeepOffline(d, collectionId, set);
            Local.record(d, Merge.COLLECTION, uuid, Json.map("keep_offline_devices", set));
            books.changed();
            syncNow();
        } });
    }

    public void removeDownload(final long bookId) {
        bg.post(new Runnable() { @Override public void run() {
            db().execSQL("UPDATE books SET kept=0 WHERE id=?", new Object[]{bookId});
            Local.dropDownload(db(), bookId, libraryDir);
            books.changed();
        } });
    }

    /** Download one book now (opening a book that is only in the cloud). Progress arrives through onDownload. */
    public void download(final long bookId) {
        synchronized (cancel) { cancel.remove(bookId); }
        bg.postAtFrontOfQueue(new Runnable() { @Override public void run() {
            Api api = client();
            if (api == null) { downloadEvent(bookId, 0, 0, "failed", "Pair this Device again in Settings › Sync."); return; }
            try { downloadOne(api, bookId); }
            catch (Api.Failure f) {
                db().execSQL("UPDATE books SET download_state='cloud' WHERE id=? AND download_state IN ('queued','downloading')", new Object[]{bookId});
                if (f.kind == Api.Failure.CANCELLED) downloadEvent(bookId, 0, 0, "cancelled", null);
                else downloadEvent(bookId, 0, 0, "failed", f.kind == Api.Failure.OFFLINE ? "You're offline. Connect to Wi-Fi to download this book." : f.userMessage());
            }
        } });
    }

    public void cancelDownload(long bookId) {
        synchronized (cancel) { cancel.add(bookId); }
        if (downloadingId == bookId) cancelCurrent.set(true);
    }

    // ---- a round ----------------------------------------------------------------------------------------------

    Api client() {
        SQLiteDatabase d = db();
        String server = Local.state(d, "server_url"), lan = Local.state(d, "lan_url"), token = secret.getString("token", null);
        if (server == null || token == null) return null;
        String base = lan != null && Api.reachable(lan) ? lan : server;
        return new Api(base, token);
    }

    void round() {
        SQLiteDatabase d = db();
        if (Local.device(d) == null) { refreshStatus(null, null); return; }
        Api api = client();
        if (api == null) { refreshStatus(ERROR, "The Device token is missing. Pair again in Settings › Sync."); return; }
        refreshStatus(SYNCING, null);
        queueSendFolders();
        try {
            exchange(api);
            uploads(api);
            exchange(api);
            covers(api);
            downloads(api);
            Local.setState(d, "last_sync", Long.toString(System.currentTimeMillis()));
            Local.setState(d, "revoked", null);
            via = api.base;
            evict();
            try { reportDownloads(api); }
            catch (Api.Failure f) { if (f.kind != Api.Failure.SERVER) throw f; Log.w(TAG, "downloads report: " + f.userMessage()); }
            refreshStatus(IDLE, null);
        } catch (Api.Failure f) {
            if (f.kind == Api.Failure.UNAUTHORIZED) {
                Local.setState(d, "revoked", "1");
                refreshStatus(REVOKED, "This Device was revoked on the server. Your books and annotations stay here; pair again to resume syncing.");
            } else if (f.kind == Api.Failure.OFFLINE) refreshStatus(OFFLINE, f.getMessage());
            else refreshStatus(ERROR, f.userMessage());
        }
    }

    void exchange(Api api) throws Api.Failure {
        SQLiteDatabase d = db();
        for (int i = 0; i < 1000; i++) {
            List<Object> ops = new ArrayList<>();
            Cursor c = d.rawQuery("SELECT op_id, entity, entity_id, fields FROM sync_outbox ORDER BY seq LIMIT " + MAX_OPS, null);
            try {
                while (c.moveToNext()) {
                    try { ops.add(Json.map("op_id", c.getString(0), "entity", c.getString(1), "id", c.getString(2), "fields", Json.parse(c.getString(3)))); }
                    catch (RuntimeException ignored) {}
                }
            } finally { c.close(); }
            long cursor = 0;
            try { cursor = Long.parseLong(Local.state(d, "cursor")); } catch (RuntimeException ignored) {}
            Hlc.Clock clock0 = Local.loadClock(d);
            Object res = api.sync(cursor, clock0 == null ? null : clock0.last().toString(), ops);
            List<Merge.Record> changes = new ArrayList<>();
            List<Object> raw = Json.arr(Json.get(res, "changes"));
            if (raw != null) for (Object r : raw) {
                try { changes.add(Merge.Record.fromJson(r)); } catch (RuntimeException e) { Log.w(TAG, "bad record " + e); }
            }
            prepareMatches(changes);
            Local.Effects fx = new Local.Effects();
            d.beginTransaction();
            try {
                Hlc.Clock clock = Local.loadClock(d);
                if (clock == null) return;   // unpaired meanwhile
                Hlc sh = Hlc.parse(Json.str(Json.get(res, "server_hlc")));
                if (sh != null) clock.observe(sh);
                Object st = Json.get(res, "server_time");
                if (st instanceof Long) clock.serverTime((Long) st, System.currentTimeMillis());
                Local.saveClock(d, clock);
                List<Object> applied = Json.arr(Json.get(res, "applied"));
                if (applied != null) for (Object a : applied) {
                    String opId = Json.str(Json.get(a, "op_id"));
                    boolean ok = Boolean.TRUE.equals(Json.get(a, "ok"));
                    if (!ok && "clock_ahead".equals(Json.get(a, "error"))) {
                        // Our clock ran ahead of the server's: re-stamp with the corrected clock and resend.
                        Cursor r = d.rawQuery("SELECT entity, entity_id, fields FROM sync_outbox WHERE op_id=?", new String[]{opId});
                        String[] row = null;
                        try { if (r.moveToFirst()) row = new String[]{r.getString(0), r.getString(1), r.getString(2)}; } finally { r.close(); }
                        d.execSQL("DELETE FROM sync_outbox WHERE op_id=?", new Object[]{opId});
                        if (row != null) {
                            Map<String, Object> vals = Json.map();
                            for (Map.Entry<String, Object> e : Json.obj(Json.parse(row[2])).entrySet()) vals.put(e.getKey(), Json.get(e.getValue(), "value"));
                            Local.record(d, row[0], row[1], vals);
                        }
                    } else {
                        if (!ok) Log.w(TAG, "op " + opId + " rejected: " + Json.get(a, "error"));
                        d.execSQL("DELETE FROM sync_outbox WHERE op_id=?", new Object[]{opId});
                    }
                }
                for (Merge.Record rec : changes) Local.apply(d, rec, fx, libraryDir);
                Local.retryPending(d, fx, libraryDir);
                Object next = Json.get(res, "next_cursor");
                if (next instanceof Long) Local.setState(d, "cursor", next.toString());
                if (settings.syncReadElsewhere()) {
                    for (long b : fx.readElsewhere) d.execSQL("UPDATE books SET download_state='queued' WHERE id=? AND download_state='cloud' AND trashed=0", new Object[]{b});
                }
                d.setTransactionSuccessful();
            } finally { d.endTransaction(); }
            notify(fx);
            refreshStatus(null, null);
            long left = Local.num(d, "SELECT COUNT(*) FROM sync_outbox");
            if (!Boolean.TRUE.equals(Json.get(res, "more")) && (left <= 0 || ops.isEmpty())) return;
        }
    }

    private void notify(final Local.Effects fx) {
        if (fx.library) books.changed();
        if (fx.moved.isEmpty() && fx.annotated.isEmpty()) return;
        ui.post(new Runnable() { @Override public void run() {
            for (Long b : fx.annotated) for (Listener l : listeners) l.onAnnotations(b);
            for (Object[] m : fx.moved) for (Listener l : listeners) l.onProgressMoved((Long) m[0], (String) m[1]);
        } });
    }

    /** Hash Local Books that could be an incoming Synced Book (same size and format) so applyBook can match them. */
    void prepareMatches(List<Merge.Record> changes) {
        SQLiteDatabase d = db();
        for (Merge.Record r : changes) {
            if (!Merge.BOOK.equals(r.entity)) continue;
            Object size = Merge.value(r.fields, "size"), format = Merge.value(r.fields, "format");
            if (!(size instanceof Long) || !(format instanceof String) || Local.localBook(d, r.id) >= 0) continue;
            List<Object[]> cands = new ArrayList<>();
            Cursor c = d.rawQuery("SELECT id, path FROM books WHERE sync_id IS NULL AND sha256 IS NULL AND size=? AND format=? AND hidden=0 AND missing=0 AND download_state='local'",
                    new String[]{size.toString(), (String) format});
            try { while (c.moveToNext()) cands.add(new Object[]{c.getLong(0), c.getString(1)}); } finally { c.close(); }
            for (Object[] k : cands) {
                try { d.execSQL("UPDATE books SET sha256=? WHERE id=?", new Object[]{sha256(new File((String) k[1])), k[0]}); }
                catch (IOException e) { Log.w(TAG, "hash " + k[1] + ": " + e); }
            }
        }
    }

    public static String sha256(File f) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            InputStream in = new FileInputStream(f);
            try {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            } finally { in.close(); }
            StringBuilder b = new StringBuilder(64);
            for (byte x : md.digest()) b.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16));
            return b.toString();
        } catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e.toString()); }
    }

    /** Story 7: scan folders marked "Send to Library" add every book in them (a failed or removed one isn't retried). */
    void queueSendFolders() {
        Set<String> send = settings.sendFolders();
        if (send.isEmpty()) return;
        SQLiteDatabase d = db();
        List<Long> ids = new ArrayList<>();
        Cursor c = d.rawQuery("SELECT id, path FROM books WHERE sync_id IS NULL AND upload_state IS NULL AND download_state='local' AND hidden=0 AND missing=0", null);
        try { while (c.moveToNext()) if (inFolders(send, c.getString(1))) ids.add(c.getLong(0)); } finally { c.close(); }
        for (long id : ids) d.execSQL("UPDATE books SET upload_state='queued' WHERE id=?", new Object[]{id});
        if (!ids.isEmpty()) books.changed();
    }

    /** Whether {@code path} is in one of the scan folder entries ("dir" with subfolders, "dir:flat" without). */
    static boolean inFolders(Set<String> folders, String path) {
        String p = path.startsWith("/mnt/sdcard/") ? path.substring(4) : path;
        for (String f : folders) {
            boolean flat = f.endsWith(":flat");
            String dir = (flat ? f.substring(0, f.length() - 5) : f).replaceAll("/+$", "") + "/";
            if (dir.startsWith("/mnt/sdcard/")) dir = dir.substring(4);
            if (p.startsWith(dir) && (!flat || p.indexOf('/', dir.length()) < 0)) return true;
        }
        return false;
    }

    /** Story 3: tell the server which Synced Books are on this Device, when that changed since the last report. */
    void reportDownloads(Api api) throws Api.Failure {
        SQLiteDatabase d = db();
        List<String> ids = new ArrayList<>();
        Cursor c = d.rawQuery("SELECT sync_id FROM books WHERE sync_id IS NOT NULL AND trashed=0 AND download_state IN ('local','downloaded') ORDER BY sync_id", null);
        try { while (c.moveToNext()) ids.add(c.getString(0)); } finally { c.close(); }
        String key = Local.device(d) + "|" + android.text.TextUtils.join(",", ids);
        if (key.equals(Local.state(d, "downloads_reported"))) return;
        api.putDownloads(ids);
        Local.setState(d, "downloads_reported", key);
    }

    /** Books added to the Remote Library here: hash, then a chunked, resumable upload (or a link if the server has the file). */
    void uploads(Api api) throws Api.Failure {
        SQLiteDatabase d = db();
        for (long id : Local.ids(d, "SELECT id FROM books WHERE upload_state='queued' AND sync_id IS NULL")) {
            Cursor c = d.rawQuery("SELECT path, format, title, author, sha256 FROM books WHERE id=?", new String[]{Long.toString(id)});
            String path, format, title, author, sha;
            try {
                if (!c.moveToFirst()) continue;
                path = c.getString(0); format = c.getString(1); title = c.getString(2); author = c.getString(3); sha = c.getString(4);
            } finally { c.close(); }
            File f = new File(path);
            try {
                if (sha == null) {
                    sha = sha256(f);
                    d.execSQL("UPDATE books SET sha256=? WHERE id=?", new Object[]{sha, id});
                }
                Map<String, Object> meta = Json.map();
                // As the desktop does: the uploader names the book, so other Devices' placeholders have a title.
                if (title != null) meta.put("title", title);
                if (author != null) meta.put("author", author);
                Object started = api.uploadStart(sha, f.length(), format, meta);
                String bookId = Json.str(Json.get(started, "book_id"));
                if (bookId == null) {
                    String upload = Json.str(Json.get(started, "upload_id"));
                    long chunk = Json.get(started, "chunk_size") instanceof Long ? (Long) Json.get(started, "chunk_size") : 32L << 20;
                    Set<Long> have = new HashSet<>();
                    List<Object> rec = Json.arr(Json.get(started, "received"));
                    if (rec != null) for (Object n : rec) if (n instanceof Long) have.add((Long) n);
                    long size = f.length(), chunks = Math.max(1, (size + chunk - 1) / chunk);
                    for (long n = 0; n < chunks; n++) {
                        if (have.contains(n)) continue;
                        api.uploadChunk(upload, n, f, n * chunk, Math.min(chunk, size - n * chunk), new AtomicBoolean());
                    }
                    bookId = Json.str(Json.get(api.uploadComplete(upload), "book_id"));
                }
                if (bookId == null) throw new Api.Failure(Api.Failure.SERVER, 0, "no Book ID");
                linkUploaded(d, id, bookId);
            } catch (IOException e) {
                d.execSQL("UPDATE books SET upload_state='failed' WHERE id=?", new Object[]{id});
                Log.w(TAG, "upload " + path + ": " + e);
            } catch (Api.Failure fl) {
                if (fl.kind != Api.Failure.SERVER) throw fl;
                d.execSQL("UPDATE books SET upload_state='failed' WHERE id=?", new Object[]{id});
                Log.w(TAG, "upload " + path + ": " + fl.userMessage());
            }
            books.changed();
        }
    }

    /** The uploaded book is now Synced Book {@code bookId}; a cloud placeholder of the same book (if it arrived first) folds into it. */
    void linkUploaded(SQLiteDatabase d, long id, String bookId) {
        d.beginTransaction();
        try {
            long other = Local.localBook(d, bookId);
            if (other >= 0 && other != id) {
                d.execSQL("UPDATE annotations SET book_id=? WHERE book_id=?", new Object[]{id, other});
                d.execSQL("INSERT OR IGNORE INTO collection_books(collection_id, book_id) SELECT collection_id, ? FROM collection_books WHERE book_id=?", new Object[]{id, other});
                d.execSQL("DELETE FROM books WHERE id=?", new Object[]{other});
            }
            d.execSQL("UPDATE books SET sync_id=?, upload_state=NULL WHERE id=?", new Object[]{bookId, id});
            Local.recordBookSnapshot(d, id);
            d.setTransactionSuccessful();
        } finally { d.endTransaction(); }
    }

    /** Server covers for books that are only in the cloud. */
    void covers(Api api) throws Api.Failure {
        SQLiteDatabase d = db();
        Cursor c = d.rawQuery("SELECT id, sync_id, cover_rev FROM books WHERE sync_id IS NOT NULL AND cover_rev>0 AND cover_state=3 AND trashed=0 " +
                "AND download_state IN ('cloud','queued','downloading') LIMIT 200", null);
        List<Object[]> l = new ArrayList<>();
        try { while (c.moveToNext()) l.add(new Object[]{c.getLong(0), c.getString(1), c.getLong(2)}); } finally { c.close(); }
        for (Object[] r : l) {
            try {
                byte[] img = api.cover((String) r[1], (Long) r[2]);
                if (covers.saveImage((Long) r[0], img)) d.execSQL("UPDATE books SET cover_state=2 WHERE id=?", new Object[]{r[0]});
            } catch (Api.Failure f) {
                if (f.kind != Api.Failure.SERVER) throw f;
            }
        }
        if (!l.isEmpty()) books.changed();
    }

    void downloads(Api api) throws Api.Failure {
        SQLiteDatabase d = db();
        if (settings.syncDownloadEverything()) d.execSQL("UPDATE books SET download_state='queued' WHERE download_state='cloud' AND trashed=0");
        d.execSQL("UPDATE books SET download_state='queued' WHERE download_state='cloud' AND trashed=0 AND id IN (" + KEPT_OFFLINE + ")");
        for (long id : Local.ids(d, "SELECT id FROM books WHERE download_state='queued' AND trashed=0 ORDER BY last_opened_at DESC")) {
            try { downloadOne(api, id); }
            catch (Api.Failure f) {
                if (f.kind == Api.Failure.CANCELLED) {
                    d.execSQL("UPDATE books SET download_state='cloud' WHERE id=?", new Object[]{id});
                    downloadEvent(id, 0, 0, "cancelled", null);
                    continue;
                }
                d.execSQL("UPDATE books SET download_state='queued' WHERE id=? AND download_state='downloading'", new Object[]{id});
                if (f.kind == Api.Failure.SERVER) { Log.w(TAG, "download " + id + ": " + f.userMessage()); continue; }
                throw f;   // offline: the next round resumes from the .part file
            }
        }
    }

    private void downloadEvent(final long id, final long done, final long total, final String state, final String msg) {
        ui.post(new Runnable() { @Override public void run() { for (Listener l : listeners) l.onDownload(id, done, total, state, msg); } });
    }

    static String safeName(String title) {
        String s = title == null ? "" : title.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", " ").replaceAll("\\s+", " ").trim();
        if (s.length() > 80) s = s.substring(0, 80).trim();
        return s.isEmpty() ? "Book" : s;
    }

    void downloadOne(Api api, final long id) throws Api.Failure {
        SQLiteDatabase d = db();
        Cursor c = d.rawQuery("SELECT sync_id, format, title, sha256, download_state, cover_state FROM books WHERE id=?", new String[]{Long.toString(id)});
        String sid, format, title, sha, state; int coverState;
        try {
            if (!c.moveToFirst()) return;
            sid = c.getString(0); format = c.getString(1); title = c.getString(2); sha = c.getString(3); state = c.getString(4); coverState = c.getInt(5);
        } finally { c.close(); }
        if (sid == null || "local".equals(state) || "downloaded".equals(state)) { downloadEvent(id, 0, 0, "done", null); return; }
        synchronized (cancel) { if (cancel.remove(id)) throw new Api.Failure(Api.Failure.CANCELLED, 0, "cancelled"); }
        libraryDir.mkdirs();
        File part = new File(libraryDir, sid + ".part");
        d.execSQL("UPDATE books SET download_state='downloading' WHERE id=?", new Object[]{id});
        books.changed();
        downloadingId = id;
        cancelCurrent.set(false);
        try {
            api.download(sid, part, cancelCurrent, new Api.Progress() {
                @Override public void on(long done, long total) { downloadEvent(id, done, total, "downloading", null); }
            });
        } finally { downloadingId = -1; }
        try {
            if (sha != null && !sha.equals(sha256(part))) {
                part.delete();
                throw new Api.Failure(Api.Failure.SERVER, 0, "the downloaded file was damaged");
            }
        } catch (IOException e) { throw Api.Failure.offline(e); }
        File target = new File(libraryDir, safeName(title) + "." + format);
        for (int i = 2; target.exists(); i++) target = new File(libraryDir, safeName(title) + " (" + i + ")." + format);
        if (!part.renameTo(target)) throw new Api.Failure(Api.Failure.SERVER, 0, "couldn't save the file");
        d.execSQL("UPDATE books SET path=?, fingerprint=?, size=?, mtime=?, download_state='downloaded', owned_file=0, missing=0, cover_state=? WHERE id=?",
                new Object[]{target.getPath(), Scanner.fingerprint(target), target.length(), target.lastModified(), coverState == 2 ? 2 : 0, id});
        books.changed();
        covers.enqueueAll();
        downloadEvent(id, target.length(), target.length(), "done", null);
    }

    /** Books in a collection kept offline on this Device. */
    static final String KEPT_OFFLINE = "SELECT cb.book_id FROM collection_books cb JOIN collections c ON c.id=cb.collection_id WHERE c.offline_here=1";

    /** Past the storage limit: remove the Downloads opened longest ago (never kept ones, never the open book). */
    void evict() {
        long limit = settings.syncStorageLimitMb() * 1024L * 1024L;
        if (limit <= 0) return;
        SQLiteDatabase d = db();
        long used = Math.max(0, Local.num(d, "SELECT SUM(size) FROM books WHERE download_state='downloaded' AND owned_file=0"));
        if (used <= limit) return;
        Cursor c = d.rawQuery("SELECT id, size FROM books WHERE download_state='downloaded' AND owned_file=0 AND kept=0 AND id<>? AND id NOT IN (" + KEPT_OFFLINE + ") ORDER BY last_opened_at ASC, id",
                new String[]{Long.toString(openBookId)});
        List<long[]> l = new ArrayList<>();
        try { while (c.moveToNext()) l.add(new long[]{c.getLong(0), c.getLong(1)}); } finally { c.close(); }
        for (long[] b : l) {
            if (used <= limit) break;
            Local.dropDownload(d, b[0], libraryDir);
            used -= b[1];
        }
        books.changed();
    }
}
