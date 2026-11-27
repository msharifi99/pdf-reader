package app.quire.eink.ui.settings;

import app.quire.eink.BuildConfig;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.List;

import app.quire.eink.QuireApp;
import app.quire.eink.annot.AnnotExport;
import app.quire.eink.R;
import app.quire.eink.core.LibQuery;
import app.quire.eink.core.Scanner;
import app.quire.eink.core.Settings;
import app.quire.eink.core.Worker;
import app.quire.eink.ui.common.Bg;
import app.quire.eink.ui.common.Column;
import app.quire.eink.sync.SyncEngine;
import app.quire.eink.ui.common.Dialogs;
import app.quire.eink.ui.common.Fmt;
import app.quire.eink.ui.kit.Button;
import app.quire.eink.ui.kit.Ctl;
import app.quire.eink.ui.kit.IconButton;
import app.quire.eink.ui.kit.Icons;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.InkSwitch;
import app.quire.eink.ui.kit.KitActivity;
import app.quire.eink.ui.kit.Label;
import app.quire.eink.ui.kit.ListRow;
import app.quire.eink.ui.kit.Pager;
import app.quire.eink.ui.kit.PagerFooter;
import app.quire.eink.ui.kit.Segmented;
import app.quire.eink.ui.kit.Stepper;
import app.quire.eink.ui.kit.TopBar;

/**
 * Settings (DESIGN 4.12). Two pages of rows (paged with the page keys), plus sub-screens: tap zones, status line,
 * book folders and licenses. BACK on a sub-screen returns to the rows. Everything reads and writes core/Settings.
 * Extra "section": reading | library | data (page 1), about (page 2) or sync (page 3, Quire Sync) opens on that page.
 */
public class SettingsActivity extends KitActivity {
    private static final int[] REFRESH = {0, 1, 2, 3, 4, 5, 6, 8, 10, 15, 20};
    private static final int MAIN = 0, TAP = 1, STATUS = 2, FOLDERS = 3, LICENSES = 4, HIDDEN = 5, REQ_FOLDER = 1;

