package app.quire.eink.core;

import android.content.ContentValues;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.util.Log;
import android.util.LruCache;

import com.artifex.mupdf.fitz.ColorSpace;
import com.artifex.mupdf.fitz.Context;
import com.artifex.mupdf.fitz.Document;
import com.artifex.mupdf.fitz.Matrix;
import com.artifex.mupdf.fitz.Page;
import com.artifex.mupdf.fitz.Pixmap;
import com.artifex.mupdf.fitz.Rect;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Metadata + cover extraction (one worker job per book, COVER priority) and a small decoded-cover cache.
 *
 * Cover file: cache/covers/&lt;id&gt;.g8 = 4-byte header (w, h as big-endian shorts) + w*h bytes of ALPHA = 255 - gray,
 * with gray quantised to the 16 panel levels (multiples of 17). Raw beats PNG here: no inflate on a 2-core A9, and
 * ALPHA_8 is 1 byte/pixel (a 144x208 cover = 30 KB of heap).
 *
 * DRAWING: decoded covers are ALPHA_8 bitmaps. Draw them with a BLACK paint on a white/paper background:
 * canvas.drawBitmap(bmp, null, dstRect, blackPaint). Alpha 255-gray over paper gives exactly the stored gray.
 */
public final class Covers {
    public static final int W = 144, H = 208;           // grid cover size (DESIGN 4.1); hero (120x180) and list thumbs scale from it
    private static final float ASPECT = W / (float) H;
    private static final int CACHE_BYTES = 2 * 1024 * 1024;
    private static final long HEAVY_BYTES = 40L << 20;

    public interface Callback { void onCover(long bookId, Bitmap bmp); }   // UI thread; bmp null = no cover, draw the generated one

    private static final java.util.concurrent.ExecutorService FAST = java.util.concurrent.Executors.newSingleThreadExecutor();

    final File dir;
    private final Db helper;
    private final BookStore books;
    private final Worker worker;
    private final LruCache<Long, Bitmap> cache = new LruCache<Long, Bitmap>(CACHE_BYTES) {
        @Override protected int sizeOf(Long k, Bitmap b) { return b.getRowBytes() * b.getHeight(); }
    };
    private final Set<Long> inflight = new HashSet<>(), prio = new HashSet<>();
    private final Map<Long, List<Callback>> waiting = new HashMap<>();

    public Covers(android.content.Context app, Db helper, BookStore books, Worker worker) {
        this.dir = new File(app.getCacheDir(), "covers");
        this.helper = helper; this.books = books; this.worker = worker;
    }

    static File coverFile(File dir, long id) { return new File(dir, id + ".g8"); }

    // ---- public API ----

    /** Cached decoded cover or null (UI-thread safe, no I/O). */
    public Bitmap peek(long bookId) { return cache.get(bookId); }

    /**
     * Returns the cover if it is already decoded. Otherwise returns null and calls cb later on the UI thread
     * (decoding it, or extracting it first if the book was never processed). Requests run at PREFETCH priority:
     * what the user is looking at goes ahead of the bulk COVER backlog.
     */
    public Bitmap get(long bookId, Callback cb) {
        Bitmap b = cache.get(bookId);
        if (b != null) return b;
        synchronized (this) {
            if (cb != null) {
                List<Callback> l = waiting.get(bookId);
                if (l == null) waiting.put(bookId, l = new ArrayList<>());
                l.add(cb);
            }
            inflight.add(bookId);
            if (!prio.add(bookId)) return null;   // a PREFETCH job for it is already queued
        }
        // E4: an already-extracted cover only needs a file read, so decode it on a side thread: the MuPDF worker may be
        // busy for 20 s with a big PDF's cover and must not delay the covers on screen.
        if (coverFile(dir, bookId).exists()) {
            FAST.execute(new Runnable() {
                @Override public void run() {
                    Bitmap bmp = null;
                    try { bmp = decode(bookId); if (bmp != null) cache.put(bookId, bmp); } catch (Throwable e) { Log.e("QuireCore", "cover decode " + bookId, e); }
                    deliver(bookId, bmp);
                }
            });
            return null;
        }
        // A bulk COVER job may already be queued for this book: this PREFETCH one runs first, the other then no-ops.
        worker.post(Worker.PREFETCH, job(bookId));
        return null;
    }

