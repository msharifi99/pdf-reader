package app.quire.eink.engine;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;

import app.quire.eink.core.Worker;

import com.artifex.mupdf.fitz.Location;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Reading engine for one open book: owns the Doc, the page cache and the render/prefetch pipeline.
 * Public methods are called from the UI thread and return immediately; MuPDF work runs on the shared worker
 * (current page at RENDER; next, previous and next+1 at PREFETCH; page counting and contents at LAYOUT).
 * Listener callbacks arrive on the UI thread. The 4 bitmaps (3.1 MB each) are allocated once and recycled.
 *
 * Page numbers: a reflowable book is laid out chapter by chapter, so the first page shows immediately and the
 * global page numbers (page(), pageCount(), TocItem.page) fill in during the next seconds; onMeta fires when
 * pagesExact() turns true. Until then page() may be -1 and pageCount() is an estimate.
 */
public final class Reader {
    public static final String TAG = "QuireReader";
    public static final int SLOTS = 4;
    public static boolean DEBUG = false;  // logs every shown position (round-trip checks); E8: off for release
    /** Why a page is delivered: drives the refresh policy. */
    public static final int TURN = 0, JUMP = 1, RESTYLE = 2;

    public interface Listener {
        /** Book is open and laid out; the first onPage follows. */
        void onOpened(Reader r);
        /** A new page bitmap is ready. weight is 1, or 2 for image-heavy pages (comics, scans). */
        void onPage(Reader r, Bitmap bmp, int why, int weight);
        /** Long work (open, layout) started (message) or ended (null). */
        void onBusy(String message);
        /** Background info changed for the current page: contents ready, page counts exact, chapter title. */
        void onMeta(Reader r);
        /** The user tried to turn past the last page. */
        void onEnd(Reader r);
        void onError(DocException e);
    }

    private static final class Cur {
        final Location loc; final int strip;
        Cur(Location loc, int strip) { this.loc = loc; this.strip = strip; }
        long key() { return ((long) loc.chapter << 40) | ((long) loc.page << 12) | strip; }
    }

    private final Worker worker;
    private final Handler ui;
    private final Context app;
    private final int w, h;
    private final Listener listener;

    // worker-thread state
    private Doc doc;
    private final Map<Long, Bitmap> cache = new HashMap<>();
    private final List<Bitmap> free = new ArrayList<>();
    private final Set<Long> window = new HashSet<>();
    private Cur cur;
    private Bitmap handed;                       // last bitmap given to the UI: never recycled under it
    private int gen;                             // bumped by layout/style changes: stale prefetch/count jobs are dropped
    private String fontBase, lastCss;
    private boolean tocReady;
    private ReflowStyle rs = new ReflowStyle();
    private FixedStyle fs = new FixedStyle();

    // snapshots readable from the UI thread
    private volatile boolean open, closed, sReflowable, sExact;
    private volatile int sPage = -1, sStrip, sStrips = 1, sPages, sPagesLeft = -1, sTocIndex = -1;
    private volatile List<Doc.LinkHit> sLinks = Collections.emptyList();
    private volatile String sPosition, sChapter, sTitle, sAuthor;
    private volatile float sFraction;
    private volatile List<TocItem> sToc = Collections.emptyList();

    private final AtomicInteger pendingTurn = new AtomicInteger();
    private volatile ReflowStyle pendingReflow;
    private volatile FixedStyle pendingFixed;

    public Reader(Context app, Worker worker, int w, int h, Listener l) {
        this.app = app.getApplicationContext(); this.worker = worker; this.ui = worker.ui; this.w = w; this.h = h; this.listener = l;
    }

    // ---- UI-thread API ------------------------------------------------------------------------------------------