    private QuireApp app;
    private Settings st;
    private FrameLayout root;
    private int screen = MAIN, mainPage;
    private Pager pager;
    private boolean foldersChanged;
    private List<String> folders;
    private ListRow rescanRow, cacheRow, removedRow;
    private int hiddenCount = -1;
    private final java.util.ArrayList<Object[]> hidden = new java.util.ArrayList<>();   // {Long id, String title, String author}
    private Button scanBtn;
    private ListRow exportRow;
    private int bookCount = -1;

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s);
        app = QuireApp.get();
        st = app.settings;
        root = new FrameLayout(this);
        root.setBackgroundColor(Ink.PAPER);
        setContentView(root);
        String sec = getIntent().getStringExtra("section");
        if (!BuildConfig.DEBUG && !"sync".equals(sec)) sec = null;   // the library's sync badge opens Settings › Sync
        mainPage = "about".equals(sec) ? 1 : "sync".equals(sec) ? 2 : 0;
        app.sync.addListener(syncListener);
        showMain(false);
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        app.sync.removeListener(syncListener);
    }

    @Override protected boolean onBack() {
        if (screen == MAIN) return false;
        backToMain();
        return true;
    }

    private void backToMain() {
        if (screen == FOLDERS && foldersChanged) {
            foldersChanged = false;
            app.scanner.scan(null);   // the book list follows the folders
        }
        showMain(true);
    }

    private void show(int scr, View content, Pager keys) {
        screen = scr;
        root.removeAllViews();
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));
        keyPager = keys;
        pager = keys;
        Ink.refresh(root, Ink.FULL);   // screen change
    }

    // ---- row helpers ----

    private ListRow row(Column c, String title, String sub, int gap) {
        ListRow r = new ListRow(this, title);
        if (sub != null) r.setSubtitle(sub);
        c.add(r, gap, 0, -1);
        return r;
    }

    private void label(Column c, String s, int gap) { c.add(new Label(this, s, Ink.T_BADGE), gap, Ink.GUTTER, -2); }

    private static View sized(View v, int w, int h) { v.setLayoutParams(new ViewGroup.LayoutParams(Ink.px(w), Ink.px(h))); return v; }

    private TopBar topBar(String title, View.OnClickListener back) {
        TopBar b = new TopBar(this, title);
        b.setNav(R.drawable.ic_back, back);
        return b;
    }

    private final View.OnClickListener finishClick = new View.OnClickListener() { @Override public void onClick(View v) { finish(); } };
    private final View.OnClickListener backClick = new View.OnClickListener() { @Override public void onClick(View v) { backToMain(); } };

    // ---- main: two pages ----

    private void showMain(boolean fromSub) {
        final View p0 = page1(), p1 = page2(), p2 = page3();
        final View[] pages = {p0, p1, p2};
        Pager pg = new Pager(this);
        pg.fullEvery = 5;
        pg.setBinder(new Pager.Binder() {
            @Override public View create(Context c) { return new FrameLayout(c); }
            @Override public void bind(View slot, int i) {
                FrameLayout f = (FrameLayout) slot;
                f.removeAllViews();
                f.addView(pages[i], new FrameLayout.LayoutParams(-1, -1));
            }
        });
        pg.setGrid(1, 1, 0, 964, -1, 964);
        pg.setCount(3);
        FrameLayout f = new FrameLayout(this);
        f.addView(pg, new FrameLayout.LayoutParams(-1, Ink.px(964)));
        PagerFooter ft = new PagerFooter(this);
        f.addView(ft, new FrameLayout.LayoutParams(-1, Ink.px(Ink.FOOTER_H), Gravity.BOTTOM));
        pg.setFooter(ft);
        pg.setPage(mainPage, false);
        final Pager fp = pg;
        pg.setOnPage(new Runnable() { @Override public void run() { mainPage = fp.page(); } });
        show(MAIN, f, pg);
        loadCounts();
    }

    private View page1() {
        Column c = new Column(this);
        c.add(topBar("Settings", finishClick), 0);
        label(c, "Reading", 13);

        final int[] idx = {nearest(st.refreshEvery())};
        final Stepper[] ref = new Stepper[1];
        ref[0] = new Stepper(this, refreshLabel(REFRESH[idx[0]]), new Stepper.OnStep() {
            @Override public void onStep(int dir) {
                idx[0] = Math.max(0, Math.min(REFRESH.length - 1, idx[0] + dir));
                st.setRefreshEvery(REFRESH[idx[0]]);
                ref[0].setValue(refreshLabel(REFRESH[idx[0]]));
                ref[0].setLimits(idx[0] > 0, idx[0] < REFRESH.length - 1);
            }
        });
        ref[0].setLimits(idx[0] > 0, idx[0] < REFRESH.length - 1);
        final Stepper real = ref[0];
        row(c, "Full refresh every", "Clears ghosting. Lower is cleaner, slower.", 8).setTrailing(sized(real, 216, 56));

        ListRow tap = row(c, "Tap zones", tapSubtitle(), 4);
        tap.setTrailing(sized(new MiniZones(this, st), 86, 56));
        tap.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showTap(); } });

        final ListRow swap = row(c, "Swap page-turn keys", st.swapPageKeys() ? "Top key goes back" : "Top key goes forward", 4);
        swap.setSwitch(st.swapPageKeys(), new InkSwitch.OnChange() {
            @Override public void onChange(boolean on) { st.setSwapPageKeys(on); swap.setSubtitle(on ? "Top key goes back" : "Top key goes forward"); }
        });
        row(c, "Volume keys turn pages", null, 4).setSwitch(st.volumeKeysTurnPages(), new InkSwitch.OnChange() {
            @Override public void onChange(boolean on) { st.setVolumeKeysTurnPages(on); }
        });
        row(c, "Status line", statusName(st.statusLine()), 4).setChevron(true)
                .setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showStatus(); } });

        label(c, "Library", 28);
        row(c, "Book folders", folderSummary(), 8).setChevron(true)
                .setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showFolders(); } });
        rescanRow = row(c, "Rescan library", rescanText(), 4);
        scanBtn = Button.secondary(this, app.scanner.isScanning() ? "Scanning…" : "Scan now", new View.OnClickListener() {
            @Override public void onClick(View v) { scanNow(); }
        });
        rescanRow.setTrailing(scanBtn);
        row(c, "Show “Continue reading”", null, 4).setSwitch(st.showContinueReading(), new InkSwitch.OnChange() {
            @Override public void onChange(boolean on) { st.setShowContinueReading(on); }
        });

        label(c, "Data", 28);
        exportRow = row(c, "Export highlights & notes", "Counting…", 8);
        exportRow.setChevron(true);
        exportRow.setEnabled(false);
        exportRow.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { exportAll(); } });
        loadExportCount();
        return c;
    }

    // ---- search index (E7) ----

    private ListRow indexRow;

    /** "Search index: 12 of 34 books" (counted off the UI thread; refreshed when the page opens and after Rebuild, never on a timer). */
    private void updateIndexRow() {
        Bg.post(new Runnable() { @Override public void run() {
            final int[] st = app.indexer.status();
            app.worker.ui.post(new Runnable() { @Override public void run() {
                if (indexRow != null) indexRow.setSubtitle("Search index: " + st[0] + " of " + st[1] + (st[1] == 1 ? " book" : " books"));
            } });
        } });
    }

    /** E6: Export highlights & notes: the row shows how many highlights in how many books; a tap writes one .md per book. */
    private void loadExportCount() {
        Bg.post(new Runnable() { @Override public void run() {
            long hl = 0; int books = 0;
            try { for (long[] b : new app.quire.eink.core.Annotations(app.db).booksWithHighlights()) { books++; hl += b[1]; } } catch (Throwable ignored) {}
            final long fh = hl; final int fb = books;
            app.worker.ui.post(new Runnable() { @Override public void run() {
                if (exportRow == null) return;
                exportRow.setSubtitle(fh == 0 ? "Available after you highlight" : fh + (fh == 1 ? " highlight" : " highlights") + " in " + fb + (fb == 1 ? " book" : " books") + " · " + AnnotExport.SHOWN_DIR);
                exportRow.setEnabled(fh > 0);
            } });
        } });
    }

    private void exportAll() {
        Bg.post(new Runnable() { @Override public void run() {
            String msg;
            try { int n = AnnotExport.exportAll(app); msg = n == 0 ? "Nothing to export yet" : "Saved " + n + (n == 1 ? " file" : " files") + " to " + AnnotExport.SHOWN_DIR; }
            catch (Throwable t) { msg = "Export failed"; }
            final String m = msg;
            app.worker.ui.post(new Runnable() { @Override public void run() { overlays.toast(m); } });
        } });
    }

    private View page2() {
        Column c = new Column(this);
        c.add(topBar("Settings", finishClick), 0);
        label(c, "Library", 13);
        removedRow = row(c, "Removed books", hiddenText(), 8);
        removedRow.setChevron(true);
        removedRow.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showHidden(); } });
        label(c, "Data", 28);
        cacheRow = row(c, "Cover cache", cacheText(), 8);
        cacheRow.setTrailing(Button.secondary(this, "Clear", new View.OnClickListener() {
            @Override public void onClick(View v) { app.covers.clearCache(); cacheRow.setSubtitle("Cleared. Covers are rebuilt as needed."); }
        }));
        // E7 hook: wire to the search indexer (index_state) and show "N of M books indexed".
        final ListRow rb = row(c, "Rebuild search index", "Counting…", 4);
        rb.setTrailing(Button.secondary(this, "Rebuild", new View.OnClickListener() {
            @Override public void onClick(View v) {
                rb.setSubtitle("Rebuilding…");
                Bg.post(new Runnable() { @Override public void run() { app.indexer.rebuild(); updateIndexRow(); } });
            }
        }));
        indexRow = rb;
        updateIndexRow();

        label(c, "Reading", 36);
        row(c, "Long-press page key skips chapter", null, 8).setSwitch(st.longPressChapterSkip(), new InkSwitch.OnChange() {
            @Override public void onChange(boolean on) { st.setLongPressChapterSkip(on); }
        });
        row(c, "Comics: reading direction", null, 4);
        Segmented dir = Segmented.text(this, "Left to right", "Right to left");
        dir.setSelectedIndex(st.comicsRtl() ? 1 : 0);
        dir.setOnSelect(new Segmented.OnSelect() { @Override public void onSelect(int i) { st.setComicsRtl(i == 1); } });
        dir.setLayoutParams(new ViewGroup.LayoutParams(Ink.px(694), Ink.px(56)));
        c.add(dir, 0, 32, 694);

        label(c, "About", 36);
        row(c, "Quire for e-ink", versionText(), 8);
        row(c, "Licenses", null, 4).setChevron(true)
                .setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showLicenses(); } });
        return c;
    }

    // ---- Quire Sync (page 3) ----

    private static final int[] LIMITS_MB = {0, 1024, 2048, 4096, 8192, 16384};
    private ListRow syncRow;
    private Button syncBtn;
    private boolean wasPaired;
    private final SyncEngine.Listener syncListener = new SyncEngine.Listener() {
        @Override public void onStatus(SyncEngine.Status s) {
            if (screen != MAIN) return;
            if (s.paired() != wasPaired) { showMain(true); return; }   // paired or unpaired: other rows
            if (syncRow == null) return;
            syncRow.setSubtitle(syncText(s));
            syncBtn.setLabel(SyncEngine.SYNCING.equals(s.state) ? "Syncing…" : "Sync now");
        }
    };

    private static String syncText(SyncEngine.Status s) {
        String when = s.lastSync == 0 ? "not synced yet" : "synced " + Fmt.ago(s.lastSync);
        String pending = s.pending > 0 ? " · " + s.pending + (s.pending == 1 ? " change" : " changes") + " to send" : "";
        switch (s.state) {
            case "syncing": return "Syncing…" + pending;
            case "offline": return "Offline · " + when + pending;
            case "revoked": return s.message;
            case "error": return "Couldn’t sync: " + s.message;
            default: return "Up to date · " + when + pending;
        }
    }

    private static String limitLabel(int mb) { return mb == 0 ? "No limit" : mb / 1024 + " GB"; }

    private View page3() {
        Column c = new Column(this);
        c.add(topBar("Settings", finishClick), 0);
        label(c, "Quire Sync", 13);
        final SyncEngine.Status s = app.sync.status();
        wasPaired = s.paired();
        syncRow = null;
        if (!s.paired()) {
            row(c, "Pair with your Quire Server", "On the server’s web page choose Pair a Device, then enter the code here.", 8)
                    .setChevron(true).setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { pairDialog(null); } });
            return c;
        }
        syncRow = row(c, s.deviceName == null ? "This Device" : s.deviceName, syncText(s), 8);
        syncBtn = Button.secondary(this, "Sync now", new View.OnClickListener() { @Override public void onClick(View v) { app.sync.syncNow(); } });
        syncRow.setTrailing(syncBtn);
        row(c, "Server", s.serverUrl + (s.lanUrl != null ? " · at home " + s.lanUrl : ""), 4);

        label(c, "Downloads", 28);
        row(c, "Books I’m reading on another Device", "Download a book as soon as you read it somewhere else", 8).setSwitch(st.syncReadElsewhere(), new InkSwitch.OnChange() {
            @Override public void onChange(boolean on) { st.setSyncReadElsewhere(on); }
        });
        row(c, "Download every book", "A copy of the whole Remote Library on this Device", 4).setSwitch(st.syncDownloadEverything(), new InkSwitch.OnChange() {
            @Override public void onChange(boolean on) { st.setSyncDownloadEverything(on); if (on) app.sync.syncNow(); }
        });
        final int[] idx = {0};
        for (int i = 0; i < LIMITS_MB.length; i++) if (LIMITS_MB[i] == st.syncStorageLimitMb()) idx[0] = i;
        final Stepper[] lim = new Stepper[1];
        lim[0] = new Stepper(this, limitLabel(LIMITS_MB[idx[0]]), new Stepper.OnStep() {
            @Override public void onStep(int dir) {
                idx[0] = Math.max(0, Math.min(LIMITS_MB.length - 1, idx[0] + dir));
                st.setSyncStorageLimitMb(LIMITS_MB[idx[0]]);
                lim[0].setValue(limitLabel(LIMITS_MB[idx[0]]));
                lim[0].setLimits(idx[0] > 0, idx[0] < LIMITS_MB.length - 1);
            }
        });
        lim[0].setLimits(idx[0] > 0, idx[0] < LIMITS_MB.length - 1);
        row(c, "Storage limit", "Past it, the Downloads opened longest ago are removed. Kept books never are.", 4).setTrailing(sized(lim[0], 216, 56));

        label(c, "Device", 28);
        row(c, "Unpair", "Books whose file is here stay, with their highlights. Books only in the cloud disappear from this Device.", 8)
                .setChevron(true).setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        Dialogs.confirm(SettingsActivity.this, "Unpair this Device?", "Everything stays on your Quire Server; pair again to get it back.", "Unpair", new Runnable() {
                            @Override public void run() { app.sync.unpair(null); }
                        });
                    }
                });
        return c;
    }

    private void pairDialog(String[] last) {
        String[] init = last != null ? last : new String[]{"", "", "", "Fidibook"};
        Dialogs.input(this, "Pair with a Quire Server", new String[]{"Server address", "Address at home (optional)", "Pairing code", "Name this Device"}, init, "Pair",
                new Dialogs.OnText() {
                    @Override public void onText(final String[] v) {
                        overlays.toast("Pairing…");
                        app.sync.pair(v[0], v[1], v[2], v[3], new SyncEngine.Done() {
                            @Override public void done(String error) {
                                if (error == null) { overlays.toast("Paired. Syncing your library…"); return; }
                                v[2] = "";
                                Dialogs.message(SettingsActivity.this, "Couldn’t pair", error);
                            }
                        });
                    }
                });
    }

    // ---- texts ----

    private static int nearest(int v) {
        int best = 0;
        for (int i = 0; i < REFRESH.length; i++) if (Math.abs(REFRESH[i] - v) < Math.abs(REFRESH[best] - v)) best = i;
        return best;
    }

    private static String refreshLabel(int v) { return v == 0 ? "Off" : v == 1 ? "1 page" : v + " pages"; }

    private String tapSubtitle() {
        String s = st.tapZones() == Settings.TAP_HALVES ? "Left half goes back, right half forward"
                : st.tapZones() == Settings.TAP_TOP_BOTTOM ? "Top half goes back, bottom half forward"
                : "Left third goes back, the rest forward";
        return st.tapMirror() && st.tapZones() != Settings.TAP_TOP_BOTTOM ? s + " (mirrored)" : s;
    }

    private static String statusName(int v) {
        return v == Settings.STATUS_OFF ? "Off" : v == Settings.STATUS_PAGE ? "Page" : v == Settings.STATUS_CHAPTER_PAGE ? "Chapter · page" : "Chapter · page · time";
    }

    /** "/mnt/sdcard/Books" shows as "/sdcard/Books": the short name people know (same folder). */
    private static String shortPath(String d) { return d.startsWith("/mnt/sdcard") ? d.substring(4) : d; }

    private String folderSummary() {
        StringBuilder b = new StringBuilder();
        for (String f : st.scanFolders()) {
            if (b.length() > 0) b.append(" · ");
            String d = f.endsWith(":flat") ? f.substring(0, f.length() - 5) : f;
            b.append(shortPath(d));
        }
        return b.length() == 0 ? "None" : b.toString();
    }

    private String rescanText() {
        String when = app.scanner.scannedAt() == 0 ? "not scanned yet" : "scanned " + Fmt.ago(app.scanner.scannedAt());
        return (bookCount < 0 ? "" : bookCount + " books · ") + when;
    }

    private String cacheText() { long b = app.covers.cacheBytes(); return b == 0 ? "Empty" : Fmt.size(b); }

    private String versionText() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return "Version " + pi.versionName + " (build " + pi.versionCode + ")";
        } catch (Exception e) { return "Version unknown"; }
    }

    private String hiddenText() { return hiddenCount < 0 ? "Hidden with “Remove from library”" : hiddenCount == 0 ? "None" : hiddenCount + " hidden, tap to restore"; }

    private void loadHidden(final boolean show) {
        Bg.post(new Runnable() {
            @Override public void run() {
                final java.util.ArrayList<Object[]> l = new java.util.ArrayList<>();
                android.database.Cursor c = app.db.getWritableDatabase().rawQuery("SELECT id,title,author FROM books WHERE hidden=1 ORDER BY title COLLATE LOCALIZED", null);
                try { while (c.moveToNext()) l.add(new Object[]{c.getLong(0), c.getString(1), c.getString(2)}); } finally { c.close(); }
                app.worker.ui.post(new Runnable() {
                    @Override public void run() {
                        hidden.clear(); hidden.addAll(l); hiddenCount = l.size();
                        if (show) buildHidden();
                        else if (screen == MAIN && removedRow != null) removedRow.setSubtitle(hiddenText());
                    }
                });
            }
        });
    }

    private void showHidden() { loadHidden(true); }

    /** Removed books (hidden with "Remove from library"): each row has a Restore button. */
    private void buildHidden() {
        FrameLayout f = new FrameLayout(this);
        final Pager pg = new Pager(this);
        pg.fullEvery = 5;
        pg.setBinder(new Pager.Binder() {
            @Override public View create(Context c) {
                final ListRow r = new ListRow(c, "");
                Button b = Button.secondary(c, "Restore", new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        final int i = (Integer) r.getTag();
                        final long id = (Long) hidden.get(i)[0];
                        hidden.remove(i);
                        hiddenCount = hidden.size();
                        Bg.post(new Runnable() { @Override public void run() { app.books.setHidden(id, false); } });
                        pg.setCount(hidden.size());
                        Ink.refresh(root, Ink.PARTIAL);
                    }
                });
                r.setTrailing(b);
                return r;
            }
            @Override public void bind(View slot, int i) {
                ListRow r = (ListRow) slot;
                r.setTag(i);
                r.setTitle((String) hidden.get(i)[1]).setSubtitle((String) hidden.get(i)[2]);
            }
        });
        pg.setGrid(1, 10, 0, 80, -1, 80);
        pg.setPadding(0, Ink.px(96), 0, 0);
        pg.setCount(hidden.size());
        f.addView(pg, new FrameLayout.LayoutParams(-1, -1));
        PagerFooter ft = new PagerFooter(this);
        f.addView(ft, new FrameLayout.LayoutParams(-1, Ink.px(Ink.FOOTER_H), Gravity.BOTTOM));
        pg.setFooter(ft);
        f.addView(topBar("Removed books", backClick), new FrameLayout.LayoutParams(-1, Ink.px(Ink.BAR_H)));
        if (hidden.isEmpty()) {
            // the same empty state as Bookmarks and Highlights: Literata headline, ink-2 line under it
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -1);
            lp.topMargin = Ink.px(Ink.BAR_H); lp.bottomMargin = Ink.px(Ink.FOOTER_H);
            f.addView(new app.quire.eink.ui.reader.ContentsPanel.EmptyBody(this, "No removed books", "Books you remove from the library appear here."), lp);
        }
        show(HIDDEN, f, pg);
    }

    private void loadCounts() {
        loadHidden(false);
        Bg.post(new Runnable() {
            @Override public void run() {
                final int n = app.books.count(new LibQuery());
                app.worker.ui.post(new Runnable() {
                    @Override public void run() {
                        bookCount = n;
                        if (screen == MAIN && rescanRow != null) rescanRow.setSubtitle(rescanText());
                    }
                });
            }
        });
    }

    private void scanNow() {
        scanBtn.setLabel("Scanning…");
        app.scanner.scan(new Scanner.Callback() {
            @Override public void onScanDone(Scanner.Result r) {
                if (screen != MAIN || scanBtn == null) return;
                scanBtn.setLabel("Scan now");
                loadCounts();
                rescanRow.setSubtitle(rescanText());
            }
        });
    }

    // ---- tap zones ----

    private void showTap() {
        Column c = new Column(this);
        c.add(topBar("Tap zones", backClick), 0);
        final ZonePicker zp = new ZonePicker(this, st);
        zp.setLayoutParams(new ViewGroup.LayoutParams(-1, Ink.px(340)));
        c.add(zp, 24);
        row(c, "Mirror for left hand", "Swaps left and right", 16).setSwitch(st.tapMirror(), new InkSwitch.OnChange() {
            @Override public void onChange(boolean on) { st.setTapMirror(on); Ink.refresh(zp, Ink.PARTIAL); }
        });
        show(TAP, c, null);
    }

    // ---- status line ----

    private void showStatus() {
        Column c = new Column(this);
        c.add(topBar("Status line", backClick), 0);
        String[] names = {"Off", "Page", "Chapter · page", "Chapter · page · time"};
        String[] ex = {"Nothing at the bottom of the page", "12 / 612", "Moby-Dick     12 / 612", "Moby-Dick     12 / 612 · 14:32"};
        final ListRow[] rows = new ListRow[names.length];
        for (int i = 0; i < names.length; i++) {
            final int v = i;
            rows[i] = row(c, names[i], ex[i], i == 0 ? 16 : 0);
            rows[i].setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View x) {
                    st.setStatusLine(v);
                    for (int k = 0; k < rows.length; k++) rows[k].setCurrent(k == v).setCheck(k == v);
                    Ink.refresh(root, Ink.PARTIAL);
                }
            });
            rows[i].setCurrent(i == st.statusLine()).setCheck(i == st.statusLine());
        }
        show(STATUS, c, null);
    }

    // ---- folders ----

    private void showFolders() {
        folders = st.scanFolders();
        FrameLayout f = new FrameLayout(this);
        final Pager pg = new Pager(this);
        pg.fullEvery = 5;
        pg.setBinder(new Pager.Binder() {
            @Override public View create(Context c) {
                final ListRow r = new ListRow(c, "");
                IconButton rm = new IconButton(c, R.drawable.ic_close, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        int i = (Integer) r.getTag();
                        if (i >= folders.size()) return;
                        java.util.Set<String> send = st.sendFolders();
                        if (send.remove(folders.remove(i))) st.setSendFolders(send);
                        st.setScanFolders(folders);
                        foldersChanged = true;
                        pager.setCount(folders.size() + 1);
                        Ink.refresh(pager, Ink.PARTIAL);
                    }
                });
                rm.setLayoutParams(new ViewGroup.LayoutParams(Ink.px(68), Ink.px(68)));
                r.setTrailing(rm);
                return r;
            }
            @Override public void bind(View slot, int i) {
                ListRow r = (ListRow) slot;
                r.setTag(i);
                View rm = ((ViewGroup) r).getChildAt(0);
                if (i < folders.size()) {
                    final String e = folders.get(i);
                    boolean flat = e.endsWith(":flat");
                    String sub = flat ? "This folder only" : "Includes subfolders";
                    r.setIcon(R.drawable.ic_folder).setTitle(shortPath(flat ? e.substring(0, e.length() - 5) : e));
                    if (app.sync.status().paired()) {
                        // Sync story 7: tap to send every book here to the Remote Library.
                        final boolean send = st.sendFolders().contains(e);
                        r.setSubtitle(sub + (send ? " · Sends its books to the Remote Library" : " · Tap to send its books to the Remote Library"));
                        r.setOnClickListener(new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                java.util.Set<String> s = st.sendFolders();
                                if (send) s.remove(e); else s.add(e);
                                st.setSendFolders(s);
                                if (!send) app.sync.syncNow();
                                pager.setCount(folders.size() + 1);
                                Ink.refresh(pager, Ink.PARTIAL);
                            }
                        });
                    } else {
                        r.setSubtitle(sub);
                        r.setOnClickListener(null);
                    }
                    rm.setVisibility(View.VISIBLE);
                } else {
                    r.setIcon(R.drawable.ic_plus).setTitle("Add folder…").setSubtitle(null);
                    r.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { addFolder(); } });
                    rm.setVisibility(View.INVISIBLE);
                }
            }
        });
        pg.setGrid(1, 10, 0, 80, -1, 80);
        pg.setPadding(0, Ink.px(96), 0, 0);
        pg.setCount(folders.size() + 1);
        f.addView(pg, new FrameLayout.LayoutParams(-1, -1));
        PagerFooter ft = new PagerFooter(this);
        f.addView(ft, new FrameLayout.LayoutParams(-1, Ink.px(Ink.FOOTER_H), Gravity.BOTTOM));
        pg.setFooter(ft);
        f.addView(topBar("Book folders", backClick), new FrameLayout.LayoutParams(-1, Ink.px(Ink.BAR_H)));
        show(FOLDERS, f, pg);
    }

    private void addFolder() {
        Intent i = new Intent();
        i.setClassName(this, "app.quire.eink.ui.settings.FolderBrowserActivity");
        i.putExtra("mode", "folder");
        startActivityForResult(i, REQ_FOLDER);
        overridePendingTransition(0, 0);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        String p = res == RESULT_OK && data != null ? data.getStringExtra("path") : null;
        if (req == REQ_FOLDER && p != null && screen == FOLDERS && !folders.contains(p)) {
            folders.add(p);
            st.setScanFolders(folders);
            foldersChanged = true;
            pager.setCount(folders.size() + 1);
        }
        if (screen == FOLDERS) Ink.refresh(root, Ink.FULL);
    }

    // ---- licenses ----

    private void showLicenses() {
        FrameLayout f = new FrameLayout(this);
        final TextPaint tp = new TextPaint(Ink.paint(this, Ink.T_META));
        tp.setColor(Ink.INK);
        final StaticLayout lay = new StaticLayout(licenseText(), tp, Ink.px(694), Layout.Alignment.ALIGN_NORMAL, 1.3f, 0, false);
        final int lineH = Math.max(1, lay.getLineTop(1) - lay.getLineTop(0));
        final int avail = Ink.px(964 - 96 - 8);
        final int per = Math.max(1, avail / lineH);
        final Pager pg = new Pager(this);
        pg.fullEvery = 5;
        pg.setBinder(new Pager.Binder() {
            @Override public View create(Context c) { return new LicensePage(c, lay, per); }
            @Override public void bind(View slot, int i) { ((LicensePage) slot).set(i); }
        });
        pg.setGrid(1, 1, 0, 868, -1, 868);
        pg.setPadding(0, Ink.px(96), 0, 0);
        pg.setCount((lay.getLineCount() + per - 1) / per);
        f.addView(pg, new FrameLayout.LayoutParams(-1, -1));
        PagerFooter ft = new PagerFooter(this);
        f.addView(ft, new FrameLayout.LayoutParams(-1, Ink.px(Ink.FOOTER_H), Gravity.BOTTOM));
        pg.setFooter(ft);
        f.addView(topBar("Licenses", backClick), new FrameLayout.LayoutParams(-1, Ink.px(Ink.BAR_H)));
        show(LICENSES, f, pg);
    }

    private String licenseText() {
        StringBuilder b = new StringBuilder();
        b.append("MuPDF\n\nQuire draws PDF, EPUB, FB2, MOBI and comic pages with MuPDF, Copyright Artifex Software, Inc., ")
                .append("used under the GNU Affero General Public License, version 3 (AGPL-3.0). ")
                .append("MuPDF source code: https://mupdf.com. This build of Quire links MuPDF, so Quire is offered under the same licence; ")
                .append("its corresponding source is available from the developer.\n\n")
                .append("The fonts below are bundled under the SIL Open Font License 1.1.\n\n");
        String[][] fonts = {{"Literata", "OFL-Literata.txt"}, {"Inter", "OFL-Inter.txt"}, {"Atkinson Hyperlegible Next", "OFL-AtkinsonHyperlegibleNext.txt"}};
        for (String[] f : fonts) {
            b.append(f[0]).append("\n\n").append(asset("fonts/" + f[1])).append("\n\n");
        }
        return b.toString().replace("\r", "");
    }

    private String asset(String name) {
        try {
            InputStream in = getAssets().open(name);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            in.close();
            return o.toString("UTF-8").trim();
        } catch (Exception e) { return "(licence text unavailable)"; }
    }

    // ---- small views ----

    /** One page of the licence text: lines [page*per, page*per+per) of a shared layout. */
    private static final class LicensePage extends View {
        private final StaticLayout lay;
        private final int per;
        private int page;
        LicensePage(Context c, StaticLayout lay, int per) { super(c); this.lay = lay; this.per = per; }
        void set(int p) { page = p; invalidate(); }
        @Override protected void onDraw(Canvas cv) {
            int first = page * per, last = Math.min(lay.getLineCount(), first + per);
            if (first >= last) return;
            int top = lay.getLineTop(first), bottom = lay.getLineBottom(last - 1);
            cv.save();
            cv.translate(Ink.px(32), -top);
            cv.clipRect(0, top, lay.getWidth(), bottom);
            lay.draw(cv);
            cv.restore();
        }
    }

    /** Tap-zone diagram of the current layout, 42 x 56, plus a chevron: the trailing element of the "Tap zones" row. */
    private static final class MiniZones extends View {
        private final Settings st;
        MiniZones(Context c, Settings st) { super(c); this.st = st; }
        @Override protected void onDraw(Canvas c) {
            float w = Ink.px(42), h = Ink.px(56);
            ZonePicker.drawZones(c, 0, 0, w, h, st.tapZones(), st.tapMirror(), Ink.px(2), Ink.GRAY);
            Icons.draw(c, getContext(), R.drawable.ic_chev_right, w + Ink.px(12 + 16), h / 2f, Ink.INK2);
        }
    }
}