    /** Queues extraction for every book that has no cover yet (after a scan, and once at startup). Cheap. */
    public void enqueueAll() {
        worker.post(Worker.COVER, new Runnable() {
            @Override public void run() {
                List<long[]> ids = new ArrayList<>();
                Cursor c = helper.getWritableDatabase().rawQuery(
                        "SELECT id,size FROM books WHERE cover_state=0 AND missing=0 ORDER BY added_at DESC, id DESC", null);
                try { while (c.moveToNext()) ids.add(new long[]{c.getLong(0), c.getLong(1)}); } finally { c.close(); }
                for (long[] r : ids) {
                    long id = r[0];
                    synchronized (Covers.this) { if (!inflight.add(id)) continue; }
                    worker.post(r[1] > HEAVY_BYTES ? Worker.INDEX : Worker.COVER, job(id));   // a huge PDF can hold the worker for 20 s+
                }
            }
        });
    }

    public long cacheBytes() {
        long n = 0;
        File[] fs = dir.listFiles();
        if (fs != null) for (File f : fs) n += f.length();
        return n;
    }

    /** Settings "Clear cover cache": deletes the files and queues re-extraction. */
    public void clearCache() {
        worker.post(Worker.COVER, new Runnable() {
            @Override public void run() {
                File[] fs = dir.listFiles();
                if (fs != null) for (File f : fs) f.delete();
                cache.evictAll();
                helper.getWritableDatabase().execSQL("UPDATE books SET cover_state=0");
                books.changed();
                enqueueAll();
            }
        });
    }

    // ---- jobs (worker thread) ----

    private Runnable job(final long id) {
        return new Runnable() {
            @Override public void run() {
                if (worker.readerOpen) { worker.ui.postDelayed(new Runnable() { @Override public void run() { worker.post(Worker.INDEX, job(id)); } }, 2000); return; }
                Bitmap bmp = null;
                try {
                    if (process(id)) bmp = decode(id);
                    if (bmp != null) cache.put(id, bmp);
                } catch (Throwable e) { Log.e("QuireCore", "cover job " + id, e); }
                deliver(id, bmp);
            }
        };
    }

    private void deliver(final long id, final Bitmap bmp) {
        final List<Callback> cbs;
        synchronized (Covers.this) { inflight.remove(id); prio.remove(id); cbs = waiting.remove(id); }
        if (cbs != null) worker.ui.post(new Runnable() { @Override public void run() { for (Callback c : cbs) c.onCover(id, bmp); } });
    }

    /** Extract metadata + cover if not done yet. Returns true when a cover file exists. */
    private boolean process(long id) {
        Cursor c = helper.getWritableDatabase().rawQuery("SELECT path,cover_state,title_user,missing FROM books WHERE id=?",
                new String[]{Long.toString(id)});
        String path; int state; boolean userTitle, missing;
        try {
            if (!c.moveToFirst()) return false;
            path = c.getString(0); state = c.getInt(1); userTitle = c.getInt(2) != 0; missing = c.getInt(3) != 0;
        } finally { c.close(); }
        if (state == 2) return coverFile(dir, id).exists();
        if (state == 3 || missing) return false;

        long t0 = android.os.SystemClock.elapsedRealtime(), tOpen = 0;
        String title = null, author = null; int pages = 0; byte[] gray = null;
        Document doc = null;
        try {
            Context.init();
            doc = Document.openDocument(path);
            title = clean(doc.getMetaData("info:Title")); author = clean(doc.getMetaData("info:Author"));
            if (doc.isReflowable()) doc.layout(360f, 540f, 12f); else pages = doc.countPages();
            tOpen = android.os.SystemClock.elapsedRealtime() - t0;
            // a locked PDF renders as a blank page: leave it without a cover so it gets the generated one
            gray = doc.needsPassword() ? null : renderCover(doc);
            if (gray != null && isBlank(gray)) gray = null;
        } catch (Throwable e) {
            Log.w("QuireCore", "cover failed " + path + ": " + e);
        } finally {
            if (doc != null) try { doc.destroy(); } catch (Throwable ignored) {}
        }

        boolean ok = false;
        if (gray != null) {
            quantize(gray, W, H);
            ok = save(id, gray);
        }
        ContentValues v = new ContentValues();
        v.put("cover_state", ok ? 2 : 3);
        if (pages > 0) v.put("page_count_hint", pages);
        if (!userTitle) {
            if (title != null) v.put("title", title);
            if (author != null) v.put("author", author);
        }
        helper.getWritableDatabase().update("books", v, "id=?", new String[]{Long.toString(id)});
        Log.d("QuireCore", "cover " + Names.extension(path) + " open=" + tOpen + " total=" + (android.os.SystemClock.elapsedRealtime() - t0) + " ok=" + ok);
        books.changed();
        return ok;
    }

