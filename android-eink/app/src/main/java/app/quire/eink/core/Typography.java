package app.quire.eink.core;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Immutable reading typography handed to the engine as plain values. Defaults are from DESIGN.md 2.3. */
public final class Typography {
    public static final int FONT_BOOK = 0, FONT_LITERATA = 1, FONT_ATKINSON = 2, FONT_SYSTEM_SERIF = 3;
    public static final int ALIGN_LEFT = 0, ALIGN_JUSTIFY = 1;
    public static final int PUB_KEEP = 0, PUB_FONTS = 1, PUB_ALL = 2;
    public static final int WEIGHT_REGULAR = 0, WEIGHT_MEDIUM = 1, WEIGHT_BOLD = 2;
    public static final int[] SIZES = {18, 20, 22, 24, 26, 28, 30, 33, 36, 40, 44, 50};
    public static final float[] LINE_SPACINGS = {1.3f, 1.5f, 1.7f, 1.9f};
    public static final int[] MARGINS = {4, 7, 11, 15};

    public static final Typography DEFAULT = new Typography(FONT_LITERATA, 28, 1.5f, 7, ALIGN_LEFT, PUB_KEEP, WEIGHT_REGULAR);

    public final int font, sizePx, marginPct, align, publisherStyles, weight;
    public final float lineSpacing;

    public Typography(int font, int sizePx, float lineSpacing, int marginPct, int align, int publisherStyles, int weight) {
        this.font = font; this.sizePx = sizePx; this.lineSpacing = lineSpacing;
        this.marginPct = marginPct; this.align = align; this.publisherStyles = publisherStyles;
        this.weight = weight;
    }

    public Typography withFont(int v) { return new Typography(v, sizePx, lineSpacing, marginPct, align, publisherStyles, weight); }
    public Typography withSize(int v) { return new Typography(font, v, lineSpacing, marginPct, align, publisherStyles, weight); }
    public Typography withLineSpacing(float v) { return new Typography(font, sizePx, v, marginPct, align, publisherStyles, weight); }
    public Typography withMargin(int v) { return new Typography(font, sizePx, lineSpacing, v, align, publisherStyles, weight); }
    public Typography withAlign(int v) { return new Typography(font, sizePx, lineSpacing, marginPct, v, publisherStyles, weight); }
    public Typography withPublisherStyles(int v) { return new Typography(font, sizePx, lineSpacing, marginPct, align, v, weight); }
    public Typography withWeight(int v) { return new Typography(font, sizePx, lineSpacing, marginPct, align, publisherStyles, Math.max(WEIGHT_REGULAR, Math.min(WEIGHT_BOLD, v))); }

    @Override public boolean equals(Object o) {
        if (!(o instanceof Typography)) return false;
        Typography t = (Typography) o;
        return font == t.font && sizePx == t.sizePx && marginPct == t.marginPct && align == t.align
                && publisherStyles == t.publisherStyles && weight == t.weight && Float.compare(lineSpacing, t.lineSpacing) == 0;
    }

    @Override public int hashCode() {
        int h = font;
        h = h * 31 + sizePx; h = h * 31 + marginPct; h = h * 31 + align; h = h * 31 + publisherStyles; h = h * 31 + weight;
        return h * 31 + Float.floatToIntBits(lineSpacing);
    }

    /** Flat JSON, e.g. {"font":1,"size":28,"ls":1.5,"margin":7,"align":0,"pub":0,"w":0}. Hand-rolled so it works in JVM tests. */
    public String toJson() {
        return "{\"font\":" + font + ",\"size\":" + sizePx + ",\"ls\":" + lineSpacing + ",\"margin\":" + marginPct
                + ",\"align\":" + align + ",\"pub\":" + publisherStyles + ",\"w\":" + weight + "}";
    }

    private static final Pattern KV = Pattern.compile("\"(\\w+)\"\\s*:\\s*(-?[0-9.]+)");

    /** Missing or bad fields fall back to {@code base}; null/empty json returns base. */
    public static Typography fromJson(String json, Typography base) {
        if (json == null || json.length() == 0) return base;
        Typography t = base;
        Matcher m = KV.matcher(json);
        while (m.find()) {
            try {
                String k = m.group(1), v = m.group(2);
                if (k.equals("font")) t = t.withFont(Integer.parseInt(v));
                else if (k.equals("size")) t = t.withSize(Integer.parseInt(v));
                else if (k.equals("ls")) t = t.withLineSpacing(Float.parseFloat(v));
                else if (k.equals("margin")) t = t.withMargin(Integer.parseInt(v));
                else if (k.equals("align")) t = t.withAlign(Integer.parseInt(v));
                else if (k.equals("pub")) t = t.withPublisherStyles(Integer.parseInt(v));
                else if (k.equals("w")) t = t.withWeight(Integer.parseInt(v));
            } catch (NumberFormatException ignored) {}
        }
        return t;
    }

    @Override public String toString() { return toJson(); }
}
