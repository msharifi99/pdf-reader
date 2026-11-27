package app.quire.eink.annot;

import java.util.ArrayList;
import java.util.List;

/**
 * Finds a stored quote in the text of one page (PageChars.text: whitespace already collapsed). Same idea as the desktop's
 * reanchor.ts: exact quote first (the stored prefix/suffix pick between repeats), then a quote that straddles a page
 * break (its head ends this page or its tail starts it), then a fuzzy match (similarity >= 0.85, as the desktop's 0.8).
 * Pure functions, unit-tested.
 */
public final class Match {
    private Match() {}

    public static final int CONTEXT = 32, MIN_PART = 8, NEEDLE = 16;
    private static final float CTX_OK = 0.6f, SIM_OK = 0.85f;

    public static String norm(String s) { return s == null ? "" : s.replaceAll("[ \t\r\n\u00a0]+", " ").trim(); }

    /** Whitespace collapsed but not trimmed: a prefix ends with the space before the quote. */
    static String squash(String s) { return s == null ? "" : s.replaceAll("[ \t\r\n\u00a0]+", " "); }

    /** Ranges {from, to} (to exclusive) in page where the quote sits: none, one, or (not found whole) a head or a tail part. */
    public static List<int[]> locate(String page, String quote, String prefix, String suffix) {
        List<int[]> out = new ArrayList<>();
        String q = norm(quote);
        if (q.length() == 0 || page.length() == 0) return out;
        String pre = squash(prefix), suf = squash(suffix);

        // 1. exact, best context among repeats
        int best = -1;
        float bestScore = -1;
        for (int i = page.indexOf(q); i >= 0; i = page.indexOf(q, i + 1)) {
            float s = context(page, i, i + q.length(), pre, suf);
            if (s > bestScore) { bestScore = s; best = i; }
        }
        if (best >= 0 && bestScore >= (q.length() < 12 ? 0.9f : CTX_OK)) { out.add(new int[]{best, best + q.length()}); return out; }

        // 2. straddling a page break: the head is the end of this page, or the tail is its start
        String pt = page.endsWith(" ") ? page.substring(0, page.length() - 1) : page;
        for (int k = q.lastIndexOf(' '); k >= MIN_PART; k = q.lastIndexOf(' ', k - 1)) {
            String head = q.substring(0, k);
            if (pt.endsWith(head) && context(page, pt.length() - head.length(), pt.length(), pre, null) >= CTX_OK) { out.add(new int[]{pt.length() - head.length(), pt.length()}); break; }
        }
        for (int j = q.indexOf(' '); j >= 0 && q.length() - j - 1 >= MIN_PART; j = q.indexOf(' ', j + 1)) {
            String tail = q.substring(j + 1);
            if (page.startsWith(tail) && context(page, 0, tail.length(), null, suf) >= CTX_OK) { out.add(new int[]{0, tail.length()}); break; }
        }
        if (!out.isEmpty()) return out;

        // 3. fuzzy: find the first or last 16 characters, compare the window of the quote's length
        if (q.length() >= NEEDLE) {
            double bestSim = 0;
            int from = -1, to = -1;
            for (int side = 0; side < 2; side++) {
                String needle = side == 0 ? q.substring(0, NEEDLE) : q.substring(q.length() - NEEDLE);
                for (int i = page.indexOf(needle); i >= 0; i = page.indexOf(needle, i + 1)) {
                    int a = side == 0 ? i : i + NEEDLE - q.length();
                    if (a < 0) a = 0;
                    int b = Math.min(page.length(), a + q.length());
                    double sim = similarity(page.substring(a, b), q);
                    float c = context(page, a, b, pre, suf);
                    if (sim >= SIM_OK && c >= CTX_OK && sim > bestSim) { bestSim = sim; from = a; to = b; }
                }
            }
            if (from >= 0) out.add(new int[]{from, to});
        }
        return out;
    }

    /** 0..1: how well the text before [from] and after [to] agrees with prefix/suffix (null = not checked). Text cut off by the page edge counts as agreeing. */
    static float context(String page, int from, int to, String pre, String suf) {
        float sum = 0;
        int n = 0;
        if (pre != null && pre.length() > 0) {
            String before = page.substring(Math.max(0, from - CONTEXT), from);
            int avail = Math.min(before.length(), pre.length());
            sum += avail > 0 ? commonSuffix(before, pre) / (float) avail : 1;
            n++;
        }
        if (suf != null && suf.length() > 0) {
            String after = page.substring(to, Math.min(page.length(), to + CONTEXT));
            int avail = Math.min(after.length(), suf.length());
            sum += avail > 0 ? commonPrefix(after, suf) / (float) avail : 1;
            n++;
        }
        return n == 0 ? 1 : sum / n;
    }

    static int commonSuffix(String a, String b) {
        int n = 0;
        while (n < a.length() && n < b.length() && a.charAt(a.length() - 1 - n) == b.charAt(b.length() - 1 - n)) n++;
        return n;
    }

    static int commonPrefix(String a, String b) {
        int n = 0;
        while (n < a.length() && n < b.length() && a.charAt(n) == b.charAt(n)) n++;
        return n;
    }

    /** 0..1 similarity (case and whitespace insensitive). Long passages compare their first and last 80 characters. */
    public static double similarity(String a, String b) {
        String x = norm(a).toLowerCase(), y = norm(b).toLowerCase();
        if (x.equals(y)) return 1;
        if (x.length() == 0 || y.length() == 0) return 0;
        final int cap = 160;
        if (x.length() > cap) x = x.substring(0, cap / 2) + x.substring(x.length() - cap / 2);
        if (y.length() > cap) y = y.substring(0, cap / 2) + y.substring(y.length() - cap / 2);
        int[] prev = new int[y.length() + 1], cur = new int[y.length() + 1];
        for (int j = 0; j <= y.length(); j++) prev[j] = j;
        for (int i = 1; i <= x.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= y.length(); j++)
                cur[j] = Math.min(Math.min(prev[j] + 1, cur[j - 1] + 1), prev[j - 1] + (x.charAt(i - 1) == y.charAt(j - 1) ? 0 : 1));
            int[] t = prev; prev = cur; cur = t;
        }
        return 1.0 - prev[y.length()] / (double) Math.max(x.length(), y.length());
    }
}