    private static String clean(String s) {
        if (s == null) return null;
        s = s.trim();
        return s.length() == 0 || s.equalsIgnoreCase("untitled") ? null : s;
    }

    /** Page 0 of the document into a W*H gray array (white background). Centre-crops near-cover aspects, else fits. */
    private static byte[] renderCover(Document doc) {
        Page page = doc.loadPage(0);
        try {
            Rect b = page.getBounds();
            float pw = b.x1 - b.x0, ph = b.y1 - b.y0;
            boolean crop = Math.abs((pw / ph) / ASPECT - 1f) <= 0.15f;
            float s = crop ? Math.max(W / pw, H / ph) : Math.min(W / pw, H / ph);
            Pixmap pm = page.toPixmap(new Matrix(s, 0, 0, s, -b.x0 * s, -b.y0 * s), ColorSpace.DeviceGray, false);
            try {
                byte[] out = new byte[W * H];
                java.util.Arrays.fill(out, (byte) 255);
                int sw = pm.getWidth(), sh = pm.getHeight();
                int ox = Math.round((W - pw * s) / 2f) + pm.getX(), oy = Math.round((H - ph * s) / 2f) + pm.getY();
                byte[] src = pm.getSamples();
                for (int y = 0; y < sh; y++) {
                    int dy = y + oy;
                    if (dy < 0 || dy >= H) continue;
                    int x0 = Math.max(0, -ox), x1 = Math.min(sw, W - ox);
                    if (x1 > x0) System.arraycopy(src, y * sw + x0, out, dy * W + ox + x0, x1 - x0);
                }
                return out;
            } finally { pm.destroy(); }
        } finally { page.destroy(); }
    }

    /** True if every pixel is near white (blank first page, failed render): the generated cover looks better. Pure: unit tested. */
    public static boolean isBlank(byte[] g) {
        for (byte b : g) if ((b & 0xff) < 240) return false;
        return true;
    }

    /**
     * In-place levels stretch (black point 4 %, white point 96 %) then Floyd-Steinberg dither to the 16 panel
     * grays (multiples of 17). Input/output: 8-bit gray, row-major. Pure: unit tested.
     */
    public static void quantize(byte[] g, int w, int h) {
        final int lo = 10, hi = 245;   // 4 % / 96 % of 255
        int[] cur = new int[w + 2], nxt = new int[w + 2];   // error rows scaled by 16, with a 1-px guard each side
        for (int y = 0; y < h; y++) {
            java.util.Arrays.fill(nxt, 0);
            for (int x = 0; x < w; x++) {
                int v = ((g[y * w + x] & 0xff) - lo) * 255 / (hi - lo);
                v = v < 0 ? 0 : v > 255 ? 255 : v;
                int want = v * 16 + cur[x + 1];            // v + accumulated error, x16
                int q = (((want + 8) >> 4) + 8) / 17 * 17; // nearest multiple of 17
                q = q < 0 ? 0 : q > 255 ? 255 : q;
                g[y * w + x] = (byte) q;
                int err = want - q * 16;
                cur[x + 2] += err * 7 / 16;
                nxt[x] += err * 3 / 16;
                nxt[x + 1] += err * 5 / 16;
                nxt[x + 2] += err / 16;
            }
            int[] t = cur; cur = nxt; nxt = t;
        }
    }