    public boolean isOpen() { return open; }
    public boolean isReflowable() { return sReflowable; }
    /** 0-based page index in the current layout, or -1 while page counting has not reached this chapter. */
    public int page() { return sPage; }
    /** Total pages: exact when pagesExact(), otherwise an estimate. */
    public int pageCount() { return sPages; }
    public boolean pagesExact() { return sExact; }
    public int strip() { return sStrip; }
    public int strips() { return sStrips; }
    /** Opaque, stable position of the current page ("t:..." text-anchored for reflowable, "p:n" fixed; survives reopening and re-layout) - persist it together with fraction(). */
    public String position() { return sPosition; }
    public float fraction() { return sFraction; }
    /** Contents title for the current page; null until the contents are ready or if the book has none. */
    public String chapterTitle() { return sChapter; }
    /** Pages left before the next contents entry; -1 when unknown. */
    public int pagesLeftInChapter() { return sPagesLeft; }
    /** Index into toc() of the current contents entry; -1 if none or the contents are not ready. */
    public int tocIndex() { return sTocIndex; }
    /** Links on the current page in screen px; filled in the background shortly after the page shows (empty until then, and for comics). */
    public List<Doc.LinkHit> links() { return sLinks; }
    public String title() { return sTitle; }
    public String author() { return sAuthor; }
    /** Flattened contents; empty until onMeta after open. TocItem.page is -1 until pagesExact(). */
    public List<TocItem> toc() { return sToc; }
    public ReflowStyle reflowStyle() { return rs.copy(); }
    public FixedStyle fixedStyle() { return fs.copy(); }

    /**
     * Open a book. position/fraction pick the start page (null/0 = first). Styles are the initial typography.
     * Errors arrive as Listener.onError.
     */
    public void open(final String path, final String password, final String position, final float fraction,
                     final ReflowStyle reflowStyle, final FixedStyle fixedStyle) {
        rs = reflowStyle.copy(); fs = fixedStyle.copy();
        ui.post(new Runnable() { public void run() { listener.onBusy("Opening…"); } });
        worker.post(Worker.RENDER, new Runnable() { public void run() {
            long t0 = SystemClock.elapsedRealtime();
            try {
                fontBase = Fonts.install(app);
                lastCss = rs.css(fontBase);
                if (isReflowableExt(path)) Doc.setUserCss(lastCss);
                doc = new Doc(path, password, w, h);
                doc.heavy = path.toLowerCase().matches(".*\\.(cbz|cbr|png|jpe?g|tiff?|gif|bmp)$");
                if (doc.reflowable) doc.layout(rs.layoutEmPt());
                sReflowable = doc.reflowable;
                sTitle = doc.title(); sAuthor = doc.author();
                cur = new Cur(doc.locOf(position, fraction), 0);
                prepare(200);
                if (doc.countingDone() && doc.pageCount() == 0) throw new DocException(DocException.CORRUPT, "no pages", null);
                Log.i(TAG, "open+locate " + (SystemClock.elapsedRealtime() - t0) + " ms, counted=" + doc.countingDone() + " pages~" + doc.pageCount());
                open = true;
                ui.post(new Runnable() { public void run() { if (!closed) listener.onOpened(Reader.this); } });
                if (!show(JUMP, t0)) throw new DocException(DocException.CORRUPT, "first page failed", null);
                scheduleBackground();
            } catch (final DocException e) {
                Log.w(TAG, "open failed: " + e.kind + " " + e.getMessage());
                ui.post(new Runnable() { public void run() { listener.onBusy(null); listener.onError(e); } });
            } catch (final Throwable t) {
                Log.e(TAG, "open crashed", t);
                final DocException e = new DocException(DocException.CORRUPT, String.valueOf(t), t);
                ui.post(new Runnable() { public void run() { listener.onBusy(null); listener.onError(e); } });
            }
        }});
    }

    private static boolean isReflowableExt(String path) {
        String p = path.toLowerCase();
        return !(p.endsWith(".pdf") || p.endsWith(".cbz") || p.endsWith(".cbr") || p.endsWith(".xps") || p.endsWith(".png")
                || p.endsWith(".jpg") || p.endsWith(".jpeg") || p.endsWith(".tif") || p.endsWith(".tiff") || p.endsWith(".gif"));
    }

