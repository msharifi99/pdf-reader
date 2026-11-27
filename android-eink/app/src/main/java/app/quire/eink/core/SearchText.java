package app.quire.eink.core;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Text folding, query building and snippets for search (pure Java, no Android classes: unit tested on the JVM).
 *
 * SQLite 3.7.11's FTS4 "simple" tokenizer only folds ASCII case, treats every ASCII non-alphanumeric as a separator and every
 * character >= 128 as a letter. So indexed text and queries are folded here first: diacritics removed (NFKD), non-ASCII
 * letters lower-cased, non-ASCII punctuation and spaces turned into spaces.
 * Two folds exist: {@code match} mode (in-book search: lower case, everything that is not a letter or digit becomes one
 * space, with a map back to the source text) and {@code store} mode (library index: ASCII text kept as it is so a snippet
 * reads naturally; FTS folds its case itself).
 */
public final class SearchText {
    private SearchText() {}

    /** Folded text plus, for every folded char, the index of the source char it came from (match mode only). */
    public static final class Folded {
        public final String s;
        public final int[] map;
        Folded(String s, int[] map) { this.s = s; this.map = map; }
    }

    /** A snippet: text with an optional leading/trailing ellipsis and highlighted [start, end) pairs inside it. */
    public static final class Snip {
        public final String text;
        public final int[] hl;
        public Snip(String text, int[] hl) { this.text = text; this.hl = hl; }
    }

    /** One query word; prefix = typed with a trailing '*'. */
    public static final class Term {
        public final String t;
        public final boolean prefix;
        Term(String t, boolean prefix) { this.t = t; this.prefix = prefix; }
    }

