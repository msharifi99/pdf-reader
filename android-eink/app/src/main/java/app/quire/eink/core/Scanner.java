package app.quire.eink.core;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Handler;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Incremental library scanner. The file walk runs on its own short-lived low-priority thread (no MuPDF, so it
 * must not block the render worker); titles, authors and covers come later from per-book COVER-priority jobs
 * ({@link Covers}). Rows are never deleted for vanished files: they are flagged missing so progress and highlights
 * survive, and a file that reappears elsewhere with the same fingerprint is re-linked to its old row.
 */
public final class Scanner {
    /** Formats MuPDF can open here. CBR (RAR) and FBZ (zipped FB2) are not supported. */
    public static final Set<String> FORMATS = new HashSet<String>() {{
        add("pdf"); add("epub"); add("fb2"); add("mobi"); add("azw3"); add("azw"); add("cbz"); add("xps");
    }};
    private static final int MAX_DEPTH = 12;

    public static final class Result {
        public int found, added, moved, changed, missing;
        public long ms;
        @Override public String toString() {
            return "found=" + found + " added=" + added + " moved=" + moved + " changed=" + changed + " missing=" + missing + " ms=" + ms;
        }
    }

    public interface Callback { void onScanDone(Result r); }   // UI thread

    private final Db helper;
    private final BookStore books;
    private final Settings settings;
    private final Covers covers;
    private final Handler ui;
    private final List<Callback> waiting = new ArrayList<>();
    private volatile boolean scanning;
    private volatile int foundSoFar;

    public Scanner(Db helper, BookStore books, Settings settings, Covers covers, Handler ui) {
        this.helper = helper; this.books = books; this.settings = settings; this.covers = covers; this.ui = ui;
    }

    public boolean isScanning() { return scanning; }
    /** Files matched so far in the running scan (for the "37 books found" status line; poll every 2 s). */
    public int foundSoFar() { return foundSoFar; }
    /** Epoch ms of the last finished scan, 0 = never. */
    public long scannedAt() { return settings.lastScanAt(); }

    /** Scan only if the last one is older than maxAgeMs (e.g. 10 min on launch). Returns false if skipped. */
    public boolean scanIfStale(long maxAgeMs, Callback cb) {
        if (scanning || System.currentTimeMillis() - settings.lastScanAt() < maxAgeMs) return false;
        scan(cb);
        return true;
    }