    /** +1 / -1 page (or screenful in fit-width). Rapid calls coalesce into one render of the final target. */
    public void turn(int delta) {
        if (!open) return;
        pendingTurn.addAndGet(delta);
        worker.post(Worker.RENDER, new Runnable() { public void run() {
            int d = pendingTurn.getAndSet(0);
            if (d == 0 || doc == null) return;
            Cur c = cur;
            for (; d > 0; d--) {
                Cur n = nextOf(c);
                if (n == null) { ui.post(new Runnable() { public void run() { if (!closed) listener.onEnd(Reader.this); } }); break; }
                c = n;
            }
            for (; d < 0; d++) {
                Cur p = prevOf(c);
                if (p == null) break;
                c = p;
            }
            if (c.key() == cur.key()) return;
            cur = c;
            show(TURN, 0);
        }});
    }

    /** Jump to a page index (0-based). Stale prefetches are cancelled. */
    public void goToPage(final int p) {
        if (!open) return;
        worker.cancel(Worker.PREFETCH);
        worker.post(Worker.RENDER, new Runnable() { public void run() {
            if (doc == null) return;
            if (!doc.countingDone() && p >= doc.pageCount() - 1) ui.post(new Runnable() { public void run() { if (!closed) listener.onBusy("Laying out…"); } });
            cur = new Cur(doc.locOf(p), 0);
            show(JUMP, 0);
        }});
    }

    /** Jump to a contents entry. */
    public void goToToc(final TocItem item) {
        if (!open) return;
        worker.cancel(Worker.PREFETCH);
        worker.post(Worker.RENDER, new Runnable() { public void run() {
            if (doc == null) return;
            cur = new Cur(new Location(item.chapter, item.chapterPage), 0);
            show(JUMP, 0);
        }});
    }

    /** Follow an internal link from links(). */
    public void goToLink(final Doc.LinkHit h) {
        if (!open || h.target == null) return;
        worker.cancel(Worker.PREFETCH);
        worker.post(Worker.RENDER, new Runnable() { public void run() {
            if (doc == null) return;
            cur = new Cur(h.target, 0);
            show(JUMP, 0);
        }});
    }

    /** Jump to a stored position (see position()). Falls back to fraction. */
    public void goToPosition(final String position, final float fraction) {
        if (!open) return;
        worker.cancel(Worker.PREFETCH);
        worker.post(Worker.RENDER, new Runnable() { public void run() {
            if (doc == null) return;
            cur = new Cur(doc.locOf(position, fraction), 0);
            show(JUMP, 0);
        }});
    }

    /**
     * Change typography (reflowable). Re-lays out on the worker keeping the same text on screen. Size-only changes
     * are a cheap re-layout; any other change reopens the file (MuPDF binds CSS at parse time). Coalesces.
     */
    public void setReflowStyle(ReflowStyle style) {
        rs = style.copy();
        pendingReflow = rs;
        if (!open) return;
        ui.post(new Runnable() { public void run() { if (!closed) listener.onBusy("Laying out…"); } });
        worker.post(Worker.RENDER, new Runnable() { public void run() {
            ReflowStyle s = pendingReflow; pendingReflow = null;
            if (s == null || doc == null || !doc.reflowable) { ui.post(busyOff); return; }
            long t0 = SystemClock.elapsedRealtime();
            String pos = doc.positionOf(cur.loc);
            float fr = doc.fractionOf(cur.loc);
            String css = s.css(fontBase);
            invalidateCache();
            try {
                if (css.equals(lastCss)) doc.layout(s.layoutEmPt());   // size only: cheap re-layout
                else doc.restyle(css, s.layoutEmPt());                  // CSS is bound at parse time: reopen
            } catch (DocException e) { Log.e(TAG, "restyle failed", e); ui.post(busyOff); return; }
            lastCss = css;
            cur = new Cur(doc.locOf(pos, fr), 0);
            prepare(0);   // a restyle only needs the current chapter (locOf lays it out); the rest is counted in the background
            Log.i(TAG, "relayout+locate " + (SystemClock.elapsedRealtime() - t0) + " ms, counted=" + doc.countingDone());
            show(RESTYLE, 0);
            scheduleBackground();
        }});
    }