    /** Collapse runs of whitespace (and NBSP) to one space and trim: the same normalisation as Doc's position anchors. */
    public static String norm(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        boolean sp = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == ' ') { if (!sp) { b.append(' '); sp = true; } }
            else { b.append(c); sp = false; }
        }
        int n = b.length();
        if (n > 0 && b.charAt(n - 1) == ' ') b.setLength(n - 1);
        return b.toString();
    }

    /** Length-preserving lower case (String.toLowerCase can change the length: 'İ'). */
    public static String lower(String s) {
        char[] a = s.toCharArray();
        for (int i = 0; i < a.length; i++) a[i] = Character.toLowerCase(a[i]);
        return new String(a);
    }

    private static boolean wordAscii(char c) { return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_'; }

    /** Fold already-normalised text (see norm). match = true builds the map; false is the index form. */
    public static Folded fold(String n, boolean match) {
        int len = n.length();
        StringBuilder sb = new StringBuilder(len);
        int[] map = match ? new int[len + 8] : null;
        int m = 0;
        for (int i = 0; i < len; i++) {
            if (map != null && m + 24 >= map.length) map = Arrays.copyOf(map, map.length * 2);   // one char expands to at most 18
            char c = n.charAt(i);
            if (c < 128) { m = put(sb, map, m, c, i, match); continue; }
            if (!match) {   // keep typographic punctuation readable
                char r = 0;
                if (c == '’' || c == '‘') r = '\'';
                else if (c == '“' || c == '”') r = '"';
                else if (c == '–' || c == '—') r = '-';
                if (r != 0) { m = put(sb, map, m, r, i, false); continue; }
            }
            String d = Normalizer.normalize(String.valueOf(c), Normalizer.Form.NFKD);
            for (int k = 0; k < d.length(); k++) {
                char dc = d.charAt(k);
                if (dc < 128) { m = put(sb, map, m, dc, i, match); continue; }
                int ty = Character.getType(dc);
                if (ty == Character.NON_SPACING_MARK || ty == Character.COMBINING_SPACING_MARK || ty == Character.ENCLOSING_MARK) continue;
                if (Character.isLetterOrDigit(dc)) m = put(sb, map, m, Character.toLowerCase(dc), i, match);
                else m = put(sb, map, m, ' ', i, match);
            }
        }
        if (match) {   // no leading/trailing space
            int a = 0, b = sb.length();
            while (a < b && sb.charAt(a) == ' ') a++;
            while (b > a && sb.charAt(b - 1) == ' ') b--;
            return new Folded(sb.substring(a, b), Arrays.copyOfRange(map, a, b));
        }
        return new Folded(sb.toString(), null);
    }

    private static int put(StringBuilder sb, int[] map, int m, char c, int src, boolean match) {
        if (match) {
            if (!wordAscii(c) && c < 128) c = ' ';
            else if (c >= 'A' && c <= 'Z') c += 32;
            if (c == ' ' && (sb.length() == 0 || sb.charAt(sb.length() - 1) == ' ')) return m;
            map[m++] = src;
        } else if (c == ' ' && sb.length() > 0 && sb.charAt(sb.length() - 1) == ' ') return m;
        sb.append(c);
        return m;
    }

    /** The index form of a page's text. */
    public static String forIndex(String normalised) { return fold(normalised, false).s; }

    // ---- queries ------------------------------------------------------------------------------------------------

    /** Query words, folded. "whal*" is a prefix word; "don't" becomes the two words "don" and "t" like the tokenizer sees it. */
    public static List<Term> terms(String query) {
        List<Term> out = new ArrayList<>();
        if (query == null) return out;
        for (String raw : norm(query).split(" ")) {
            if (raw.length() == 0) continue;
            boolean star = raw.endsWith("*");
            String[] parts = fold(raw, true).s.split(" ");
            int last = -1;
            for (int i = 0; i < parts.length; i++) if (parts[i].length() > 0) last = i;
            for (int i = 0; i < parts.length; i++) if (parts[i].length() > 0) out.add(new Term(parts[i], star && i == last));
        }
        return out;
    }

    /** FTS4 MATCH expression restricted to the text column ("text:whale text:harp*"), or null if the query has no words. Words are letters/digits only, so nothing in it is FTS syntax. */
    public static String ftsQuery(String query) {
        List<Term> ts = terms(query);
        if (ts.isEmpty()) return null;
        StringBuilder b = new StringBuilder();
        for (Term t : ts) {
            if (b.length() > 0) b.append(' ');
            b.append("text:").append(t.t).append(t.prefix ? "*" : "");
        }
        return b.toString();
    }

    /** The in-book needle: the folded phrase without a trailing '*'. */
    public static String needle(String query) {
        return fold(norm(query).replace("*", " "), true).s;
    }

    /** Start indexes of every (non-overlapping) occurrence of needle in hay. */
    public static int[] findAll(String hay, String needle) {
        if (needle.length() == 0) return new int[0];
        int[] out = new int[8];
        int n = 0, i = 0;
        while ((i = hay.indexOf(needle, i)) >= 0) {
            if (n == out.length) out = Arrays.copyOf(out, n * 2);
            out[n++] = i;
            i += needle.length();
        }
        return Arrays.copyOf(out, n);
    }

    // ---- snippets -----------------------------------------------------------------------------------------------

    /** A window of about before+after chars around [ms, me) of s (cut at word boundaries, "…" at cut ends), the match highlighted. */
    public static Snip snippet(String s, int ms, int me, int before, int after) {
        return window(s, ms, me, before, after, null);
    }

    private static Snip window(String s, int ms, int me, int before, int after, List<int[]> extra) {
        int a = Math.max(0, ms - before), b = Math.min(s.length(), me + after);
        if (a > 0) { int k = s.indexOf(' ', a); if (k >= 0 && k < ms) a = k + 1; }
        if (b < s.length()) { int k = s.lastIndexOf(' ', b); if (k > me) b = k; }
        String pre = a > 0 ? "…" : "", post = b < s.length() ? "…" : "";
        String text = pre + s.substring(a, b) + post;
        int off = pre.length() - a;
        List<int[]> r = new ArrayList<>();
        r.add(new int[]{ms + off, me + off});
        if (extra != null) for (int[] e : extra) if (e[0] >= a && e[1] <= b && e[0] != ms) r.add(new int[]{e[0] + off, e[1] + off});
        int[] hl = new int[r.size() * 2];
        for (int i = 0; i < r.size(); i++) { hl[2 * i] = r.get(i)[0]; hl[2 * i + 1] = r.get(i)[1]; }
        return new Snip(text, hl);
    }

    /** A library hit: the snippet of an index chunk and the token of the first matching word. */
    public static final class Found {
        public final Snip snip;
        public final String token;
        public final int pos;   // start of the matched token in the chunk text
        Found(Snip snip, String token, int pos) { this.snip = snip; this.token = token; this.pos = pos; }
    }

    /** Snippet of index text (store form) around the first token matching any term; every matching token inside the window is highlighted. Null if none. */
    public static Found find(String text, List<Term> terms, int before, int after) {
        int first = -1, firstEnd = -1;
        String token = null;
        List<int[]> all = new ArrayList<>();
        int i = 0, n = text.length();
        while (i < n) {
            while (i < n && !wordAscii(text.charAt(i)) && text.charAt(i) < 128) i++;
            int s = i;
            while (i < n && (wordAscii(text.charAt(i)) || text.charAt(i) >= 128)) i++;
            if (i > s) {
                String t = lower(text.substring(s, i));
                for (Term q : terms) {
                    if (q.prefix ? t.startsWith(q.t) : t.equals(q.t)) {
                        if (first < 0) { first = s; firstEnd = i; token = t; }
                        all.add(new int[]{s, i});
                        break;
                    }
                }
            }
        }
        if (first < 0) return null;
        return new Found(window(text, first, firstEnd, before, after, all), token, first);
    }
}
