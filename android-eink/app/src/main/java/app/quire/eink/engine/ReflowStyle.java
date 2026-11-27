package app.quire.eink.engine;

/**
 * Typography for reflowable books, as plain values (the coordinator maps core/Typography onto this).
 * Pure data: css() builds the user stylesheet handed to MuPDF; layoutEmPt() is the base font size.
 */
public final class ReflowStyle {
    public static final int FONT_BOOK = 0, FONT_LITERATA = 1, FONT_ATKINSON = 2, FONT_SYSTEM_SERIF = 3;
    public static final int PUB_KEEP = 0, PUB_FONTS = 1, PUB_ALL = 2;
    public static final int WEIGHT_REGULAR = 0, WEIGHT_MEDIUM = 1, WEIGHT_BOLD = 2;

    public int font = FONT_LITERATA;
    public int sizePx = 28;             // device px at 212 dpi
    public float lineSpacing = 1.5f;
    public int marginPct = 7;           // left/right, % of screen width
    public boolean justify = false;
    public int publisherStyles = PUB_KEEP;
    /** Body text weight. MuPDF only knows normal/bold, so a heavier file stands in as the normal face. */
    public int weight = WEIGHT_REGULAR;

    /** Top/bottom page margin in device px: bottom leaves room for the 40 px status line. */
    public static final int TOP_PX = 40, BOTTOM_PX = 56;

    public ReflowStyle copy() {
        ReflowStyle s = new ReflowStyle();
        s.font = font; s.sizePx = sizePx; s.lineSpacing = lineSpacing; s.marginPct = marginPct;
        s.justify = justify; s.publisherStyles = publisherStyles; s.weight = weight;
        return s;
    }

    /** Base font size passed to Document.layout (points). */
    public float layoutEmPt() { return sizePx * 72f / Doc.DPI; }

    private static String family(int font) {
        switch (font) {
            case FONT_LITERATA: return "QLiterata";
            case FONT_ATKINSON: return "QAtkinson";
            case FONT_SYSTEM_SERIF: return "serif";
            default: return null;
        }
    }

    private static void face(StringBuilder b, String fam, String dir, String file, int weight, String style) {
        b.append("@font-face{font-family:").append(fam).append(";font-weight:").append(weight)
         .append(";font-style:").append(style).append(";src:url(\"").append(dir).append(file).append("\");}\n");
    }

    /** @param fontDir directory (with trailing slash) holding the TTFs, as MuPDF should address it. */
    public String css(String fontDir) {
        StringBuilder b = new StringBuilder(1024);
        if (font == FONT_LITERATA) {
            String[] body = {"Literata-Regular.ttf", "Literata-SemiBold.ttf", "Literata-Bold.ttf"};
            face(b, "QLiterata", fontDir, body[weight], 400, "normal");
            face(b, "QLiterata", fontDir, weight == WEIGHT_BOLD ? "Literata-BoldItalic.ttf" : "Literata-Italic.ttf", 400, "italic");
            face(b, "QLiterata", fontDir, "Literata-Bold.ttf", 700, "normal");
            face(b, "QLiterata", fontDir, "Literata-BoldItalic.ttf", 700, "italic");
        } else if (font == FONT_ATKINSON) {
            // No Medium file: Medium is Regular (the sheet disables it for this font).
            face(b, "QAtkinson", fontDir, weight == WEIGHT_BOLD ? "AtkinsonHyperlegibleNext-Bold.ttf" : "AtkinsonHyperlegibleNext-Regular.ttf", 400, "normal");
            face(b, "QAtkinson", fontDir, "AtkinsonHyperlegibleNext-Italic.ttf", 400, "italic");
            face(b, "QAtkinson", fontDir, "AtkinsonHyperlegibleNext-Bold.ttf", 700, "normal");
        }
        float w = Doc.pt(758);
        float side = marginPct / 100f * w;
        b.append("@page{margin:").append(Doc.pt(TOP_PX)).append("pt ").append(side).append("pt ")
         .append(Doc.pt(BOTTOM_PX)).append("pt ").append(side).append("pt;}\n");
        String fam = family(font);
        String imp = publisherStyles == PUB_KEEP ? "" : " !important";
        // "Keep" leaves publisher rules winning; "Fonts" forces family; "All" also forces spacing and alignment.
        b.append("body{margin:0").append(imp).append(";padding:0").append(imp).append(";");   // MuPDF's default body margin is 1em
        if (fam != null) b.append("font-family:").append(fam).append(imp).append(';');
        // The book's own fonts and system serif have only normal and bold faces.
        if (weight == WEIGHT_BOLD && font != FONT_LITERATA && font != FONT_ATKINSON) b.append("font-weight:bold").append(imp).append(';');
        b.append("line-height:").append(lineSpacing).append(publisherStyles == PUB_ALL ? " !important" : "").append(';');
        b.append("text-align:").append(justify ? "justify" : "left").append(publisherStyles == PUB_ALL ? " !important" : "").append(';');
        b.append("}\n");
        if (publisherStyles == PUB_KEEP) b.append("body,p{font-size:1em !important;}\n");   // the size control must work even when the book sets an absolute size
        if (publisherStyles != PUB_KEEP && fam != null) b.append("body *{font-family:").append(fam).append(" !important;}\n");
        if (publisherStyles == PUB_ALL) {
            b.append("p,div,li,blockquote{line-height:").append(lineSpacing).append(" !important;text-align:")
             .append(justify ? "justify" : "left").append(" !important;}\n");
            b.append("p,div,li,blockquote,span,td{font-size:1em !important;}\n");   // sizes follow the user's base size
            b.append("p{margin:0 0 .6em 0 !important;text-indent:0 !important;}\n");
        }
        return b.toString();
    }
}
