package app.quire.eink.ui.library;

import android.content.Context;
import app.quire.eink.BuildConfig;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.util.SparseArray;
import android.util.SparseBooleanArray;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import app.quire.eink.QuireApp;
import app.quire.eink.R;
import app.quire.eink.core.Book;
import app.quire.eink.core.BookStore;
import app.quire.eink.core.LibQuery;
import app.quire.eink.core.Scanner;
import app.quire.eink.core.Settings;
import app.quire.eink.core.Worker;
import app.quire.eink.ui.common.Bg;
import app.quire.eink.ui.common.Fmt;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.KitActivity;
import app.quire.eink.ui.kit.Pager;
import app.quire.eink.ui.kit.PagerFooter;
import app.quire.eink.sync.SyncEngine;
import app.quire.eink.ui.kit.TopBar;

/**
 * The library (launched as MainActivity). Shows the DB immediately and scans in the background. All DB reads run on the
 * worker; results arrive as a Snap (counts, hero, the pages around the current one) and are applied on the UI thread.
 * Async changes (covers, progress, scan results) only repaint the tiles whose content changed, at most every 500 ms.
 *
 * Paging: one Pager of 12 (grid) or 7 (list) slots per page. With the hero showing, page 1 is laid out as
 * "virtual" items: the first {@code off} slots are blank, so page 1 holds 8 grid books (or 5 list books) under the hero.
 *
 * Debug: --es path /sdcard/x.epub opens the reader on top of the library.
 */
public class LibraryActivity extends KitActivity implements BookView.Host, BookStore.Listener {
    private static final long STALE_MS = 10 * 60 * 1000, FLUSH_MS = 500, STATUS_MS = 2000;
    private static final int REQ_FOLDER = 1, REQ_LOCATE = 2, REQ_SEARCH = 3;

    /** One consistent read of the library for the current query. */
    static final class Snap {
        LibQuery base;
        boolean grid, filtered, multi;
        int per, off, total;
        Book hero;
        final SparseArray<List<Book>> pages = new SparseArray<>();
        final SparseBooleanArray loading = new SparseBooleanArray();
    }

    private static LibQuery copy(LibQuery q) {
        return new LibQuery().sort(q.sort).filter(q.filter).format(q.format).collection(q.collectionId).search(q.search);
    }

    /** Books of one page (virtual index range minus the hero offset). Any thread. */
    static List<Book> loadPage(BookStore bs, Snap s, int p) {
        int start = Math.max(0, p * s.per - s.off), end = (p + 1) * s.per - s.off;
        if (end <= start) return new ArrayList<>();
        return bs.list(copy(s.base).page(start, end - start));
    }

    private QuireApp app;
    private Settings st;
    private final Handler h = new Handler();
    private long collectionId, locateId;
    private String collectionName = "";

    private FrameLayout root;
    private TopBar bar;
    /** Quire Sync status (PRD story 11): shown only while paired; the icon changes only when the state does. */
    private app.quire.eink.ui.kit.IconButton syncBadge;
    private String syncShown;
    private final SyncEngine.Listener syncListener = new SyncEngine.Listener() {
        @Override public void onStatus(SyncEngine.Status s) { paintSync(s); }

        // Repaint only the book's own slot, and only per 5% step: each repaint is an e-ink refresh.
        @Override public void onDownload(long id, long done, long total, String state, String message) {
            Integer was = BookView.downloadPct.get(id);
            if ("downloading".equals(state)) {
                int p = total > 0 ? (int) (done * 100 / total) / 5 * 5 : 0;
                if (was != null && was == p) return;
                BookView.downloadPct.put(id, p);
            } else if (was == null) return;
            else BookView.downloadPct.remove(id);   // done/failed/cancelled: books.changed() rebinds the label
            if (pager == null) return;
            for (int i = 0; i < pager.perPage(); i++) {
                View v = pager.slotAt(i);
                if (v instanceof BookView && ((BookView) v).book != null && ((BookView) v).book.id == id) {
                    ((BookView) v).prepare();
                    v.invalidate();
                    dirtyViews.add(v);
                    scheduleFlush();
                }
            }
        }
    };
    private Hero hero;
    private ShelfHeader header;
    private Pager pgGrid, pgList, pager;
    private PagerFooter footer;
    private Status status;
    private EmptyState empty;
    private boolean emptyNoMatch;

