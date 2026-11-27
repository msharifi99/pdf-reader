package app.quire.eink;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;

import app.quire.eink.annot.BookAnnots;
import app.quire.eink.core.Annotations;
import app.quire.eink.core.Book;
import app.quire.eink.core.BookSearch;
import app.quire.eink.core.BookStore;
import app.quire.eink.core.Settings;
import app.quire.eink.core.Typography;
import app.quire.eink.core.Worker;
import app.quire.eink.eink.Epd;
import app.quire.eink.eink.Keys;
import app.quire.eink.eink.Refresh;
import app.quire.eink.engine.Doc;
import app.quire.eink.engine.DocException;
import app.quire.eink.engine.FixedStyle;
import app.quire.eink.engine.Reader;
import app.quire.eink.engine.ReflowStyle;
import app.quire.eink.engine.TocItem;
import app.quire.eink.ui.library.BookSheet;
import app.quire.eink.ui.kit.BottomSheet;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.KitDialog;
import app.quire.eink.ui.kit.Overlays;
import app.quire.eink.ui.kit.PopoverMenu;
import app.quire.eink.ui.kit.TextInput;
import app.quire.eink.ui.reader.AnnotUi;
import app.quire.eink.ui.reader.BookPrefs;
import app.quire.eink.ui.reader.BookmarksTab;
import app.quire.eink.ui.reader.HighlightsTab;
import app.quire.eink.ui.reader.BottomChrome;
import app.quire.eink.ui.reader.ContentsPanel;
import app.quire.eink.ui.reader.EndCard;
import app.quire.eink.ui.reader.GoToView;
import app.quire.eink.ui.reader.PageView;
import app.quire.eink.ui.reader.MatchOverlay;
import app.quire.eink.ui.reader.SearchBar;
import app.quire.eink.ui.reader.SearchPanel;
import app.quire.eink.ui.reader.TopChrome;
import app.quire.eink.ui.reader.TypographySheet;
import app.quire.eink.ui.reader.ViewSheet;

import java.io.File;
import java.util.Date;
import java.util.List;

/**
 * The reader screen. Intent extras: "path" (required), "bookId" (long), "position" (optional start, see Reader.position()),
 * "fraction" (optional float). Result (RESULT_OK): "position", "fraction", "page", "pageCount".
 * Progress is saved here (BookStore.markOpened on open, setProgress 2 s after the last turn and in onPause).
 * Debug extras: "keepon" (keep screen on), and style overrides (see applyDebugExtras); the same extras
 * delivered again (singleTop onNewIntent) restyle or jump the open book, which scripts adb tests.
 *
 * Hooks for the other tasks: E6 implements toggleBookmark(), setBookmarked(), onLongPress() and replaces
 * {@link #bookmarksTab} / {@link #highlightsTab}; E7 replaces openSearch().
 */
public class ReaderActivity extends Activity implements Reader.Listener, PageView.Listener {
    private static final String TAG = "QuireReader";
    private static final long LONG_KEY_MS = 800, SAVE_MS = 2000, READ_CAP_MS = 120000;

    private final Handler h = new Handler();
    private final Overlays overlays = new Overlays(this);
    private QuireApp app;
    private Settings settings;
    private FrameLayout root;
    private PageView view;
    private TopChrome top;
    private BottomChrome bottom;
    private Reader reader;

    // book
    private String path;
    private long bookId = -1;
    private Book book;
    private boolean failed, fixed, comic;
    private String startPos;
    private float startFr;
    private ReflowStyle rs0;
    private FixedStyle fs0;
    private Typography typo = Typography.DEFAULT;
    private boolean typoBookOnly, typoChanged;
    private FixedStyle fixedStyle = new FixedStyle();

    // chrome and overlays
    private boolean chromeOn, hideChromeOnPage, endShown;
    private int chromeHides;
    private ContentsPanel panel;
    private TypographySheet typoSheet;
    private View pendingClose;
    /** E7: the search sheet's input and results area (an empty stub until E7 fills it). */
    public TextInput searchInput;
    public FrameLayout searchResults;
    /** E6: the Contents tabs, created with the reader. */
    public ContentsPanel.ExtraTab bookmarksTab, highlightsTab;
    private AnnotUi annot;

    // jumps ("Back to p. n" chip)
    private String originPos;
    private float originFr;
    private int originPage, turnsSinceJump;

    // keys
    private boolean longKeyFired;
    private int keyDownDir, keyDownToc, keyDownPage;

    // progress
    private boolean resumed, finishedFlag;
    /** Quire Sync moved the place: the page it lands on isn't saved back (it came from the server). */
    private boolean syncLanding, syncQuiet;
    private final app.quire.eink.sync.SyncEngine.Listener syncListener = new app.quire.eink.sync.SyncEngine.Listener() {
        @Override public void onProgressMoved(long id, String deviceName) { if (id == bookId) followSync(deviceName); }
        @Override public void onAnnotations(long id) { if (id == bookId && annot != null) annot.reload(); }
    };
    private long lastTurnAt;
    private int secs;

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        app = QuireApp.get();
        settings = app.settings;
        Intent in = getIntent();
        app.worker.readerOpen = true;
        app.sync.addListener(syncListener);
        Reader.DEBUG = BuildConfig.DEBUG && in.getBooleanExtra("keepon", false);
        if (Reader.DEBUG) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                    | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
        path = in.getStringExtra("path");
        bookId = in.getLongExtra("bookId", -1);
        String lower = path == null ? "" : path.toLowerCase();
        fixed = !isReflowableExt(lower);
        comic = lower.endsWith(".cbz") || lower.endsWith(".cbr") || lower.matches(".*\\.(png|jpe?g|tiff?|gif|bmp)$");

        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getMetrics(dm);
        root = new FrameLayout(this);
        view = new PageView(this);
        view.statusBacking = fixed;
        view.listener = this;
        root.addView(view, new FrameLayout.LayoutParams(Overlays.MATCH, Overlays.MATCH));
        top = new TopChrome(this, fixed, new TopChrome.Actions() {
            @Override public void back() { finish(); }
            @Override public void contents() { openContents(); }
            @Override public void search() { openSearch(); }
            @Override public void typography() { openTypography(); }
            @Override public void light() { openLight(); }
            @Override public void bookmark() { toggleBookmark(); }
            @Override public void more(View anchor) { openMore(anchor); }
        });
        top.setVisibility(View.GONE);
        root.addView(top, new FrameLayout.LayoutParams(Overlays.MATCH, Ink.px(Ink.BAR_H), Gravity.TOP));
        bottom = new BottomChrome(this, new BottomChrome.Actions() {
            @Override public void prevChapter() { jumpChapter(-1, reader.tocIndex(), reader.page()); }
            @Override public void nextChapter() { jumpChapter(1, reader.tocIndex(), reader.page()); }
            @Override public void goTo() { openGoTo(); }
            @Override public void backChip() { backToOrigin(); }
            @Override public void scrub(int page) { markOrigin(); reader.goToPage(page); }
        });
        bottom.setVisibility(View.GONE);
        root.addView(bottom, new FrameLayout.LayoutParams(Overlays.MATCH, Ink.px(176), Gravity.BOTTOM));
        setContentView(root);
        applySettings();

