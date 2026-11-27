package app.quire.eink.core;

import android.os.Handler;
import android.os.SystemClock;

import com.artifex.mupdf.fitz.Location;

import java.util.ArrayList;
import java.util.List;

import app.quire.eink.engine.Doc;
import app.quire.eink.engine.Reader;

/**
 * One in-book search. Walks the book page by page in slices of about 25 ms at INDEX priority on the worker (page turns
 * preempt it), starting at startUnit (the chapter, or page for fixed layout) and wrapping round. Results stream to the
 * listener on the UI thread, kept sorted in book order. Cancel by calling cancel(); a new query makes a new BookSearch.
 */
public final class BookSearch {
    public static final int MAX_HITS = 500;

    public static final class Hit implements Comparable<Hit> {
        public int unit, page, occ, pageNo = -1;   // unit = chapter (reflow) / page (fixed); page = page in chapter; pageNo is 1-based when known
        public String chapter, pos, anchor;
        public float fraction;
        public SearchText.Snip snip;
        @Override public int compareTo(Hit o) { return unit != o.unit ? (unit < o.unit ? -1 : 1) : page != o.page ? (page < o.page ? -1 : 1) : occ - o.occ; }
    }

    public interface Listener {
        void onHit(Hit h);
        /** Percent done, at most every 2 s. */
        void onProgress(int pct);
        void onDone(boolean noText);
    }

    public final String query;
    public final List<Hit> hits = new ArrayList<>();   // UI thread only
    private final Reader reader;
    private final Listener l;
    private final Handler ui;
    private final String needle;
    private final int startUnit;
    private volatile boolean cancelled;
    private boolean running = true;

    // worker state
    private int found;   // worker-side count, stops the walk at MAX_HITS
    private int units, step, pageInUnit = -1, pagesInUnit, scannedPages, emptyPages;
    private boolean fixed, init;
    private long lastProgress;

    public BookSearch(Reader reader, Handler ui, String query, int startUnit, Listener l) {
        this.reader = reader; this.ui = ui; this.query = query; this.l = l;
        this.needle = SearchText.needle(query);
        this.startUnit = Math.max(0, startUnit);
    }

    public boolean running() { return running; }
    public void cancel() { cancelled = true; running = false; }

    public void start() {
        if (needle.length() == 0) { finish(false); return; }
        post();
    }

    private void post() {
        reader.onIdle(new Reader.Task() { @Override public void run(Doc d) { slice(d); } });
    }

    private void finish(final boolean noText) {
        ui.post(new Runnable() { @Override public void run() { if (cancelled) return; running = false; l.onDone(noText); } });
    }

    private int unitAt(int i) { return (startUnit % units + i) % units; }

    private void slice(Doc d) {
        if (cancelled) return;
        long end = SystemClock.elapsedRealtime() + 25;
        if (!init) {
            init = true;
            fixed = !d.reflowable;
            if (fixed) { d.countSome(Long.MAX_VALUE); units = d.pageCount(); } else units = d.chapterCount();
            if (units <= 0) { finish(false); return; }
        }
        while (step < units && found < MAX_HITS && SystemClock.elapsedRealtime() < end) {
            int u = unitAt(step);
            Location loc;
            if (fixed) { loc = d.locOf(u); step++; }
            else {
                if (pageInUnit < 0) { pagesInUnit = d.pagesInChapter(u); pageInUnit = 0; }
                if (pageInUnit >= pagesInUnit) { step++; pageInUnit = -1; continue; }
                loc = new Location(u, pageInUnit++);
            }
            scanPage(d, loc, u);
            if (fixed && scannedPages == 8 && emptyPages == 8 && units > 8) { finish(true); return; }
        }
        long now = SystemClock.elapsedRealtime();
        if (step >= units || found >= MAX_HITS) { finish(fixed && scannedPages > 0 && emptyPages == scannedPages); return; }
        if (now - lastProgress > 2000) {
            lastProgress = now;
            final int pct = Math.min(99, (int) ((step + (pagesInUnit > 0 && pageInUnit > 0 ? pageInUnit / (float) pagesInUnit : 0)) * 100f / units));
            ui.post(new Runnable() { @Override public void run() { if (!cancelled) l.onProgress(pct); } });
        }
        post();
    }

    private void scanPage(Doc d, Location loc, int unit) {
        String n = SearchText.norm(d.pageText(loc));
        scannedPages++;
        if (n.length() == 0) { emptyPages++; return; }
        SearchText.Folded f = SearchText.fold(n, true);
        int[] at = SearchText.findAll(f.s, needle);
        if (at.length == 0) return;
        String ch = d.chapterTitle(loc);
        int pageNo = d.indexOf(loc);
        float fr = d.fractionOf(loc);
        for (int i = 0; i < at.length && i < 20 && found < MAX_HITS; i++) {
            found++;
            Hit h = new Hit();
            h.unit = unit; h.page = fixed ? 0 : loc.page; h.occ = i; h.chapter = ch; h.pageNo = pageNo < 0 ? -1 : pageNo + 1; h.fraction = fr;
            int ms = f.map[at[i]], me = f.map[at[i] + needle.length() - 1] + 1;
            h.snip = SearchText.snippet(n, ms, me, 45, 70);
            h.anchor = n.substring(ms, Math.min(n.length(), ms + 40));
            h.pos = d.matchPosition(loc, h.anchor);
            final Hit fh = h;
            ui.post(new Runnable() { @Override public void run() { if (!cancelled && hits.size() < MAX_HITS) { insert(fh); l.onHit(fh); } } });
        }
    }

    private void insert(Hit h) {
        int i = hits.size();
        while (i > 0 && hits.get(i - 1).compareTo(h) > 0) i--;
        hits.add(i, h);
    }
}