    private Snap snap;
    private int gen;
    private boolean reloading, pendingFull, scanning, resumed;
    private final ArrayList<View> dirtyViews = new ArrayList<>();
    private boolean flushPending;
    private long lastFlush;

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s);
        app = QuireApp.get();
        st = app.settings;
        root = new FrameLayout(this);
        root.setBackgroundColor(Ink.PAPER);

        pgGrid = newPager(true);
        pgList = newPager(false);
        root.addView(pgGrid, new FrameLayout.LayoutParams(-1, -1));
        root.addView(pgList, new FrameLayout.LayoutParams(-1, -1));

        bar = new TopBar(this, Fmt.greeting()).setDisplay();
        bar.addAction(R.drawable.ic_settings, new View.OnClickListener() {
            @Override public void onClick(View v) { openSettings(); }
        });
        // Library-wide search: title/author now; E7 extends SearchActivity with full-text results.
        bar.addAction(R.drawable.ic_search, new View.OnClickListener() {
            @Override public void onClick(View v) { startActivityForResult(new Intent(LibraryActivity.this, SearchActivity.class), REQ_SEARCH); }
        });
        syncBadge = bar.addAction(R.drawable.ic_refresh, new View.OnClickListener() {
            @Override public void onClick(View v) {
                SyncEngine.Status s = app.sync.status();
                if (!SyncEngine.REVOKED.equals(s.state)) {   // revoked can't sync: Settings › Sync explains and re-pairs
                    if (!SyncEngine.SYNCING.equals(s.state)) app.sync.syncNow();
                    overlays.toast("Syncing…");
                    return;
                }
                startActivity(new Intent().setClassName(LibraryActivity.this, "app.quire.eink.ui.settings.SettingsActivity").putExtra("section", "sync"));
            }
        });
        syncBadge.setVisibility(View.GONE);
        root.addView(bar, new FrameLayout.LayoutParams(-1, Ink.px(Ink.BAR_H)));

        hero = new Hero(this, this, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Book b = hero.book();
                if (b != null) { hero.resume.setLabel("Opening…"); openBook(b); }
            }
        });
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(-1, Ink.px(Hero.H));
        hp.topMargin = Ink.px(Ink.BAR_H);
        root.addView(hero, hp);

        header = new ShelfHeader(this, new ShelfHeader.Listener() {
            @Override public void onPicker() { CollectionsSheet.show(LibraryActivity.this, 0); }
            @Override public void onSort() { SortSheet.show(LibraryActivity.this); }
            @Override public void onMode(boolean grid) {
                if (grid == st.libraryGrid()) return;
                st.setLibraryGrid(grid);
                reload(true, true);
            }
        });
        root.addView(header, new FrameLayout.LayoutParams(-1, Ink.px(ShelfHeader.H), Gravity.TOP));

        footer = new PagerFooter(this);
        root.addView(footer, new FrameLayout.LayoutParams(-1, Ink.px(Ink.FOOTER_H), Gravity.BOTTOM));
        status = new Status(this);
        status.setVisibility(View.GONE);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(Ink.px(558), Ink.px(Ink.FOOTER_H), Gravity.BOTTOM | Gravity.LEFT);
        sp.leftMargin = Ink.px(100);
        root.addView(status, sp);

        empty = new EmptyState(this, new View.OnClickListener() {
            @Override public void onClick(View v) { startScan(); }
        }, new View.OnClickListener() {
            @Override public void onClick(View v) { if (emptyNoMatch) clearFilters(); else chooseFolder(); }
        });
        empty.setVisibility(View.GONE);
        root.addView(empty, new FrameLayout.LayoutParams(-1, -1));

        pager = pgGrid;
        pgList.setVisibility(View.GONE);
        pgGrid.setFooter(footer);
        keyPager = pgGrid;
        header.setVisibility(View.GONE);
        hero.setVisibility(View.GONE);
        setContentView(root);

        scanning = app.scanner.scanIfStale(STALE_MS, scanDone);
        if (scanning) h.postDelayed(statusTick, 1500);
        reload(false, false);

        // Debug (adb): --es press x,y [--ei hold ms] holds a finger there in-app (real long-press path), after the data is in.
        final String press = BuildConfig.DEBUG ? getIntent().getStringExtra("press") : null;
        if (press != null) root.postDelayed(new Runnable() { @Override public void run() {
            String[] a = press.split(",");
            float x = Float.parseFloat(a[0]), y = Float.parseFloat(a[1]);
            final View d = getWindow().getDecorView();
            long t = SystemClock.uptimeMillis();
            d.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, x, y, 0));
            final float fx = x, fy = y;
            d.postDelayed(new Runnable() { @Override public void run() {
                long u = SystemClock.uptimeMillis();
                d.dispatchTouchEvent(android.view.MotionEvent.obtain(u, u, android.view.MotionEvent.ACTION_UP, fx, fy, 0));
            } }, getIntent().getIntExtra("hold", 1200));
        } }, getIntent().getIntExtra("delay", 3000));

        String path = BuildConfig.DEBUG ? getIntent().getStringExtra("path") : null;   // debug: open a book straight away
        if (path != null) {
            Intent r = new Intent();
            r.setClassName(this, "app.quire.eink.ReaderActivity");
            r.putExtras(getIntent());
            startActivity(r);
        }
    }

    private Pager newPager(final boolean grid) {
        Pager p = new Pager(this);
        p.fullEvery = 5;
        p.setBinder(new Pager.Binder() {
            @Override public View create(Context c) { return grid ? new Tile(c, LibraryActivity.this) : new Row(c, LibraryActivity.this); }
            @Override public void bind(View slot, int idx) { bindSlot((BookView) slot, idx); }
        });
        p.setOnPage(new Runnable() { @Override public void run() { onPage(); } });
        if (grid) { p.setGrid(4, 3, 183, 272, 144, 260); p.setPadding(Ink.px(32), Ink.px(164), 0, 0); }
        else { p.setGrid(1, 7, 0, 108, -1, 108); p.setPadding(0, Ink.px(164), 0, 0); }
        return p;
    }

    // ---- lifecycle ----

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        bar.setTitle(Fmt.greeting());
        app.books.addListener(this);
        app.sync.addListener(syncListener);
        paintSync(app.sync.status());
        if (hero != null) hero.resume.setLabel("Resume");
        reload(false, true);   // first start, or back from the reader / Settings: FULL once the data is in
        if (scanning) { h.removeCallbacks(statusTick); h.postDelayed(statusTick, 1500); }
    }

    @Override protected void onPause() {
        super.onPause();
        resumed = false;
        app.books.removeListener(this);
        app.sync.removeListener(syncListener);
        h.removeCallbacks(flushRun);
        h.removeCallbacks(statusTick);
        flushPending = false;
        dirtyViews.clear();
    }

    @Override public void onLibraryChanged() { reload(false, false); }

    // ---- data ----

    /** Re-query on the worker and apply. resetPage: back to page 1 (sort/filter/mode change). full: FULL refresh once applied. */
    void reload(boolean resetPage, boolean full) {
        if (full) pendingFull = true;
        final int g = ++gen;
        final boolean grid = st.libraryGrid(), reset = resetPage;
        final LibQuery base = st.libQuery().collection(collectionId);
        final boolean heroOk = st.showContinueReading() && !base.isFiltered();
        final int cur = resetPage || pager == null || (pager == pgGrid) != grid ? 0 : pager.page();
        Bg.post(new Runnable() {
            @Override public void run() {
                final Snap s = new Snap();
                s.base = base; s.grid = grid; s.per = grid ? 12 : 7;
                s.hero = heroOk ? app.books.continueReading() : null;
                s.off = s.hero == null ? 0 : grid ? 4 : 2;
                s.total = app.books.count(base);
                s.filtered = base.isFiltered();
                s.multi = app.books.formats().size() > 1;
                int last = Math.max(0, (s.total + s.off + s.per - 1) / s.per - 1);
                for (int p = Math.max(0, cur - 1); p <= Math.min(last, cur + 1); p++) s.pages.put(p, loadPage(app.books, s, p));
                app.worker.ui.post(new Runnable() { @Override public void run() { if (g == gen) apply(s, reset); } });
            }
        });
    }

    private void apply(Snap s, boolean reset) {
        Pager want = s.grid ? pgGrid : pgList;
        if (want != pager) {
            pager.setVisibility(View.GONE);
            pager = want;
            pager.setVisibility(View.VISIBLE);
            pager.setFooter(footer);
            keyPager = pager;
            reset = true;
        }
        snap = s;
        reloading = true;
        pager.setCount(s.total + s.off);
        if (reset) pager.setPage(0, false);
        reloading = false;
        if (s.hero != null && hero.bind(s.hero)) dirtyViews.add(hero);
        header.set(headerName(s), s.total, sortLabel(), s.grid);
        updateEmpty();
        positionChrome();
        debugOpen();
        if (pendingFull) {
            pendingFull = false;
            dirtyViews.clear();
            h.removeCallbacks(flushRun);
            flushPending = false;
            Ink.refresh(root, Ink.FULL);
        } else if (!dirtyViews.isEmpty()) scheduleFlush();
    }

    /** Debug (adb): --es open sort|collections|book|search, --ei idx N (book index on page 1). Consumed once. */
    private void debugOpen() {
        String o = BuildConfig.DEBUG ? getIntent().getStringExtra("open") : null;
        if (o == null) return;
        getIntent().removeExtra("open");
        if (o.equals("sort")) SortSheet.show(this);
        else if (o.equals("collections")) CollectionsSheet.show(this, 0);
        else if (o.equals("book")) { Book b = bookAt(snap.off + getIntent().getIntExtra("idx", 0)); if (b != null) BookSheet.show(this, b); }
        else if (o.equals("search")) startActivity(new Intent(this, SearchActivity.class));
    }

    private String headerName(Snap s) {
        StringBuilder b = new StringBuilder();
        if (collectionId != 0) b.append(collectionName);
        int f = s.base.filter, m = s.base.format;
        if (f != LibQuery.FILTER_ALL) append(b, f == LibQuery.FILTER_UNREAD ? "Unread" : f == LibQuery.FILTER_READING ? "Reading" : "Finished");
        if (m != LibQuery.FMT_ALL) append(b, m == LibQuery.FMT_EPUB ? "EPUB" : m == LibQuery.FMT_PDF ? "PDF" : m == LibQuery.FMT_COMICS ? "Comics" : "Other");
        return b.length() == 0 ? "All books" : b.toString();
    }

    private static void append(StringBuilder b, String s) { if (b.length() > 0) b.append(" · "); b.append(s); }

    private String sortLabel() {
        switch (st.sort()) {
            case LibQuery.SORT_TITLE: return "Title";
            case LibQuery.SORT_AUTHOR: return "Author";
            case LibQuery.SORT_PROGRESS: return "Progress";
            case LibQuery.SORT_ADDED: return "Added";
            default: return "Recent";
        }
    }

    /** From the collections sheet: 0 = all books. */
    void setCollection(long id, String name) {
        collectionId = id;
        collectionName = name == null ? "" : name;
        reload(true, true);
    }

    long collection() { return collectionId; }

    Settings settingsRef() { return st; }

    private void clearFilters() {
        st.setFilter(LibQuery.FILTER_ALL);
        st.setFormatFilter(LibQuery.FMT_ALL);
        collectionId = 0;
        reload(true, true);
    }

    // ---- slots ----

    private Book bookAt(int idx) {
        Snap s = snap;
        if (s == null) return null;
        int bi = idx - s.off;
        if (bi < 0) return null;
        int p = idx / s.per, start = Math.max(0, p * s.per - s.off);
        List<Book> l = s.pages.get(p);
        if (l == null) { l = loadPage(app.books, s, p); s.pages.put(p, l); }   // rare: page not prefetched yet (a 5 ms query)
        int k = bi - start;
        return k >= 0 && k < l.size() ? l.get(k) : null;
    }

    private void bindSlot(BookView v, int idx) {
        Book b = bookAt(idx);
        if (b == null) { v.book = null; v.setVisibility(View.INVISIBLE); return; }
        if (v.bind(b, snap.multi) && reloading) dirtyViews.add(v);
    }

    private void onPage() {
        if (header == null || pager == null) return;
        positionChrome();
        if (reloading) return;
        dirtyViews.clear();
        h.removeCallbacks(flushRun);
        flushPending = false;
        Snap s = snap;
        if (s != null) { prefetch(s, pager.page() - 1); prefetch(s, pager.page() + 1); }
    }

    private void prefetch(final Snap s, final int p) {
        if (p < 0 || p * s.per >= s.total + s.off || s.pages.get(p) != null || s.loading.get(p)) return;
        s.loading.put(p, true);
        Bg.post(new Runnable() {
            @Override public void run() {
                final List<Book> l = loadPage(app.books, s, p);
                app.worker.ui.post(new Runnable() { @Override public void run() { if (s.pages.get(p) == null) s.pages.put(p, l); } });
            }
        });
    }

    /** Hero, shelf header and grid origin depend on the page and on what is showing. */
    private void positionChrome() {
        Snap s = snap;
        if (s == null || header == null) return;
        boolean heroOn = s.hero != null && s.off > 0 && pager.page() == 0;
        boolean headerOn = s.total > 0 || s.filtered;
        hero.setVisibility(heroOn ? View.VISIBLE : View.GONE);
        header.setVisibility(headerOn ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) header.getLayoutParams();
        int top = Ink.px((heroOn ? 352 : 96) - 2);
        if (lp.topMargin != top) { lp.topMargin = top; header.setLayoutParams(lp); }
        int pt = Ink.px(heroOn ? (s.grid ? 148 : 204) : 164);
        if (pager.getPaddingTop() != pt) pager.setPadding(pager.getPaddingLeft(), pt, 0, 0);
        footer.setVisibility(s.total > 0 ? View.VISIBLE : View.GONE);
    }

    private void updateEmpty() {
        Snap s = snap;
        boolean none = s != null && s.total == 0;
        pager.setVisibility(none ? View.GONE : View.VISIBLE);
        empty.setVisibility(none ? View.VISIBLE : View.GONE);
        if (!none) return;
        emptyNoMatch = s.filtered;
        if (emptyNoMatch) empty.set(false, false, "Nothing matches", "", null, "Clear filters");
        else if (scanning) empty.set(true, true, "Looking for books…", app.scanner.foundSoFar() + " books found", null, null);
        else empty.set(true, true, "No books yet", "Quire looks in /sdcard/Books and /sdcard/Download. Copy books there, or choose other folders.",
                "Scan for books", "Choose folders");
    }

    // ---- coalesced repaint ----

    @Override public void onCoverReady(BookView v) { dirtyViews.add(v); scheduleFlush(); }

    private void scheduleFlush() {
        if (flushPending || !resumed) return;
        flushPending = true;
        h.postDelayed(flushRun, Math.max(0, lastFlush + FLUSH_MS - SystemClock.uptimeMillis()));
    }

    private final Runnable flushRun = new Runnable() {
        @Override public void run() {
            flushPending = false;
            lastFlush = SystemClock.uptimeMillis();
            Rect r = null;
            for (View v : dirtyViews) {
                if (v.getVisibility() != View.VISIBLE || v.getWidth() == 0) continue;
                int l = 0, t = 0;
                for (View c = v; c != root && c.getParent() instanceof View; c = (View) c.getParent()) { l += c.getLeft(); t += c.getTop(); }
                Rect b = new Rect(l, t, l + v.getWidth(), t + v.getHeight());
                if (r == null) r = b; else r.union(b);
            }
            dirtyViews.clear();
            if (r != null) Ink.refresh(root, Ink.PARTIAL, r);
        }
    };

    // ---- scanning ----

    private final Scanner.Callback scanDone = new Scanner.Callback() {
        @Override public void onScanDone(Scanner.Result r) {
            scanning = false;
            h.removeCallbacks(statusTick);
            status.setVisibility(View.GONE);
            reload(false, false);
        }
    };

    private final Runnable statusTick = new Runnable() {
        @Override public void run() {
            if (!app.scanner.isScanning()) return;
            if (snap != null && snap.total == 0 && !snap.filtered) updateEmpty();
            else { status.set("Looking for books… " + app.scanner.foundSoFar() + " found"); status.setVisibility(View.VISIBLE); }
            h.postDelayed(this, STATUS_MS);
        }
    };

    private void startScan() {
        scanning = true;
        app.scanner.scan(scanDone);
        updateEmpty();
        h.removeCallbacks(statusTick);
        h.postDelayed(statusTick, STATUS_MS);
    }

    private void chooseFolder() {
        Intent i = new Intent();
        i.setClassName(this, "app.quire.eink.ui.settings.FolderBrowserActivity");
        i.putExtra("mode", "folder");
        startActivityForResult(i, REQ_FOLDER);
        overridePendingTransition(0, 0);
    }

    /** "Locate file..." for a missing book: pick the new file in the folder browser. */
    void locate(Book b) {
        locateId = b.id;
        Intent i = new Intent();
        i.setClassName(this, "app.quire.eink.ui.settings.FolderBrowserActivity");
        i.putExtra("mode", "file");
        File dir = new File(b.path).getParentFile();
        if (dir != null && dir.isDirectory()) i.putExtra("start", dir.getPath());
        startActivityForResult(i, REQ_LOCATE);
        overridePendingTransition(0, 0);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_SEARCH && res == RESULT_OK && data != null) {   // a missing book tapped in search: the same sheet as the grid
            final long mid = data.getLongExtra("missingId", 0);
            if (mid > 0) Bg.post(new Runnable() { @Override public void run() {
                final Book mb = app.books.get(mid);
                app.worker.ui.post(new Runnable() { @Override public void run() { if (mb != null) BookSheet.show(LibraryActivity.this, mb); } });
            } });
            return;
        }
        final String path = res == RESULT_OK && data != null ? data.getStringExtra("path") : null;
        if (path == null) return;
        if (req == REQ_FOLDER) {
            List<String> f = st.scanFolders();
            if (!f.contains(path)) { f.add(path); st.setScanFolders(f); }
            startScan();
        } else if (req == REQ_LOCATE && locateId != 0) {
            final long bid = locateId;
            locateId = 0;
            Bg.post(new Runnable() {
                @Override public void run() { app.books.relink(bid, path); app.covers.enqueueAll(); }
            });
        }
    }

    // ---- actions ----

    void openBook(Book b) { Open.book(this, b); }

    @Override public void onOpen(Book b) {
        if (b.missing) BookSheet.show(this, b); else openBook(b);
    }

    @Override public void onMenu(Book b) { BookSheet.show(this, b); }

    private void paintSync(SyncEngine.Status s) {
        String shown = !s.paired() ? null : SyncEngine.ERROR.equals(s.state) || SyncEngine.REVOKED.equals(s.state) || SyncEngine.OFFLINE.equals(s.state) ? "warn" : "ok";
        if (shown == null ? syncShown == null : shown.equals(syncShown)) return;
        syncShown = shown;
        syncBadge.setVisibility(shown == null ? View.GONE : View.VISIBLE);
        syncBadge.setIcon("warn".equals(shown) ? R.drawable.ic_info : R.drawable.ic_refresh);
        bar.requestLayout();
        Ink.refresh(bar, Ink.PARTIAL);
    }

    private void openSettings() {
        startActivity(new Intent().setClassName(this, "app.quire.eink.ui.settings.SettingsActivity"));
    }

    // ---- BACK: overlays (KitActivity) -> filter / collection -> page 1 -> exit ----

    @Override protected boolean onBack() {
        if (st.filter() != LibQuery.FILTER_ALL || st.formatFilter() != LibQuery.FMT_ALL || collectionId != 0) { clearFilters(); return true; }
        if (pager.page() > 0) { pager.setPage(0, true); return true; }
        return false;
    }

    /** Quiet one-line scan status over the footer's centre label. */
    private static final class Status extends View {
        private String text = "";
        private final Paint p;
        Status(Context c) { super(c); p = Ink.paint(c, Ink.T_META); p.setTextAlign(Paint.Align.CENTER); }
        void set(String s) {
            if (s.equals(text)) return;
            text = s;
            if (getVisibility() == VISIBLE) Ink.refresh(this, Ink.PARTIAL);
        }
        @Override protected void onDraw(Canvas c) {
            Ink.rect(c, 0, 0, getWidth(), getHeight(), Ink.PAPER);
            c.drawText(text, getWidth() / 2f, Ink.baseline(p, getHeight() / 2f), p);
        }
    }
}