    /** Change fixed-layout view options (fit, crop, contrast, rotate). */
    public void setFixedStyle(FixedStyle style) {
        fs = style.copy();
        pendingFixed = fs;
        if (!open) return;
        worker.post(Worker.RENDER, new Runnable() { public void run() {
            FixedStyle s = pendingFixed; pendingFixed = null;
            if (s == null || doc == null || doc.reflowable) return;
            invalidateCache();
            int st = Math.min(cur.strip, doc.strips(cur.loc, fs) - 1);
            cur = new Cur(cur.loc, st);
            show(RESTYLE, 0);
        }});
    }

    /** Run something that needs the MuPDF document (worker thread, RENDER priority). Pages are Locations; see Doc. */
    public void onWorker(final Task t) {
        worker.post(Worker.RENDER, new Runnable() { public void run() { t.run(doc); } });
    }

    public interface Task { void run(Doc doc); }

    public void close() {
        closed = true; open = false;
        worker.cancel(Worker.PREFETCH);
        worker.cancel(Worker.LAYOUT);
        worker.post(Worker.RENDER, new Runnable() { public void run() {
            if (doc != null) { doc.close(); doc = null; }
            cache.clear(); free.clear(); window.clear(); handed = null; ovs.clear();   // E6: ovs
        }});
    }

    // ---- worker side --------------------------------------------------------------------------------------------

    private final Runnable busyOff = new Runnable() { public void run() { if (!closed) listener.onBusy(null); } };

    /** Small books are exact (page counts, contents) before the first page shows; big ones fill in afterwards. */
    private void prepare(long budgetMs) {
        doc.countSome(budgetMs);
        if (doc.countingDone()) { sToc = Collections.unmodifiableList(doc.toc()); tocReady = true; }
    }

    private void invalidateCache() {
        gen++;
        tocReady = false;
        for (Bitmap b : cache.values()) if (b != handed) free.add(b);
        cache.clear();
        ovs.clear();   // E6
        worker.cancel(Worker.PREFETCH);
        worker.cancel(Worker.LAYOUT);
    }

    /** A bitmap for c: cached, or a free/evicted slot rendered now. */
    private Bitmap obtain(Cur c) {
        long k = c.key();
        Bitmap b = cache.get(k);
        if (b != null) return b;
        if (!free.isEmpty()) b = free.remove(free.size() - 1);
        else if (cache.size() + free.size() < SLOTS) b = newBitmap();
        else {
            Long victim = null;
            for (Long e : cache.keySet()) {
                if (cache.get(e) == handed) continue;
                if (!window.contains(e)) { victim = e; break; }
                if (victim == null) victim = e;
            }
            b = cache.remove(victim);
            ovs.remove(victim);   // E6
        }
        long t = SystemClock.elapsedRealtime();
        doc.render(c.loc, c.strip, b, fs);
        overlayOf(c, k, true);   // E6: highlight quads of this page, computed with the render so a prefetched turn stays instant
        Log.i(TAG, "render " + c.loc.chapter + ":" + c.loc.page + "." + c.strip + " " + (SystemClock.elapsedRealtime() - t) + " ms");
        cache.put(k, b);
        return b;
    }

