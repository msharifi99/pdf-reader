package app.quire.eink.ui.common;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

import app.quire.eink.core.Book;

/** Small formatters for the library and settings. */
public final class Fmt {
    private Fmt() {}

    /** "/mnt/sdcard/Books/a.epub" shows as "/sdcard/Books/a.epub": the short name people know (same folder). */
    public static String path(String p) { return p != null && p.startsWith("/mnt/sdcard") ? p.substring(4) : p; }

    public static String greeting() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        return h >= 5 && h < 12 ? "Good morning" : h >= 12 && h < 18 ? "Good afternoon" : "Good evening";
    }

    public static String size(long b) {
        if (b < 1024 * 1024) return Math.max(1, Math.round(b / 1024f)) + " KB";
        float mb = b / 1048576f;
        return mb < 10 ? String.format(Locale.US, "%.1f MB", mb) : Math.round(mb) + " MB";
    }

    public static String format(String f) { return f == null ? "" : f.toUpperCase(Locale.US); }

    public static String day(long ms) { return new SimpleDateFormat("d MMM", Locale.US).format(new Date(ms)); }

    /** "today", "yesterday" or "3 Nov". */
    public static String when(long ms) {
        Calendar a = Calendar.getInstance(), b = Calendar.getInstance();
        b.setTimeInMillis(ms);
        int d = a.get(Calendar.YEAR) * 366 + a.get(Calendar.DAY_OF_YEAR) - (b.get(Calendar.YEAR) * 366 + b.get(Calendar.DAY_OF_YEAR));
        return d <= 0 ? "today" : d == 1 ? "yesterday" : day(ms);
    }

    /** "just now", "2 min ago", "3 h ago", "5 days ago". */
    public static String ago(long ms) {
        if (ms <= 0) return "never";
        long m = (System.currentTimeMillis() - ms) / 60000;
        if (m < 1) return "just now";
        if (m < 60) return m + " min ago";
        if (m < 60 * 24) return (m / 60) + " h ago";
        return (m / (60 * 24)) + " days ago";
    }

    /** What the user can see of a book; async refreshes repaint only when this changes. */
    public static boolean sameDisplay(Book a, Book b) {
        return a != null && b != null && a.id == b.id && a.missing == b.missing && a.finished == b.finished
                && a.fraction == b.fraction && a.isNew() == b.isNew() && a.title.equals(b.title) && a.author.equals(b.author)
                && a.format.equals(b.format) && a.secPerFraction == b.secPerFraction && a.histN == b.histN
                && a.downloadState.equals(b.downloadState) && eq(a.uploadState, b.uploadState) && eq(a.syncId, b.syncId);
    }

    private static boolean eq(Object a, Object b) { return a == null ? b == null : a.equals(b);
    }
}