    /**
     * Quire Sync: a server cover (JPEG/PNG bytes) for a book that is only in the cloud, scaled and dithered like an
     * extracted one. Any thread. Returns false when the image can't be decoded.
     */
    public boolean saveImage(long id, byte[] img) {
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        android.graphics.BitmapFactory.decodeByteArray(img, 0, img.length, o);
        if (o.outWidth <= 0 || o.outHeight <= 0) return false;
        o.inJustDecodeBounds = false;
        o.inSampleSize = 1;
        while (o.outWidth / (o.inSampleSize * 2) >= W && o.outHeight / (o.inSampleSize * 2) >= H) o.inSampleSize *= 2;
        Bitmap src = android.graphics.BitmapFactory.decodeByteArray(img, 0, img.length, o);
        if (src == null) return false;
        Bitmap dst = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        try {
            android.graphics.Canvas cv = new android.graphics.Canvas(dst);
            cv.drawColor(0xffffffff);
            float pw = src.getWidth(), ph = src.getHeight();
            boolean crop = Math.abs((pw / ph) / ASPECT - 1f) <= 0.15f;
            float s = crop ? Math.max(W / pw, H / ph) : Math.min(W / pw, H / ph);
            float dw = pw * s, dh = ph * s;
            cv.drawBitmap(src, null, new android.graphics.RectF((W - dw) / 2f, (H - dh) / 2f, (W + dw) / 2f, (H + dh) / 2f),
                    new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
            int[] px = new int[W * H];
            dst.getPixels(px, 0, W, 0, 0, W, H);
            byte[] gray = new byte[W * H];
            for (int i = 0; i < px.length; i++) {
                int p = px[i];
                gray[i] = (byte) ((((p >> 16) & 255) * 77 + ((p >> 8) & 255) * 150 + (p & 255) * 29) >> 8);
            }
            quantize(gray, W, H);
            if (!save(id, gray)) return false;
        } finally { src.recycle(); dst.recycle(); }
        cache.remove(id);
        return true;
    }

    private boolean save(long id, byte[] gray) {
        FileOutputStream o = null;
        try {
            dir.mkdirs();
            byte[] buf = new byte[4 + gray.length];
            buf[0] = (byte) (W >> 8); buf[1] = (byte) W; buf[2] = (byte) (H >> 8); buf[3] = (byte) H;
            for (int i = 0; i < gray.length; i++) buf[4 + i] = (byte) (255 - (gray[i] & 0xff));
            File tmp = new File(dir, id + ".tmp");
            o = new FileOutputStream(tmp);
            o.write(buf); o.close(); o = null;
            return tmp.renameTo(coverFile(dir, id));
        } catch (IOException e) {
            return false;
        } finally { if (o != null) try { o.close(); } catch (IOException ignored) {} }
    }

    private Bitmap decode(long id) {
        File f = coverFile(dir, id);
        FileInputStream in = null;
        try {
            byte[] buf = new byte[(int) f.length()];
            in = new FileInputStream(f);
            int n = 0, r;
            while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
            int w = (buf[0] & 0xff) << 8 | (buf[1] & 0xff), h = (buf[2] & 0xff) << 8 | (buf[3] & 0xff);
            if (n < 4 + w * h) return null;
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8);
            b.copyPixelsFromBuffer(ByteBuffer.wrap(buf, 4, w * h).slice());
            return b;
        } catch (Exception e) {
            return null;
        } finally { if (in != null) try { in.close(); } catch (IOException ignored) {} }
    }
}
