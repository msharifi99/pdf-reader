package app.quire.eink.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;

import java.util.ArrayList;
import java.util.List;

/**
 * SharedPreferences "quire". Defaults follow DESIGN.md. Reads are in-memory after the first access (tiny XML).
 * Per-book typography lives in the DB (books.typography, see BookStore), the global default here.
 */
public final class Settings {
    public static final int TAP_LEFT_THIRD = 0, TAP_HALVES = 1, TAP_TOP_BOTTOM = 2;
    public static final int STATUS_OFF = 0, STATUS_PAGE = 1, STATUS_CHAPTER_PAGE = 2, STATUS_CHAPTER_PAGE_TIME = 3;

    private final SharedPreferences p;

    public Settings(Context c) { p = c.getSharedPreferences("quire", Context.MODE_PRIVATE); }

    // ---- library ----
    public boolean libraryGrid() { return p.getBoolean("lib_grid", true); }
    public void setLibraryGrid(boolean v) { p.edit().putBoolean("lib_grid", v).apply(); }

    public int sort() { return p.getInt("lib_sort", LibQuery.SORT_RECENT); }
    public void setSort(int v) { p.edit().putInt("lib_sort", v).apply(); }

    public int filter() { return p.getInt("lib_filter", LibQuery.FILTER_ALL); }
    public void setFilter(int v) { p.edit().putInt("lib_filter", v).apply(); }

    public int formatFilter() { return p.getInt("lib_format", LibQuery.FMT_ALL); }
    public void setFormatFilter(int v) { p.edit().putInt("lib_format", v).apply(); }

    public boolean showContinueReading() { return p.getBoolean("show_continue", true); }
    public void setShowContinueReading(boolean v) { p.edit().putBoolean("show_continue", v).apply(); }

    /** Quire Sync: show only books whose file is on this Device ("On this Device" vs "All"). */
    public boolean libOnDevice() { return p.getBoolean("lib_on_device", false); }
    public void setLibOnDevice(boolean v) { p.edit().putBoolean("lib_on_device", v).apply(); }

    /** Convenience: a LibQuery with the saved sort/filter/format (collection and search are transient UI state). */
    public LibQuery libQuery() { return new LibQuery().sort(sort()).filter(filter()).format(formatFilter()).onDevice(libOnDevice()); }

    // ---- scanning ----
    /**
     * Folder entries: "path" = recursive, "path:flat" = that folder only. Defaults: /sdcard/Books (recursive),
     * /sdcard/Download (flat), the /sdcard top level (flat), /sdcard/QuireTest (recursive, the fixtures folder, debug builds only).
     */
    public List<String> scanFolders() {
        String s = p.getString("scan_folders", null);
        List<String> out = new ArrayList<>();
        if (s == null) {
            String r = Environment.getExternalStorageDirectory().getPath();
            out.add(r + "/Books"); out.add(r + "/Download:flat"); out.add(r + ":flat");
            if (app.quire.eink.BuildConfig.DEBUG) out.add(r + "/QuireTest");   // fixtures folder: debug builds only
        } else for (String f : s.split("\n")) if (f.length() > 0) out.add(f);
        return out;
    }
    public void setScanFolders(List<String> folders) {
        StringBuilder b = new StringBuilder();
        for (String f : folders) b.append(f).append('\n');
        p.edit().putString("scan_folders", b.toString()).apply();
    }
    /** Scan folder entries (as in scanFolders) whose books all join the Remote Library (sync story 7). */
    public java.util.Set<String> sendFolders() {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (String f : p.getString("send_folders", "").split("\n")) if (f.length() > 0) out.add(f);
        return out;
    }
    public void setSendFolders(java.util.Set<String> folders) {
        StringBuilder b = new StringBuilder();
        for (String f : folders) b.append(f).append('\n');
        p.edit().putString("send_folders", b.toString()).apply();
    }
    public long lastScanAt() { return p.getLong("last_scan", 0); }
    public void setLastScanAt(long ms) { p.edit().putLong("last_scan", ms).apply(); }

