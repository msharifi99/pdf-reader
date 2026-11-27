package app.quire.eink.sync;

import java.util.Map;

/**
 * E-ink positions and annotations <-> Portable Positions (PRD "Portable Position and anchors"). Pure: unit-tested.
 *
 * E-ink positions are "p:INDEX" (fixed layout, 0-based page) and "t:CHAPTER:PAGE:PAGES:ANCHOR" (reflowable: the page's
 * first 40 characters, see engine.Doc.positionOf). An annotation's "unit" is its chapter (reflowable) or page (fixed).
 * Another engine's position becomes a "t:" position whose anchor is its quote: Doc.locOf searches the chapter for it.
 * Spike S2: MuPDF's chapters match EPUB spine items only; MOBI, AZW3 and FB2 are one chapter in MuPDF.
 */
public final class Convert {
    private Convert() {}

    /** This app's engine name in {@code native}: its value is the e-ink position string. */
    public static final String ENGINE = "mupdf";
    /** Desktop highlight colours by e-ink style index (styles 0-3). */
    public static final String[] COLORS = {"yellow", "green", "blue", "pink"};
    private static final int ANCHOR = 40, QUOTE = 64;

    public static boolean isFixed(String format) {
        return "pdf".equals(format) || "xps".equals(format) || "cbz".equals(format) || "cbr".equals(format);
    }

    /** MuPDF chapters are spine items only for EPUB. */
    static boolean hasSpine(String format) { return "epub".equals(format); }

    public static String color(int style) { return COLORS[Math.max(0, Math.min(3, style))]; }

    public static int style(Object color) {
        for (int i = 0; i < COLORS.length; i++) if (COLORS[i].equals(color)) return i;
        return 0;
    }

    static double clamp01(double v) { return Double.isNaN(v) ? 0 : Math.max(0, Math.min(1, v)); }

    static String norm(String s) { return s == null ? "" : s.replaceAll("[ \t\r\n ]+", " ").trim(); }

    static String cut(String s, int max) {
        s = norm(s);
        return s.codePointCount(0, s.length()) <= max ? s : s.substring(0, s.offsetByCodePoints(0, max));
    }

    /** {unit, ok}: the chapter of a "t:" position or the page of a "p:" one. */
    static int unitOf(String position) {
        try {
            if (position.startsWith("p:")) return Integer.parseInt(position.substring(2));
            if (position.startsWith("t:")) return Integer.parseInt(position.split(":", 5)[1]);
        } catch (RuntimeException ignored) {}
        return -1;
    }

    /** An e-ink position as a Portable Position. {@code quote}: better text to find the place by (a highlight's own text). */
    public static Map<String, Object> toPortable(String format, String position, double fraction, String quote) {
        Map<String, Object> p = Json.map("fraction", clamp01(fraction));
        if (position == null || position.length() == 0) return p;
        int unit = unitOf(position);
        if (position.startsWith("p:") && unit >= 0) {
            p.put("fixed", Json.map("page", (long) unit, "y", 0.0));
        } else if (position.startsWith("t:") && unit >= 0) {
            String[] f = position.split(":", 5);
            String q = quote != null && norm(quote).length() > 0 ? quote : f.length > 4 ? f[4] : "";
            p.put("reflow", Json.map("spine", (long) unit, "quote", cut(q, QUOTE)));
        }
        p.put("native", Json.map("engine", ENGINE, "value", position));
        return p;
    }

    /** A Portable Position as an e-ink position (null when only the fraction is usable: locOf then goes by fraction). */
    public static String fromPortable(String format, Object p) {
        Object nat = Json.get(p, "native");
        if (ENGINE.equals(Json.get(nat, "engine")) && Json.get(nat, "value") instanceof String) return (String) Json.get(nat, "value");
        if (isFixed(format)) {
            Object page = Json.get(Json.get(p, "fixed"), "page");
            return page instanceof Long ? "p:" + page : null;
        }
        Object reflow = Json.get(p, "reflow");
        String quote = cut(Json.str(Json.get(reflow, "quote")), ANCHOR);
        if (quote.length() == 0) return null;
        if (hasSpine(format) && Json.get(reflow, "spine") instanceof Long) return "t:" + Json.get(reflow, "spine") + ":0:1:" + quote;
        // One MuPDF chapter for the whole book: start the search where the fraction says (old page / old count).
        long at = Math.round(clamp01(fraction(p)) * 1000);
        return "t:0:" + Math.min(999, at) + ":1000:" + quote;
    }

    public static double fraction(Object p) {
        Object f = Json.get(p, "fraction");
        return f instanceof Number ? clamp01(((Number) f).doubleValue()) : 0;
    }

    /** An e-ink annotation as a portable anchor {quote, start}. */
    public static Map<String, Object> anchorToPortable(String format, String position, int unit, double fraction, String text, String prefix, String suffix) {
        String pos = position;
        // A bookmark or highlight always knows its unit; keep the position on it (the jump position may be another page).
        if (unitOf(pos == null ? "" : pos) != unit && unit >= 0) pos = isFixed(format) ? "p:" + unit : "t:" + unit + ":0:1:" + cut(text, ANCHOR);
        Map<String, Object> start = toPortable(format, pos, fraction, text);
        return Json.map("quote", Json.map("exact", text == null ? "" : text, "prefix", prefix == null ? "" : prefix, "suffix", suffix == null ? "" : suffix),
                "start", start);
    }

    /** Where an incoming annotation sits on e-ink. */
    public static final class Placed {
        public final String position, text, prefix, suffix;
        public final int unit;
        public final float fraction;

        Placed(String position, int unit, float fraction, String text, String prefix, String suffix) {
            this.position = position;
            this.unit = unit;
            this.fraction = fraction;
            this.text = text;
            this.prefix = prefix;
            this.suffix = suffix;
        }
    }

    public static Placed anchorFromPortable(String format, Object anchor) {
        Object q = Json.get(anchor, "quote"), start = Json.get(anchor, "start");
        String text = Json.str(Json.get(q, "exact")), pre = Json.str(Json.get(q, "prefix")), suf = Json.str(Json.get(q, "suffix"));
        String pos = fromPortable(format, start);
        if (pos == null && !isFixed(format) && text != null && norm(text).length() > 0) {
            pos = hasSpine(format) ? null : "t:0:" + Math.round(fraction(start) * 999) + ":1000:" + cut(text, ANCHOR);
        }
        int unit = pos == null ? -1 : unitOf(pos);
        if (unit < 0 && isFixed(format)) unit = 0;
        if (pos == null) pos = isFixed(format) ? "p:" + unit : "";
        return new Placed(pos, Math.max(0, unit), (float) fraction(start), text == null ? "" : text, pre == null ? "" : pre, suf == null ? "" : suf);
    }
}
