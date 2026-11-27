package app.quire.eink.engine;

import java.util.ArrayList;
import java.util.List;

/**
 * The text of one rendered page with a box per character, in the same screen px as the page bitmap (the space of
 * Doc.wordAt). Whitespace is collapsed to single spaces and every line ends with one space, so {@link #text} is
 * what highlight anchors are matched against. Pure data and geometry: no MuPDF, no Android.
 */
public final class PageChars {
    public final String text;
    /** 4 floats per char: left, top, right, bottom. */
    public final float[] box;
    /** Baseline y per char. */
    public final float[] base;
    /** Line id per char (ascending). */
    public final int[] line;
    private int[] lineFirst, lineLast;

    public static final PageChars EMPTY = new PageChars("", new float[0], new float[0], new int[0]);

    PageChars(String text, float[] box, float[] base, int[] line) { this.text = text; this.box = box; this.base = base; this.line = line; }

    public int length() { return text.length(); }
    public boolean isSpace(int i) { return text.charAt(i) == ' '; }

    /** Collects characters in reading order. Surrogate pairs take two slots with the same box. */
    public static final class Builder {
        private final StringBuilder sb = new StringBuilder();
        private float[] box = new float[4096], base = new float[1024];
        private int[] line = new int[1024];
        private int n, lineNo;

        private void put(char ch, float l, float t, float r, float b, float bl) {
            if (n == line.length) { base = java.util.Arrays.copyOf(base, n * 2); line = java.util.Arrays.copyOf(line, n * 2); box = java.util.Arrays.copyOf(box, n * 8); }
            sb.append(ch);
            box[4 * n] = l; box[4 * n + 1] = t; box[4 * n + 2] = r; box[4 * n + 3] = b;
            base[n] = bl; line[n] = lineNo; n++;
        }

        public void add(int cp, float l, float t, float r, float b, float baseline) {
            if (cp == 0) return;
            if (cp == ' ' || cp == '\t' || cp == '\n' || cp == '\r' || cp == 0xa0 || cp == 0x200b || Character.isWhitespace(cp)) {
                if (n == 0 || sb.charAt(n - 1) == ' ') return;
                put(' ', l, t, r, b, baseline);
                return;
            }
            if (cp >= 0x10000) { char[] p = Character.toChars(cp); put(p[0], l, t, r, b, baseline); put(p[1], l, t, r, b, baseline); }
            else put((char) cp, l, t, r, b, baseline);
        }

        /** End of a line: a zero-width space after the last character (a line break reads as a space). */
        public void endLine() {
            if (n > 0 && sb.charAt(n - 1) != ' ' && line[n - 1] == lineNo) {
                int i = n - 1;
                put(' ', box[4 * i + 2], box[4 * i + 1], box[4 * i + 2], box[4 * i + 3], base[i]);
            }
            lineNo++;
        }

        public PageChars build() {
            return new PageChars(sb.toString(), java.util.Arrays.copyOf(box, 4 * n), java.util.Arrays.copyOf(base, n), java.util.Arrays.copyOf(line, n));
        }
    }

    private void lines() {
        if (lineFirst != null) return;
        int n = text.length(), k = n == 0 ? 0 : line[n - 1] + 1;
        int[] f = new int[k], l = new int[k];
        java.util.Arrays.fill(f, -1);
        for (int i = 0; i < n; i++) { int g = line[i]; if (f[g] < 0) f[g] = i; l[g] = i; }
        lineFirst = f; lineLast = l;
    }

    /** Index of the character nearest to (x, y), or -1 on an empty page. Prefers the line the point is on. */
    public int charAt(float x, float y) {
        lines();
        int bestLine = -1;
        float bestD = Float.MAX_VALUE;
        for (int g = 0; g < lineFirst.length; g++) {
            if (lineFirst[g] < 0) continue;
            float t = Float.MAX_VALUE, b = -Float.MAX_VALUE;
            for (int i = lineFirst[g]; i <= lineLast[g]; i++) { t = Math.min(t, box[4 * i + 1]); b = Math.max(b, box[4 * i + 3]); }
            float d = y < t ? t - y : y > b ? y - b : 0;
            if (d < bestD) { bestD = d; bestLine = g; }
        }
        if (bestLine < 0) return -1;
        int best = lineFirst[bestLine];
        float bx = Float.MAX_VALUE;
        for (int i = lineFirst[bestLine]; i <= lineLast[bestLine]; i++) {
            float l = box[4 * i], r = box[4 * i + 2];
            float d = x < l ? l - x : x > r ? x - r : 0;
            if (d < bx) { bx = d; best = i; }
            if (d == 0) break;
        }
        return best;
    }

    /** Word around i as {from, to} inclusive: the run of non-space characters. A space snaps to the next word. */
    public int[] word(int i) {
        int n = text.length();
        if (n == 0) return new int[]{0, -1};
        i = Math.max(0, Math.min(n - 1, i));
        if (text.charAt(i) == ' ') {
            int j = i;
            while (j < n && text.charAt(j) == ' ') j++;
            if (j >= n) { j = i; while (j > 0 && text.charAt(j) == ' ') j--; }
            i = j;
        }
        int a = i, b = i;
        while (a > 0 && text.charAt(a - 1) != ' ') a--;
        while (b + 1 < n && text.charAt(b + 1) != ' ') b++;
        return new int[]{a, b};
    }

    /** One entry per line touched by [from, to] (inclusive): {left, top, right, bottom, baseline}, flat. Skips trailing spaces. */
    public float[] rects(int from, int to) {
        List<float[]> out = new ArrayList<>();
        int n = text.length();
        from = Math.max(0, from); to = Math.min(n - 1, to);
        while (to > from && text.charAt(to) == ' ') to--;
        float[] cur = null;
        int curLine = -1;
        for (int i = from; i <= to; i++) {
            if (line[i] != curLine) { cur = null; curLine = line[i]; }
            float l = box[4 * i], t = box[4 * i + 1], r = box[4 * i + 2], b = box[4 * i + 3];
            if (cur == null) { cur = new float[]{l, t, r, b, base[i]}; out.add(cur); }
            else { cur[0] = Math.min(cur[0], l); cur[1] = Math.min(cur[1], t); cur[2] = Math.max(cur[2], r); cur[3] = Math.max(cur[3], b); cur[4] = base[i]; }
        }
        float[] flat = new float[out.size() * 5];
        for (int i = 0; i < out.size(); i++) System.arraycopy(out.get(i), 0, flat, i * 5, 5);
        return flat;
    }

    /** Selected text for [from, to] inclusive. */
    public String slice(int from, int to) {
        from = Math.max(0, from); to = Math.min(text.length() - 1, to);
        return to < from ? "" : text.substring(from, to + 1).trim();
    }

    /** Leftmost box edge on the page (for margin bars). */
    public float minLeft() {
        float m = Float.MAX_VALUE;
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) != ' ') m = Math.min(m, box[4 * i]);
        return m == Float.MAX_VALUE ? 0 : m;
    }
}