    // ---- Quire Sync (Settings › Sync) ----
    /** Keep a copy of every Synced Book here. Off on e-ink (PRD story 19). */
    public boolean syncDownloadEverything() { return p.getBoolean("sync_all", false); }
    public void setSyncDownloadEverything(boolean v) { p.edit().putBoolean("sync_all", v).apply(); }
    /** Download a book as soon as I read it on another Device (story 16, on by default). */
    public boolean syncReadElsewhere() { return p.getBoolean("sync_elsewhere", true); }
    public void setSyncReadElsewhere(boolean v) { p.edit().putBoolean("sync_elsewhere", v).apply(); }
    /** Storage limit for Downloads in MB, 0 = none (story 17). */
    public int syncStorageLimitMb() { return p.getInt("sync_limit_mb", 0); }
    public void setSyncStorageLimitMb(int v) { p.edit().putInt("sync_limit_mb", v).apply(); }

    // ---- reading behaviour ----
    /** Full refresh every N page turns; 0 = never. Allowed: 0,1,2,3,4,5,6,8,10,15,20. */
    public int refreshEvery() { return p.getInt("refresh_every", 6); }
    public void setRefreshEvery(int v) { p.edit().putInt("refresh_every", v).apply(); }

    public int tapZones() { return p.getInt("tap_zones", TAP_LEFT_THIRD); }
    public void setTapZones(int v) { p.edit().putInt("tap_zones", v).apply(); }

    public boolean tapMirror() { return p.getBoolean("tap_mirror", false); }
    public void setTapMirror(boolean v) { p.edit().putBoolean("tap_mirror", v).apply(); }

    public boolean swapPageKeys() { return p.getBoolean("swap_keys", false); }
    public void setSwapPageKeys(boolean v) { p.edit().putBoolean("swap_keys", v).apply(); }

    public boolean volumeKeysTurnPages() { return p.getBoolean("volume_keys", true); }
    public void setVolumeKeysTurnPages(boolean v) { p.edit().putBoolean("volume_keys", v).apply(); }

    public boolean longPressChapterSkip() { return p.getBoolean("lp_chapter", true); }
    public void setLongPressChapterSkip(boolean v) { p.edit().putBoolean("lp_chapter", v).apply(); }

    public int statusLine() { return p.getInt("status_line", STATUS_CHAPTER_PAGE); }
    public void setStatusLine(int v) { p.edit().putInt("status_line", v).apply(); }

    public boolean comicsRtl() { return p.getBoolean("comics_rtl", false); }
    public void setComicsRtl(boolean v) { p.edit().putBoolean("comics_rtl", v).apply(); }

    // ---- typography ----
    /** Global default typography (applies to books without a per-book override). */
    public Typography typography() {
        Typography d = Typography.DEFAULT;
        return new Typography(p.getInt("ty_font", d.font), p.getInt("ty_size", d.sizePx),
                p.getFloat("ty_ls", d.lineSpacing), p.getInt("ty_margin", d.marginPct),
                p.getInt("ty_align", d.align), p.getInt("ty_pub", d.publisherStyles), p.getInt("ty_weight", d.weight));
    }
    public void setTypography(Typography t) {
        p.edit().putInt("ty_font", t.font).putInt("ty_size", t.sizePx).putFloat("ty_ls", t.lineSpacing)
                .putInt("ty_margin", t.marginPct).putInt("ty_align", t.align).putInt("ty_pub", t.publisherStyles).putInt("ty_weight", t.weight).apply();
    }

    /** Effective typography for a book: its override if any, else the global default. Reads the DB (worker thread). */
    public Typography typographyFor(BookStore books, long bookId) {
        return Typography.fromJson(books.getBookTypography(bookId), typography());
    }
}