    /** Starts a scan (manual "Rescan"). If one is running, cb joins it. cb runs on the UI thread; may be null. */
    public void scan(Callback cb) {
        synchronized (waiting) {
            if (cb != null) waiting.add(cb);
            if (scanning) return;
            scanning = true;
        }
        foundSoFar = 0;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                Result r = new Result();
                try { doScan(r); } catch (Throwable e) { Log.e("QuireCore", "scan failed", e); }
                final Result res = r;
                final List<Callback> cbs;
                synchronized (waiting) { cbs = new ArrayList<>(waiting); waiting.clear(); scanning = false; }
                ui.post(new Runnable() { @Override public void run() { for (Callback c : cbs) c.onScanDone(res); } });
            }
        }, "quire-scan");
        t.start();
    }

    private static final class Known {
        long id, size, mtime; boolean missing; String fingerprint;
    }
    private static final class Found {
        final File f; final long size, mtime;
        Found(File f) { this.f = f; this.size = f.length(); this.mtime = f.lastModified(); }
    }

    private void doScan(Result r) {
        long t0 = SystemClock.elapsedRealtime();
        // 1. walk
        Map<String, Found> found = new HashMap<>();
        Set<String> seenDirs = new HashSet<>();
        for (String spec : settings.scanFolders()) {
            boolean recursive = !spec.endsWith(":flat");
            String root = recursive ? spec : spec.substring(0, spec.length() - 5);
            walk(new File(root), recursive, 0, found, seenDirs);
        }
        r.found = found.size();

        // 2. compare with the DB
        SQLiteDatabase d = helper.getWritableDatabase();
        Map<String, Known> known = new HashMap<>();
        // Only books whose file is mine: cloud-only Synced Books and Quire's Downloads (/sdcard/Quire/Library) aren't scanned.
        Cursor c = d.rawQuery("SELECT id,path,size,mtime,missing,fingerprint FROM books WHERE download_state='local'", null);
        try {
            while (c.moveToNext()) {
                Known k = new Known();
                k.id = c.getLong(0); k.size = c.getLong(2); k.mtime = c.getLong(3); k.missing = c.getInt(4) != 0; k.fingerprint = c.getString(5);
                known.put(c.getString(1), k);
            }
        } finally { c.close(); }

        // rows whose path was not walked: candidates for "missing" or "moved" (fingerprint -> row)
        Map<String, List<Known>> unseenByFp = new HashMap<>();
        Map<Known, String> unseenPath = new HashMap<>();
        for (Map.Entry<String, Known> e : known.entrySet()) {
            if (found.containsKey(e.getKey())) continue;
            unseenPath.put(e.getValue(), e.getKey());
            if (e.getValue().fingerprint.length() > 0 && !new File(e.getKey()).exists()) {
                List<Known> l = unseenByFp.get(e.getValue().fingerprint);
                if (l == null) unseenByFp.put(e.getValue().fingerprint, l = new ArrayList<>());
                l.add(e.getValue());
            }
        }

        long now = System.currentTimeMillis();
        d.beginTransaction();
        try {
            for (Map.Entry<String, Found> e : found.entrySet()) {
                String path = e.getKey(); Found f = e.getValue();
                Known k = known.get(path);
                if (k != null) {
                    if (k.size == f.size && k.mtime == f.mtime) {
                        if (k.missing) d.execSQL("UPDATE books SET missing=0 WHERE id=?", new Object[]{k.id});
                    } else {   // changed in place: refresh the fingerprint and rebuild metadata/cover
                        d.execSQL("UPDATE books SET size=?,mtime=?,fingerprint=?,missing=0,cover_state=0 WHERE id=?",
                                new Object[]{f.size, f.mtime, fingerprint(f.f), k.id});
                        Covers.coverFile(covers.dir, k.id).delete();
                        r.changed++;
                    }
                    continue;
                }
                String fp = fingerprint(f.f);
                List<Known> moved = unseenByFp.get(fp);
                if (moved != null && !moved.isEmpty()) {   // same file under a new path: keep id, progress, highlights
                    Known m = moved.remove(0);
                    d.execSQL("UPDATE books SET path=?,size=?,mtime=?,missing=0 WHERE id=?", new Object[]{path, f.size, f.mtime, m.id});
                    unseenPath.remove(m);
                    r.moved++;
                    continue;
                }
                if (linkSynced(d, path, fp, f)) { r.moved++; continue; }
                String[] ta = Names.parse(f.f.getName());
                ContentValues v = new ContentValues();
                v.put("path", path); v.put("fingerprint", fp); v.put("format", Names.extension(path));
                v.put("title", ta[0]); v.put("author", ta[1]); v.put("size", f.size); v.put("mtime", f.mtime);
                v.put("added_at", now);
                d.insert("books", null, v);
                r.added++;
            }
            for (Known k : unseenPath.keySet()) {
                if (!k.missing && !new File(unseenPath.get(k)).exists()) {
                    d.execSQL("UPDATE books SET missing=1 WHERE id=?", new Object[]{k.id});
                    r.missing++;
                }
            }
            d.setTransactionSuccessful();
        } finally { d.endTransaction(); }

        settings.setLastScanAt(System.currentTimeMillis());
        r.ms = SystemClock.elapsedRealtime() - t0;
        Log.i("QuireCore", "scan " + r);
        books.changed();
        covers.enqueueAll();
    }

    private void walk(File dir, boolean recursive, int depth, Map<String, Found> out, Set<String> seenDirs) {
        if (!seenDirs.add(dir.getPath())) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            String name = f.getName();
            if (name.startsWith(".")) continue;
            if (f.isDirectory()) {
                if (f.getPath().endsWith("/Quire/Library")) continue;   // Quire's own Downloads
                if (recursive && depth < MAX_DEPTH && !name.equals("Android") && !name.equals("LOST.DIR"))
                    walk(f, true, depth + 1, out, seenDirs);
            } else if (FORMATS.contains(Names.extension(name)) && !out.containsKey(f.getPath())) {
                out.put(f.getPath(), new Found(f));
                foundSoFar = out.size();
            }
        }
    }

    /**
     * A new file that is the same as a Synced Book only in the cloud here (same format and size, then SHA-256): it
     * becomes that book's file instead of a duplicate Local Book (PRD "Watched-folder scans must recognize Synced Books").
     */
    private static boolean linkSynced(SQLiteDatabase d, String path, String fp, Found f) {
        Cursor c = d.rawQuery("SELECT id, sha256 FROM books WHERE download_state IN ('cloud','queued') AND sha256 IS NOT NULL AND size=? AND format=?",
                new String[]{Long.toString(f.size), Names.extension(path)});
        List<Object[]> cands = new ArrayList<>();
        try { while (c.moveToNext()) cands.add(new Object[]{c.getLong(0), c.getString(1)}); } finally { c.close(); }
        if (cands.isEmpty()) return false;
        String sha;
        try { sha = app.quire.eink.sync.SyncEngine.sha256(f.f); } catch (java.io.IOException e) { return false; }
        for (Object[] k : cands) {
            if (!sha.equals(k[1])) continue;
            d.execSQL("UPDATE books SET path=?, fingerprint=?, size=?, mtime=?, download_state='local', owned_file=1, missing=0, cover_state=0 WHERE id=?",
                    new Object[]{path, fp, f.size, f.mtime, k[0]});
            return true;
        }
        return false;
    }

    /** Cheap identity: MD5 of size + first 64 KB + last 64 KB (not the whole file). "" if unreadable. */
    public static String fingerprint(File f) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(f, "r");
            long len = raf.length();
            MessageDigest md = MessageDigest.getInstance("MD5");
            md.update(Long.toString(len).getBytes("UTF-8"));
            byte[] buf = new byte[65536];
            int n = raf.read(buf);
            if (n > 0) md.update(buf, 0, n);
            if (len > 2 * 65536) {
                raf.seek(len - 65536);
                n = raf.read(buf);
                if (n > 0) md.update(buf, 0, n);
            } else if (len > 65536) {   // small file: the rest, so the tail is covered too
                n = raf.read(buf);
                if (n > 0) md.update(buf, 0, n);
            }
            byte[] h = md.digest();
            StringBuilder sb = new StringBuilder(32);
            for (byte b : h) { sb.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16)); }
            return sb.toString();
        } catch (Exception e) {
            return "";
        } finally {
            if (raf != null) try { raf.close(); } catch (Exception ignored) {}
        }
    }
}