    private Bitmap newBitmap() {
        try { return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); }
        catch (OutOfMemoryError e) {           // low memory: drop everything not on screen and retry once
            for (Bitmap b : cache.values()) if (b != handed) b.recycle();
            cache.clear(); free.clear(); System.gc();
            return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        }
    }

    private Cur nextOf(Cur c) {
        if (c.strip + 1 < doc.strips(c.loc, fs)) return new Cur(c.loc, c.strip + 1);
        Location n = doc.next(c.loc);
        return n == null ? null : new Cur(n, 0);
    }

    private Cur prevOf(Cur c) {
        if (c.strip > 0) return new Cur(c.loc, c.strip - 1);
        Location p = doc.prev(c.loc);
        return p == null ? null : new Cur(p, doc.strips(p, fs) - 1);
    }

    /** Render the cursor page, hand it to the UI, update snapshots, queue prefetches. */
    private boolean show(final int why, long openStart) {
        long t = SystemClock.elapsedRealtime();
        final boolean hit = cache.containsKey(cur.key());
        Cur nx = nextOf(cur), pv = prevOf(cur), nx2 = nx == null ? null : nextOf(nx);
        window.clear(); window.add(cur.key());
        if (nx != null) window.add(nx.key());
        if (pv != null) window.add(pv.key());
        if (nx2 != null) window.add(nx2.key());
        final Bitmap b;
        try { b = obtain(cur); }
        catch (Throwable e) {
            Log.e(TAG, "render failed", e);
            ui.post(busyOff);
            return false;
        }
        handed = b;
        sOverlay = overlayOf(cur, cur.key(), false); sOverlayBmp = b;   // E6
        sLinks = Collections.emptyList();
        sPage = doc.indexOf(cur.loc); sPages = doc.pageCount(); sExact = doc.countingDone();
        sStrip = cur.strip; sStrips = doc.strips(cur.loc, fs);
        sFraction = doc.fractionOf(cur.loc);
        updateChapter();
        final int weight = doc.heavy ? 2 : 1;
        if (openStart != 0) Log.i(TAG, "first page after " + (SystemClock.elapsedRealtime() - openStart) + " ms (render " + (SystemClock.elapsedRealtime() - t) + ")");
        else Log.i(TAG, "show " + cur.loc.chapter + ":" + cur.loc.page + " prefetched=" + hit + " " + (SystemClock.elapsedRealtime() - t) + " ms");
        ui.post(new Runnable() { public void run() {
            if (closed) return;
            listener.onBusy(null);
            listener.onPage(Reader.this, b, why, weight);
        }});
        sPosition = doc.positionOf(cur.loc);   // after the hand-off: it costs one text extraction (~10 ms)
        if (DEBUG) Log.i(TAG, "at " + sPosition);
        final int g = gen;
        prefetch(g, nx); prefetch(g, pv); prefetch(g, nx2);
        if (!doc.heavy) loadLinks(g, cur);
        return true;
    }

    private void prefetch(final int g, final Cur t) {
        if (t == null) return;
        worker.post(Worker.PREFETCH, new Runnable() { public void run() {
            if (g != gen || doc == null || closed || !window.contains(t.key())) return;   // stale: cursor moved away
            try { obtain(t); } catch (Throwable e) { Log.w(TAG, "prefetch failed: " + e); }
        }});
    }

    /** Links of the shown page, at LAYOUT priority: idle time only, so turns never wait for them. */
    private void loadLinks(final int g, final Cur c) {
        worker.post(Worker.LAYOUT, new Runnable() { public void run() {
            if (g != gen || doc == null || closed || cur == null || cur.key() != c.key()) return;
            try { sLinks = doc.links(c.loc, c.strip, fs); } catch (Throwable e) { sLinks = Collections.emptyList(); }
        }});
    }

    private void updateChapter() {
        if (!tocReady) { sChapter = null; sPagesLeft = -1; sTocIndex = -1; return; }
        sTocIndex = doc.tocIndex(cur.loc);
        sChapter = doc.chapterTitle(cur.loc);
        sPagesLeft = doc.pagesLeftInChapter(cur.loc);
    }

    /** Page counting one slice at a time at LAYOUT priority (turns always preempt), then the contents (cheap once laid out). */
    private void scheduleBackground() { countSlice(gen); }

    private void countSlice(final int g) {
        if (doc.countingDone() && tocReady) return;
        worker.post(Worker.LAYOUT, new Runnable() { public void run() {
            if (doc == null || g != gen || closed) return;
            if (!doc.countSome(20)) { countSlice(g); return; }
            long t = SystemClock.elapsedRealtime();
            sToc = Collections.unmodifiableList(tocReady ? doc.refreshTocPages() : doc.toc());
            tocReady = true;
            sPage = doc.indexOf(cur.loc); sPages = doc.pageCount(); sExact = true;
            sFraction = doc.fractionOf(cur.loc);
            Log.i(TAG, "page counts exact: " + doc.pageCount() + " pages, toc " + sToc.size() + " entries " + (SystemClock.elapsedRealtime() - t) + " ms");
            publishMeta();
        }});
    }

    private void publishMeta() {
        updateChapter();
        ui.post(new Runnable() { public void run() { if (!closed) listener.onMeta(Reader.this); } });
    }

    // ---- E6 (highlights): per-page overlay hook ------------------------------------------------------------------

    /** Computes what the UI draws over a page (highlight quads). Runs on the worker with the page's geometry; return null for none. */
    public interface OverlayProvider { Object compute(Doc doc, Location loc, int strip, FixedStyle fs); }

    /** A job on the worker for the page being shown (location, strip and style as rendered). */
    public interface PageTask { void run(Doc doc, Location loc, int strip, FixedStyle fs); }

    private static final Object NO_OVERLAY = new Object();
    private volatile OverlayProvider ovp;
    private final Map<Long, Object> ovs = new HashMap<>();   // worker only, by page key; NO_OVERLAY = computed, nothing to draw
    private volatile Object sOverlay;
    private volatile Bitmap sOverlayBmp;

    public void setOverlayProvider(OverlayProvider p) { ovp = p; }

    /** The overlay delivered with bitmap b (call from onPage); null if b is no longer the newest page or it has none. */
    public Object overlayFor(Bitmap b) { return sOverlayBmp == b ? sOverlay : null; }

    private Object overlayOf(Cur c, long key, boolean fresh) {
        OverlayProvider p = ovp;
        if (p == null) return null;
        Object o = ovs.get(key);
        if (o == null) {
            long t = SystemClock.elapsedRealtime();
            try { o = p.compute(doc, c.loc, c.strip, fs); } catch (Throwable e) { Log.w(TAG, "overlay failed: " + e); }
            if (o == null) o = NO_OVERLAY;
            else Log.i(TAG, "overlay " + c.loc.chapter + ":" + c.loc.page + " " + (SystemClock.elapsedRealtime() - t) + " ms");
            ovs.put(key, o);
        }
        return o == NO_OVERLAY ? null : o;
    }

    /** Annotations changed: drop every cached overlay, recompute the current page's, then run done on the UI thread. */
    public void refreshOverlays(final Runnable done) {
        worker.post(Worker.RENDER, new Runnable() { public void run() {
            ovs.clear();
            if (doc != null && cur != null && !closed) { sOverlay = overlayOf(cur, cur.key(), false); sOverlayBmp = handed; }
            if (done != null) ui.post(done);
            final int g = gen;
            worker.post(Worker.PREFETCH, new Runnable() { public void run() {   // the neighbours' overlays, so the next turn stays instant
                if (g != gen || doc == null || closed) return;
                for (Long k : new ArrayList<>(window)) {
                    if (k == cur.key() || !cache.containsKey(k)) continue;
                    try { overlayOf(new Cur(new Location((int) (k >> 40), (int) ((k >> 12) & 0xfffffff)), (int) (k & 0xfff)), k, false); } catch (Throwable ignored) {}
                }
            }});
        }});
    }

    /** Run something on the worker for the page now shown. */
    public void onWorkerPage(final PageTask t) {
        worker.post(Worker.RENDER, new Runnable() { public void run() { if (doc != null && cur != null) t.run(doc, cur.loc, cur.strip, fs); } });
    }

    // ---- search (E7) --------------------------------------------------------------------------------------------

    /** Run a short job with the document at LAYOUT priority (idle time: page turns preempt it). t.run is skipped once closed. */
    public void onIdle(final Task t) {
        worker.post(Worker.LAYOUT, new Runnable() { public void run() { if (doc != null && !closed) t.run(doc); } });
    }

    /** Show another screenful (fit-width strip) of the current page. */
    public void goToStrip(final int strip) {
        worker.post(Worker.RENDER, new Runnable() { public void run() {
            if (doc == null || cur == null || strip == cur.strip) return;
            cur = new Cur(cur.loc, Math.max(0, Math.min(strip, doc.strips(cur.loc, fs) - 1)));
            show(JUMP, 0);
        }});
    }
}