        if (path == null) { fail(new DocException(DocException.CORRUPT, "no path", null)); return; }
        pendingSearchQuery = in.getStringExtra("searchQuery");
        pendingSearchUnit = in.getIntExtra("searchUnit", 0);
        String pos = in.getStringExtra("position");
        float fr = in.getFloatExtra("fraction", 0f);
        if (s != null && s.getString("position") != null) { pos = s.getString("position"); fr = s.getFloat("fraction"); }
        final String fpos = pos;
        final float ffr = fr;
        final String password = in.getStringExtra("password");
        reader = new Reader(this, app.worker, dm.widthPixels, dm.heightPixels, this);
        annot = new AnnotUi(this, root, view, overlays, reader, new AnnotUi.Host() {
            @Override public void hideChrome() { if (chromeOn) ReaderActivity.this.hideChrome(true); }
            @Override public void hideIme() { ReaderActivity.this.hideIme(); }
            @Override public void search(String q) { searchSelection(q); }
            @Override public void changed() { if (panel != null) { panel.refreshTabLabel(0); panel.refreshTabLabel(1); } }
            @Override public void setBookmarked(boolean on) { ReaderActivity.this.setBookmarked(on); }
            @Override public String chapter() { String c = reader.chapterTitle(); return c == null ? "" : c; }
        });
        bookmarksTab = new BookmarksTab(annot, reader);
        highlightsTab = new HighlightsTab(annot, reader);
        final Intent debug = in;
        // DB reads and the markOpened write happen on the worker, then the reader opens with the stored typography
        app.worker.post(Worker.RENDER, new Runnable() { @Override public void run() {
            BookStore books = app.books;
            Book b = null;
            try { b = bookId > 0 ? books.get(bookId) : books.getByPath(path); } catch (Throwable t) { Log.w(TAG, "book lookup failed: " + t); }
            long id = b != null ? b.id : -1;
            Log.i(TAG, "book id=" + id + " path=" + path + " stored position=" + (b == null ? null : b.position));
            String json = id > 0 ? books.getBookTypography(id) : null;
            Typography t = Typography.fromJson(json, settings.typography());
            FixedStyle base = new FixedStyle();
            base.rtl = comic && settings.comicsRtl();
            final FixedStyle f = BookPrefs.fixedFromJson(json, base);
            final boolean bookOnly = json != null && !fixed;
            if (id > 0) { books.markOpened(id); app.sync.bookOpened(id); }   // D12: sync when a book opens
            final Book fb = b;
            final long fid = id;
            final Typography ft = t;
            final String pp = fpos != null ? fpos : fb != null ? fb.position : null;
            final float pf = fpos != null || fb == null ? ffr : fb.fraction;
            ReflowStyle rs = BookPrefs.toStyle(ft);
            FixedStyle fs = f.copy();
            if (BuildConfig.DEBUG) applyDebugExtras(debug, rs, fs);
            rs0 = rs; fs0 = fs; startPos = pp; startFr = pf;
            app.worker.ui.post(new Runnable() { @Override public void run() {
                book = fb; bookId = fid; typo = ft; typoBookOnly = bookOnly; fixedStyle = f; finishedFlag = fb != null && fb.finished;
                applySettings();
            } });
            if (id > 0) {   // E6: annotations of this book, and the overlay that draws them
                try {
                    BookAnnots ba = new BookAnnots(new Annotations(app.db), app.worker, id);
                    ba.load();
                    annot.annots = ba;
                    reader.setOverlayProvider(ba);
                } catch (Throwable ae) { Log.w(TAG, "annotations failed: " + ae); }
            }
            // open from this worker job (not after a hop to the UI thread): the worker would otherwise pick a long cover job in between
            reader.open(path, password, pp, pf, rs, fs);
        } });
    }

    private static boolean isReflowableExt(String p) {
        return !(p.endsWith(".pdf") || p.endsWith(".cbz") || p.endsWith(".cbr") || p.endsWith(".xps") || p.endsWith(".png")
                || p.endsWith(".jpg") || p.endsWith(".jpeg") || p.endsWith(".tif") || p.endsWith(".tiff") || p.endsWith(".gif"));
    }

    /** @return true if any style extra was present. */
    private static boolean applyDebugExtras(Intent in, ReflowStyle rs, FixedStyle fs) {
        boolean any = false;
        for (String k : new String[]{"fontSize", "font", "margin", "spacing", "justify", "pub", "fit", "crop", "contrast", "rotate"}) any |= in.hasExtra(k);
        if (in.hasExtra("fontSize")) rs.sizePx = in.getIntExtra("fontSize", rs.sizePx);
        if (in.hasExtra("font")) rs.font = in.getIntExtra("font", rs.font);
        if (in.hasExtra("margin")) rs.marginPct = in.getIntExtra("margin", rs.marginPct);
        if (in.hasExtra("spacing")) rs.lineSpacing = in.getFloatExtra("spacing", rs.lineSpacing);
        if (in.hasExtra("justify")) rs.justify = in.getBooleanExtra("justify", false);
        if (in.hasExtra("pub")) rs.publisherStyles = in.getIntExtra("pub", rs.publisherStyles);
        if (in.hasExtra("fit")) fs.fit = in.getIntExtra("fit", fs.fit);
        if (in.hasExtra("crop")) fs.crop = in.getBooleanExtra("crop", false);
        if (in.hasExtra("contrast")) fs.contrast = in.getIntExtra("contrast", 0);
        if (in.hasExtra("rotate")) fs.rotate = in.getIntExtra("rotate", 0);
        return any;
    }

    @Override protected void onNewIntent(Intent in) {
        super.onNewIntent(in);
        if (!BuildConfig.DEBUG || reader == null || !reader.isOpen()) return;   // only debug extras arrive here
        ReflowStyle rs = reader.reflowStyle();
        FixedStyle fs = reader.fixedStyle();
        if (applyDebugExtras(in, rs, fs)) { if (reader.isReflowable()) reader.setReflowStyle(rs); else reader.setFixedStyle(fs); }
        if (in.hasExtra("searchQuery")) openSearch(in.getStringExtra("searchQuery"));   // debug: runs a search
        if (in.hasExtra("searchGo") && search != null && in.getIntExtra("searchGo", 0) < search.hits.size()) gotoHit(search.hits.get(in.getIntExtra("searchGo", 0)));
        if (in.hasExtra("searchStep")) stepHit(in.getIntExtra("searchStep", 1));
        if (in.hasExtra("goto")) reader.goToPage(in.getIntExtra("goto", 0));
        if (in.hasExtra("press")) press(in.getStringExtra("press"));   // debug: "x,y,dx,dy" holds a finger down for 4 s (screenshots of drags)
        if (in.getBooleanExtra("dither", false)) Epd.fullDither(view);
        if (in.hasExtra("fullEvery")) view.refresh.fullEvery = in.getIntExtra("fullEvery", 6);
        if (in.getBooleanExtra("dump", false)) Log.i(TAG, "dump page=" + reader.page() + "/" + reader.pageCount() + " position=" + reader.position() + " fraction=" + reader.fraction() + " chapter=" + reader.chapterTitle() + " left=" + reader.pagesLeftInChapter());
    }

    private void press(String spec) {
        String[] a = spec.split(",");
        float x = Float.parseFloat(a[0]), y = Float.parseFloat(a[1]), dx = a.length > 3 ? Float.parseFloat(a[2]) : 0, dy = a.length > 3 ? Float.parseFloat(a[3]) : 0;
        long t = SystemClock.uptimeMillis();
        final View d = decor();
        d.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, x, y, 0));
        d.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t + 50, android.view.MotionEvent.ACTION_MOVE, x + dx, y + dy, 0));
        final float ux = x + dx, uy = y + dy;
        h.postDelayed(new Runnable() { @Override public void run() {
            long u = SystemClock.uptimeMillis();
            d.dispatchTouchEvent(android.view.MotionEvent.obtain(u, u, android.view.MotionEvent.ACTION_UP, ux, uy, 0));
        } }, 4000);
    }

    // ---- public API for the other tasks ------------------------------------------------------------------------

    public Reader getReader() { return reader; }
    public PageView getPageView() { return view; }
    public Overlays getOverlays() { return overlays; }
    public String getPosition() { return reader == null ? null : reader.position(); }
    public float getFraction() { return reader == null ? 0f : reader.fraction(); }
    public long getBookId() { return bookId; }

    /** E6: toggle the bookmark of the current page. Called by the top-bar icon and by a tap on the page's top-right corner. */
    public void toggleBookmark() { if (annot != null) annot.toggleBookmark(); }

    /** E7 hook: "Search" in the selection popover. Opens the search with the text in the input (E7: call openSearch(String) once it exists). */
    private void searchSelection(String q) {
        openSearch(q);
    }

    /** E6: call when the current page's bookmark state is known or changes (dog-ear on the page, filled icon in the chrome). */
    public void setBookmarked(boolean on) {
        view.setBookmarked(on);
        top.setBookmarked(on);
        view.invalidate(view.getWidth() - 60, 0, view.getWidth(), 60);
    }

    // ---- in-book search (E7) ------------------------------------------------------------------------------------

    private SearchPanel searchPanel;
    private SearchBar searchBar;
    private MatchOverlay matchOv;
    private BookSearch search;
    private String searchQuery, pendingSearchQuery;
    private int pendingSearchUnit;
    private boolean autoJump, listDirty;
    private BookSearch.Hit curHit;
    private float[] pendingBox;
    private long searchT0;

    public void openSearch() { openSearch(null); }

    /** Opens the search screen; a non-null query is filled in and searched at once (E6 calls this from the selection popover). */
    public void openSearch(String query) {
        if (reader == null || !reader.isOpen()) return;
        if (searchPanel != null) { if (query != null) { searchPanel.input.setText(query); runSearch(query); } return; }
        if (chromeOn) hideChrome(true);
        final SearchPanel sp = new SearchPanel(this, new SearchPanel.Host() {
            @Override public void submit(String q) { runSearch(q); }
            @Override public void open(BookSearch.Hit hit) { gotoHit(hit); }
            @Override public void close() { overlays.pop(searchPanel, true); }
        }, !comic);
        searchPanel = sp;
        searchInput = sp.input;
        overlays.push(sp, Gravity.TOP | Gravity.LEFT, 0, 0, Overlays.MATCH, Overlays.MATCH, false, new Runnable() { @Override public void run() {
            sp.hideKeyboard();
            searchPanel = null;
            if (curHit == null && search != null) { search.cancel(); search = null; }   // closed without opening a result: stop walking the book
        } });
        Ink.refresh(decor(), Ink.FULL);
        if (comic) return;
        if (search != null) { sp.input.setText(searchQuery); sp.setHits(search.hits); sp.setStatus(searchStatus()); }
        if (query != null) { sp.input.setText(query); runSearch(query); }
        else if (search == null) sp.focus();
    }

    private String searchStatus() {
        int n = search == null ? 0 : search.hits.size();
        return n + (n == 1 ? " result" : " results");
    }

    private final BookSearch.Listener searchListener = new BookSearch.Listener() {
        @Override public void onHit(BookSearch.Hit hit) {
            if (search != null && search.hits.size() == 1) Log.i(TAG, "search first hit after " + (SystemClock.elapsedRealtime() - searchT0) + " ms");
            if (autoJump && curHit == null) gotoHit(hit);
            updateBar();
            if (searchPanel != null && !listDirty) {
                listDirty = true;
                h.postDelayed(new Runnable() { @Override public void run() {
                    listDirty = false;
                    if (searchPanel != null && search != null) { searchPanel.refreshList(); Ink.refresh(searchPanel, Ink.PARTIAL); }
                } }, 700);
            }
        }
        @Override public void onProgress(int pct) {
            if (searchPanel != null) { searchPanel.setStatus("Searching\u2026 " + pct + "%"); Ink.refresh(searchPanel, Ink.PARTIAL); }
        }
        @Override public void onDone(boolean noText) {
            Log.i(TAG, "search done after " + (SystemClock.elapsedRealtime() - searchT0) + " ms: " + (search == null ? 0 : search.hits.size()) + " hits noText=" + noText);
            updateBar();
            if (searchPanel == null || search == null) return;
            searchPanel.refreshList();
            searchPanel.setStatus(noText || search.hits.isEmpty() ? "" : searchStatus());
            searchPanel.setNone(noText ? "This book has no searchable text" : search.hits.isEmpty() ? "No matches for \u2018" + searchQuery + "\u2019" : "");
            Ink.refresh(searchPanel, Ink.PARTIAL);
        }
    };

    private void runSearch(String q) {
        if (q.length() == 0 || reader == null) return;
        if (search != null) search.cancel();
        curHit = null; autoJump = false;
        searchQuery = q;
        searchT0 = SystemClock.elapsedRealtime();
        search = new BookSearch(reader, app.worker.ui, q, 0, searchListener);
        if (searchPanel != null) { searchPanel.setHits(search.hits); searchPanel.setStatus("Searching\u2026"); searchPanel.setNone(""); Ink.refresh(searchPanel, Ink.PARTIAL); }
        search.start();
    }

    /** Library full-text hit: search from the hit's chapter/page on and jump to the first match. */
    private void startAutoSearch(String q, int unit) {
        searchQuery = q; autoJump = true; curHit = null;
        searchT0 = SystemClock.elapsedRealtime();
        search = new BookSearch(reader, app.worker.ui, q, unit, searchListener);
        showBar(true);
        updateBar();
        search.start();
    }

    private void gotoHit(BookSearch.Hit hit) {
        curHit = hit;
        showBar(true);
        updateBar();
        markOrigin();
        pendingBox = null;
        if (searchPanel != null) { searchPanel.hideKeyboard(); pendingClose = searchPanel; }
        final String q = searchQuery;
        final BookSearch.Hit hh = hit;
        reader.goToPosition(hit.pos, hit.fraction);
        reader.onWorkerPage(new Reader.PageTask() { @Override public void run(Doc d, com.artifex.mupdf.fitz.Location loc, int strip, FixedStyle fs) {
            final Doc.MatchBox mb = d.matchBox(loc, fs, q, hh.anchor, 0, hh.occ);
            app.worker.ui.post(new Runnable() { @Override public void run() { onMatchBox(mb, hh); } });
        } });
    }

    private void onMatchBox(Doc.MatchBox mb, BookSearch.Hit hit) {
        if (curHit != hit || mb.rects.length == 0 || matchOv == null) return;
        if (mb.strip != reader.strip()) { pendingBox = mb.rects; reader.goToStrip(mb.strip); }
        else matchOv.set(mb.rects);
    }

    /** From onPage: a new page clears the box (unless a strip change is waiting for its box). Also tells the indexer the reader is busy. */
    private void searchPageShown() {
        app.indexer.touch();
        if (matchOv == null) return;
        if (pendingBox != null) { float[] b = pendingBox; pendingBox = null; matchOv.set(b); }
        else if (matchOv.has()) matchOv.set(null);
    }

    private void showBar(boolean on) {
        if (searchBar == null) {
            matchOv = new MatchOverlay(this);
            root.addView(matchOv, 1, new FrameLayout.LayoutParams(Overlays.MATCH, Overlays.MATCH));
            searchBar = new SearchBar(this, new Runnable() { @Override public void run() { stepHit(-1); } },
                    new Runnable() { @Override public void run() { stepHit(1); } },
                    new Runnable() { @Override public void run() { closeSearchBar(); } });
            root.addView(searchBar, 2, new FrameLayout.LayoutParams(Overlays.MATCH, Ink.px(72), Gravity.BOTTOM));
        }
        searchBar.setVisibility(on ? View.VISIBLE : View.GONE);
        Ink.refresh(decor(), Ink.PARTIAL, new Rect(0, Ink.screenH() - Ink.px(72), Ink.screenW(), Ink.screenH()));
    }

    private boolean searchBarOn() { return searchBar != null && searchBar.getVisibility() == View.VISIBLE; }

    private void closeSearchBar() {
        if (search != null) search.cancel();
        search = null; curHit = null; autoJump = false; pendingBox = null;
        if (matchOv != null && matchOv.has()) matchOv.set(null);
        showBar(false);
    }

    private void updateBar() {
        if (!searchBarOn() || search == null) return;
        int n = search.hits.size(), i = curHit == null ? -1 : search.hits.indexOf(curHit);
        String c = curHit == null ? (search.running() ? "Searching\u2026" : "0 of 0") : (i + 1) + " of " + n + (search.running() ? "+" : "");
        searchBar.set(c, searchQuery, i > 0, i >= 0 && i + 1 < n);
    }

    private void stepHit(int d) {
        if (search == null || curHit == null) return;
        int i = search.hits.indexOf(curHit) + d;
        if (i >= 0 && i < search.hits.size()) gotoHit(search.hits.get(i));
    }

    // ---- settings -----------------------------------------------------------------------------------------------

    private void applySettings() {
        boolean rtl = comic && fixedStyle.rtl;
        view.zoneLayout = settings.tapZones();
        view.mirror = settings.tapMirror() ^ rtl;
        view.swapPageKeys = settings.swapPageKeys() ^ rtl;
        view.refresh.fullEvery = settings.refreshEvery();
    }

    // ---- Reader.Listener ----------------------------------------------------------------------------------------

    @Override public void onOpened(Reader r) {
        if (pendingSearchQuery != null) { String q = pendingSearchQuery; pendingSearchQuery = null; startAutoSearch(q, pendingSearchUnit); }
    }

    @Override public void onPage(Reader r, Bitmap bmp, int why, int weight) {
        searchPageShown();
        if (pendingClose != null) { overlays.pop(pendingClose, false); pendingClose = null; hideChromeNow(); }
        else if (hideChromeOnPage) hideChromeNow();
        hideChromeOnPage = false;
        boolean ghost = bottom.usedFast;
        bottom.usedFast = false;
        annot.dismiss();
        annot.applyMarks(bmp);
        updateStatus(r);
        int mode = view.refresh.forPage(why, weight);
        view.show(bmp, ghost ? Refresh.FULL : mode);
        if (why == Reader.TURN && ++turnsSinceJump > 20) clearOrigin();
        if (chromeOn) refreshChrome();
        syncQuiet = syncLanding;
        syncLanding = false;
        if (syncQuiet) return;
        noteTurn();
        scheduleSave();
    }

    /** Another Device moved this book's place (PRD story 21): go there, with Undo back to where I was. */
    private void followSync(final String deviceName) {
        if (reader == null || !reader.isOpen() || reader.position() == null) return;
        final String beforePos = reader.position();
        final float beforeFr = reader.fraction();
        final long id = bookId;
        app.worker.post(Worker.COVER, new Runnable() { @Override public void run() {
            final Book b = app.books.get(id);
            app.worker.ui.post(new Runnable() { @Override public void run() {
                if (b == null || b.position == null || reader == null || !reader.isOpen() || b.position.equals(reader.position())) return;
                syncLanding = true;
                reader.goToPosition(b.position, b.fraction);
                overlays.toast("Moved to where you are on " + deviceName, "Undo", new Runnable() { @Override public void run() {
                    reader.goToPosition(beforePos, beforeFr);   // lands as an ordinary jump: saved, and synced back
                } });
            } });
        } });
    }

    private String left, right;

    /** Status line text per Settings.statusLine; returns true if it changed. Comics have none (the image fills the screen). */
    private boolean updateStatus(Reader r) {
        int m = settings.statusLine();
        String l = null, rt = null;
        if (!comic && m != Settings.STATUS_OFF) {   // PDFs get it too, on a paper backing (see PageView); comics fill the screen
            if (m >= Settings.STATUS_CHAPTER_PAGE) l = r.chapterTitle();
            if (r.pagesExact() && r.page() >= 0) rt = (r.page() + 1) + " / " + r.pageCount();
            if (m == Settings.STATUS_CHAPTER_PAGE_TIME) { String t = clock(); rt = rt == null ? t : rt + " · " + t; }
        }
        boolean changed = !eq(l, left) || !eq(rt, right);
        left = l; right = rt;
        view.setStatus(l, rt);
        return changed;
    }

    private String clock() { return android.text.format.DateFormat.getTimeFormat(this).format(new Date()); }

    private static boolean eq(String a, String b) { return a == null ? b == null : a.equals(b); }

    @Override public void onBusy(String message) {
        view.setNotice(message);
        if (typoSheet != null) typoSheet.sheet.setTitle(message != null && message.startsWith("Laying") ? "Laying out…" : "Typography");
    }

    @Override public void onMeta(Reader r) {
        if (updateStatus(r)) view.invalidate();   // one partial refresh, only if the status line changed
        if (panel != null) panel.setToc(r.toc(), r.tocIndex());
        if (chromeOn) refreshChrome();
    }

    @Override public void onEnd(Reader r) {
        if (endShown || overlays.isOpen()) return;
        endShown = true;
        finishedFlag = true;
        if (chromeOn) hideChrome(true);
        saveProgress();
        new EndCard(this, bookTitle(), new Runnable() { @Override public void run() { finish(); } },
                new Runnable() { @Override public void run() { endShown = false; } }).show(overlays);
    }

    @Override public void onError(DocException e) { fail(e); }

    private void fail(DocException e) {
        String name = path == null ? "" : new File(path).getName();
        if (e.kind == DocException.PASSWORD) { showPassword(name, passwordTried); passwordTried = true; return; }
        failed = true;
        new KitDialog(this, "Can’t open this book")
                .setMessage("MuPDF couldn’t read ‘" + name + "’. The file may be damaged or DRM-protected.")
                .primary("OK", new Runnable() { @Override public void run() { finish(); } }).show(overlays);
    }

    private boolean passwordTried;

    /** Password needed (encrypted PDF): a dialog with a password input; Open retries, Cancel leaves. The password is never logged or stored. */
    private void showPassword(String name, boolean wrong) {
        final TextInput in = new TextInput(this, "Password");
        in.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        in.setTypeface(Ink.Typefaces.inter);   // a password field switches to monospace
        new KitDialog(this, "Password needed")
                .setMessage(wrong ? "That password didn’t work." : "‘" + name + "’ is protected by a password.")
                .setContent(in).setTopAligned(true)
                .secondary("Cancel", new Runnable() { @Override public void run() { hideIme(); finish(); } })
                .primary("Open", new Runnable() { @Override public void run() {
                    String pw = in.getText().toString();
                    hideIme();
                    reader.open(path, pw, startPos, startFr, rs0, fs0);
                } }).show(overlays);
        in.requestFocus();
        in.postDelayed(new Runnable() { @Override public void run() {
            ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(in, 0);
        } }, 150);
    }

    /**
     * Hide the soft keyboard after a dialog with an input closed. hideSoftInputFromWindow fails by then (the served view
     * is already detached), so toggle, but only if the keyboard really is up (the visible frame is shorter than the screen).
     */
    private void hideIme() {
        Rect r = new Rect();
        decor().getWindowVisibleDisplayFrame(r);
        if (r.bottom < Ink.screenH() - Ink.px(100))
            ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE)).toggleSoftInput(0, InputMethodManager.HIDE_NOT_ALWAYS);
    }

    // ---- PageView.Listener --------------------------------------------------------------------------------------

    @Override public boolean onTap(float x, float y) {
        if (chromeOn) { hideChrome(true); return true; }
        if (reader == null || !reader.isOpen()) return false;
        float pad = Ink.px(12);
        for (Doc.LinkHit k : reader.links()) {
            if (x >= k.l - pad && x <= k.r + pad && y >= k.t - pad && y <= k.b + pad) { followLink(k); return true; }
        }
        return annot.tapAt(x, y);   // E6: a tap on a highlight opens its popover
    }

    private void followLink(final Doc.LinkHit k) {
        if (k.target != null) { markOrigin(); reader.goToLink(k); return; }
        new KitDialog(this, "External link").setMessage(k.uri == null ? "" : k.uri).primary("OK", null).show(overlays);
    }

    @Override public void onTurn(int delta) { turnBy(delta); }
    @Override public void onCenterTap() { toggleChrome(); }
    @Override public void onBookmarkTap() { toggleBookmark(); }
    @Override public void onLongPress(float x, float y) { if (!comic) annot.longPress(x, y); }   // comics have no text
    @Override public void onLongPressDrag(float x, float y, boolean up) { annot.longPressDrag(x, y, up); }
    @Override public void onHandleDrag(int which, float x, float y, boolean up) { annot.handleDrag(which, x, y, up); }
    @Override public void onOverlayTap() { annot.dismiss(); }
    @Override public void onMessageTap() { finish(); }

    private void turnBy(int d) {
        if (reader == null || !reader.isOpen()) return;
        if (chromeOn) {
            hideChromeOnPage = true;   // the page that follows repaints the bars' area: one refresh instead of two
            h.postDelayed(hideFallback, 700);
        }
        reader.turn(d);
    }

    private final Runnable hideFallback = new Runnable() { @Override public void run() { if (hideChromeOnPage) { hideChromeOnPage = false; if (chromeOn) hideChrome(true); } } };

    // ---- chrome -------------------------------------------------------------------------------------------------

    private View decor() { return getWindow().getDecorView(); }

    private void toggleChrome() {
        if (reader == null || !reader.isOpen()) return;
        if (chromeOn) hideChrome(true); else showChrome();
    }

    private void showChrome() {
        final long t0 = SystemClock.elapsedRealtime();
        chromeOn = true;
        refreshChrome();
        top.setVisibility(View.VISIBLE);
        bottom.setVisibility(View.VISIBLE);
        Ink.refresh(decor(), Ink.PARTIAL, new Rect(0, 0, root.getWidth(), Ink.px(Ink.BAR_H)));
        Ink.refresh(decor(), Ink.PARTIAL, new Rect(0, root.getHeight() - Ink.px(176), root.getWidth(), root.getHeight()));
        decor().getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                decor().getViewTreeObserver().removeOnPreDrawListener(this);
                Log.i(TAG, "chrome shown: first draw " + (SystemClock.elapsedRealtime() - t0) + " ms after the tap handler");
                return true;
            }
        });
    }

    private void hideChromeNow() {
        chromeOn = false;
        top.setVisibility(View.GONE);
        bottom.setVisibility(View.GONE);
        h.removeCallbacks(hideFallback);
    }

    private void hideChrome(boolean refresh) {
        final long t0 = SystemClock.elapsedRealtime();
        hideChromeNow();
        chromeHides++;
        if (!refresh) return;
        boolean full = bottom.usedFast || chromeHides % 3 == 0;
        bottom.usedFast = false;
        if (full) Ink.refresh(decor(), Ink.FULL);
        else {
            Ink.refresh(decor(), Ink.PARTIAL, new Rect(0, 0, root.getWidth(), Ink.px(Ink.BAR_H)));
            Ink.refresh(decor(), Ink.PARTIAL, new Rect(0, root.getHeight() - Ink.px(176), root.getWidth(), root.getHeight()));
        }
        decor().getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                decor().getViewTreeObserver().removeOnPreDrawListener(this);
                Log.i(TAG, "chrome hidden: first draw " + (SystemClock.elapsedRealtime() - t0) + " ms");
                return true;
            }
        });
    }

    private String bookTitle() {
        String t = reader == null ? null : reader.title();
        if (t == null || t.trim().length() == 0) t = book != null ? book.title : null;
        if (t == null || t.trim().length() == 0) { t = new File(path).getName(); int i = t.lastIndexOf('.'); if (i > 0) t = t.substring(0, i); }
        return t.trim();
    }

    private int batteryPct() {
        try {
            Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            int lv = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), sc = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            return lv < 0 ? -1 : lv * 100 / sc;
        } catch (Throwable t) { return -1; }
    }

    /** Fill both bars from the Reader (cheap; only while the chrome is up). */
    private void refreshChrome() {
        Reader r = reader;
        String chapter = r.chapterTitle();
        top.setTexts(bookTitle(), chapter);
        int left = r.pagesLeftInChapter();
        String in = r.toc().isEmpty() ? "" : " in chapter";   // comics and PDFs without an outline have no chapters
        String pl = left < 0 ? "" : left == 0 ? (in.length() == 0 ? "Last page" : "Last page of chapter") : left == 1 ? "1 page left" + in : left + " pages left" + in;
        int total = r.pageCount(), page = r.page();
        boolean exact = r.pagesExact() && page >= 0;
        String pill = "Page " + (page >= 0 ? String.valueOf(page + 1) : "…") + " of " + (r.pagesExact() ? String.valueOf(total) : "…");
        float f = exact && total > 1 ? page / (float) (total - 1) : r.fraction();
        List<TocItem> toc = r.toc();
        float[] ticks = new float[0];
        if (exact && total > 1 && !toc.isEmpty()) {
            int n = 0;
            for (TocItem t : toc) if (t.level == 0 && t.page >= 0) n++;
            if (n > 0 && n <= 40) {
                ticks = new float[n];
                int i = 0;
                for (TocItem t : toc) if (t.level == 0 && t.page >= 0) ticks[i++] = t.page / (float) (total - 1);
            }
        }
        int idx = r.tocIndex();
        bottom.set(chapter, pl, pill, Math.round(r.fraction() * 100) + "%", clock(), batteryPct(), f, total, ticks,
                !toc.isEmpty() && idx >= 0, idx + 1 < toc.size(), originPos == null ? null : originPage > 0 ? "Back to p. " + originPage : "Back");
    }

    // ---- jumps --------------------------------------------------------------------------------------------------

    /** Remember where the reader was, before a link, contents, go-to, scrubber or chapter jump ("Back to p. n" chip). */
    private void markOrigin() {
        if (reader == null || reader.position() == null) return;
        originPos = reader.position();
        originFr = reader.fraction();
        originPage = reader.page() + 1;
        turnsSinceJump = 0;
    }

    private void clearOrigin() { originPos = null; }

    private void backToOrigin() {
        if (originPos == null) return;
        String p = originPos;
        float f = originFr;
        clearOrigin();
        reader.goToPosition(p, f);
    }

    /** Next (dir 1) or previous (dir -1) contents entry relative to entry idx / page now: previous first returns to the start of the current chapter. */
    private void jumpChapter(int dir, int idx, int pageNow) {
        List<TocItem> toc = reader.toc();
        if (toc.isEmpty()) return;
        int t;
        if (dir > 0) {
            t = idx + 1;
            while (t < toc.size() && pageNow >= 0 && toc.get(t).page == pageNow) t++;
        } else {
            t = idx >= 0 && !(pageNow >= 0 && toc.get(idx).page == pageNow) ? idx : idx - 1;
            while (t > 0 && pageNow >= 0 && toc.get(t).page == pageNow) t--;
        }
        if (t < 0 || t >= toc.size()) return;
        markOrigin();
        reader.goToToc(toc.get(t));
    }

    // ---- contents panel -----------------------------------------------------------------------------------------

    private void openContents() {
        if (panel != null) return;
        final ContentsPanel p = new ContentsPanel(this, bookTitle(), reader.toc(), reader.tocIndex(), bookmarksTab, highlightsTab, new ContentsPanel.Host() {
            @Override public void jumpToc(TocItem item) { markOrigin(); reader.goToToc(item); pendingClose = panel; }
            @Override public void jump(String position, float fraction) { markOrigin(); reader.goToPosition(position, fraction); pendingClose = panel; }
            @Override public void close() { overlays.pop(panel, true); }
            @Override public void goTo() { openGoTo(); }
        });
        panel = p;
        overlays.push(p, Gravity.TOP | Gravity.LEFT, 0, 0, Overlays.MATCH, Overlays.MATCH, false, new Runnable() { @Override public void run() { panel = null; } });
        Ink.refresh(decor(), Ink.FULL);
    }

    // ---- go to page ---------------------------------------------------------------------------------------------

    private void openGoTo() {
        if (reader == null || !reader.isOpen()) return;
        final KitDialog[] ref = new KitDialog[1];
        GoToView g = new GoToView(this, reader.pageCount(), Math.max(1, reader.page() + 1), new GoToView.OnGo() {
            @Override public void go(int page1) {
                markOrigin();
                reader.goToPage(page1 - 1);
                pendingClose = panel != null ? (View) panel : ref[0];   // closes with the jump's FULL refresh
            }
        });
        ref[0] = new KitDialog(this, "Go to page").setContent(g).closeIcon();
        ref[0].show(overlays);
    }

    // ---- more menu, details -------------------------------------------------------------------------------------

    private void openMore(View anchor) {
        new PopoverMenu(this)
                .add(R.drawable.ic_goto, "Go to page…", new Runnable() { @Override public void run() { openGoTo(); } })
                .add(R.drawable.ic_info, "Book details", new Runnable() { @Override public void run() { openDetails(); } })
                .add(R.drawable.ic_export, "Export highlights", new Runnable() { @Override public void run() { annot.export(); } })
                .add(R.drawable.ic_refresh, "Clean screen", new Runnable() { @Override public void run() { Ink.refresh(decor(), Ink.FULL); } })
                .add(R.drawable.ic_settings, "Settings", new Runnable() { @Override public void run() { openSettings(); } })
                .showBelow(overlays, anchor);
    }

    private void openSettings() {
        try {
            startActivity(new Intent().setClassName(this, "app.quire.eink.ui.settings.SettingsActivity"));
            overridePendingTransition(0, 0);
        } catch (ActivityNotFoundException e) { overlays.toast("Settings are not available yet."); }
    }

    private void openDetails() {
        if (book != null) { BookSheet.details(this, overlays, book); return; }
        File f = new File(path);
        String author = reader.author();
        if (author == null || author.trim().length() == 0) author = book != null ? book.author : null;
        String ext = path.substring(path.lastIndexOf('.') + 1).toUpperCase();
        long len = f.length();
        String size = len >= 1 << 20 ? String.format("%.1f MB", len / 1048576.0) : Math.max(1, len / 1024) + " KB";
        String msg = bookTitle() + "\n" + (author == null || author.trim().length() == 0 ? "Unknown author" : author.trim())
                + "\n" + ext + " · " + size + "\n" + path;
        new KitDialog(this, "Book details").setMessage(msg).primary("Close", null).show(overlays);
    }

    // ---- light --------------------------------------------------------------------------------------------------

    private void openLight() {
        if (overlays.isOpen()) return;
        if (chromeOn) hideChrome(true);   // the page stays visible to judge the light by
        new app.quire.eink.ui.reader.LightSheet(this).sheet.show(overlays);
    }

    // ---- typography ---------------------------------------------------------------------------------------------

    private void openTypography() {
        if (reader == null || !reader.isOpen() || overlays.isOpen()) return;
        if (!reader.isReflowable()) { openViewSheet(); return; }
        if (chromeOn) hideChrome(true);   // the top of the page stays visible as the live preview
        typoChanged = false;
        final TypographySheet ts = new TypographySheet(this, typo, typoBookOnly, new TypographySheet.Callback() {
            @Override public void onChange(Typography t, boolean bookOnly, boolean scopeChanged) { applyTypography(t, bookOnly, scopeChanged); }
        });
        typoSheet = ts;
        ts.sheet.setOnClose(new Runnable() { @Override public void run() {
            typoSheet = null;
            if (typoChanged) Ink.refresh(decor(), Ink.FULL);   // the page under the sheet changed
        } });
        ts.sheet.show(overlays);
    }

    private void applyTypography(Typography t, boolean bookOnly, boolean scopeChanged) {
        typo = t; typoBookOnly = bookOnly;
        if (!scopeChanged) { typoChanged = true; reader.setReflowStyle(BookPrefs.toStyle(t)); }
        final long id = bookId;
        final String json = bookOnly ? t.toJson() : null;
        if (!bookOnly) settings.setTypography(t);
        if (id > 0) app.worker.post(Worker.COVER, new Runnable() { @Override public void run() { app.books.setBookTypography(id, json); } });
    }

    private void openViewSheet() {
        if (chromeOn) hideChrome(true);
        typoChanged = false;
        ViewSheet vs = new ViewSheet(this, fixedStyle, comic, new ViewSheet.Callback() {
            @Override public void onChange(FixedStyle s) {
                typoChanged = true;
                fixedStyle = s;
                applySettings();
                reader.setFixedStyle(s);
                final long id = bookId;
                final String json = BookPrefs.toJson(s);
                if (id > 0) app.worker.post(Worker.COVER, new Runnable() { @Override public void run() { app.books.setBookTypography(id, json); } });
            }
        });
        vs.sheet.setOnClose(new Runnable() { @Override public void run() { if (typoChanged) Ink.refresh(decor(), Ink.FULL); } });
        vs.sheet.show(overlays);
    }

    // ---- keys / lifecycle ---------------------------------------------------------------------------------------

    @Override public boolean onKeyDown(int keyCode, KeyEvent e) {
        int d = Keys.pageDelta(keyCode, view.swapPageKeys);
        if (d == 0) return super.onKeyDown(keyCode, e);
        if ((keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) && !settings.volumeKeysTurnPages()) return super.onKeyDown(keyCode, e);
        if (overlays.isOpen()) { if (panel != null) panel.onKey(keyCode, e); else if (searchPanel != null) searchPanel.pager().onKey(keyCode, e); return true; }
        if (reader == null || !reader.isOpen()) return true;
        if (e.getRepeatCount() == 0) {
            longKeyFired = false;
            keyDownDir = d; keyDownToc = reader.tocIndex(); keyDownPage = reader.page();
            if (settings.longPressChapterSkip()) h.postDelayed(longKey, LONG_KEY_MS);
            turnBy(d);
        }
        return true;
    }

    @Override public boolean onKeyUp(int keyCode, KeyEvent e) {
        if (Keys.pageDelta(keyCode) != 0) { h.removeCallbacks(longKey); return true; }
        return super.onKeyUp(keyCode, e);
    }

    /** Held page key (800 ms): chapter jump measured from where the key went down (the key's own turn already happened). */
    private final Runnable longKey = new Runnable() { @Override public void run() {
        if (reader == null || overlays.isOpen()) return;
        longKeyFired = true;
        jumpChapter(keyDownDir, keyDownToc, keyDownPage);
    } };

    @Override public void onBackPressed() {
        if (failed) { finish(); return; }
        if (annot.noteOpen() && !annot.discardOpen()) { annot.back(); return; }
        if (overlays.back()) return;
        if (annot.dismiss()) return;
        if (chromeOn) { hideChrome(true); return; }
        if (searchBarOn()) { closeSearchBar(); return; }
        finish();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        lastTurnAt = SystemClock.elapsedRealtime();
        applySettings();
        if (reader != null && reader.isOpen() && updateStatus(reader)) view.invalidate();
    }

    @Override protected void onPause() {
        super.onPause();
        if (resumed && lastTurnAt != 0) secs += (int) (Math.min(SystemClock.elapsedRealtime() - lastTurnAt, READ_CAP_MS) / 1000);
        resumed = false;
        lastTurnAt = 0;
        h.removeCallbacks(saveRun);
        saveProgress();
        final long id = bookId;
        if (id > 0) app.worker.post(Worker.COVER, new Runnable() { @Override public void run() { app.sync.bookClosed(id); } });   // after the save above (D12)
    }

    // ---- progress -----------------------------------------------------------------------------------------------

    /** Reading time counts only while resumed, and a turn happened within the last two minutes. */
    private void noteTurn() {
        long now = SystemClock.elapsedRealtime();
        if (resumed && lastTurnAt != 0) secs += (int) (Math.min(now - lastTurnAt, READ_CAP_MS) / 1000);
        lastTurnAt = now;
    }

    private final Runnable saveRun = new Runnable() { @Override public void run() { saveProgress(); } };

    private void scheduleSave() {
        h.removeCallbacks(saveRun);
        h.postDelayed(saveRun, SAVE_MS);
    }

    private void saveProgress() {
        if (bookId <= 0 || reader == null || !reader.isOpen() || reader.position() == null || syncQuiet) return;
        final String pos = reader.position();
        final float fr = reader.fraction();
        if (finishedFlag && fr < 0.9f) finishedFlag = false;
        final boolean fin = finishedFlag;
        final int s = secs;
        secs = 0;
        final long id = bookId;
        Log.i(TAG, "save progress " + pos + " " + fr + " fin=" + fin + " secs=" + s);
        app.worker.post(Worker.COVER, new Runnable() { @Override public void run() { app.books.setProgress(id, pos, fr, fin, s); } });
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (reader != null && reader.position() != null) { out.putString("position", reader.position()); out.putFloat("fraction", reader.fraction()); }
    }

    @Override public void finish() {
        if (reader != null && reader.position() != null && !failed) {
            Intent r = new Intent();
            r.putExtra("position", reader.position());
            r.putExtra("fraction", reader.fraction());
            r.putExtra("page", reader.page());
            r.putExtra("pageCount", reader.pageCount());
            setResult(RESULT_OK, r);
            Log.i(TAG, "result position=" + reader.position() + " fraction=" + reader.fraction() + " page=" + reader.page());
        }
        super.finish();
        overridePendingTransition(0, 0);
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        h.removeCallbacksAndMessages(null);
        app.sync.removeListener(syncListener);
        app.worker.readerOpen = false;
        if (reader != null) reader.close();
    }
}
