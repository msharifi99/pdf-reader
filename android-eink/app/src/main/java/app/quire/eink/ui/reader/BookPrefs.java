package app.quire.eink.ui.reader;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.quire.eink.core.Typography;
import app.quire.eink.engine.FixedStyle;
import app.quire.eink.engine.ReflowStyle;

/**
 * Mapping between the stored settings and the engine's style objects.
 * Reflowable: core/Typography (flat JSON in books.typography, or the global default) to ReflowStyle.
 * Fixed layout (PDF/CBZ): view options are always per book, stored in the same books.typography column as
 * {"fit":0,"crop":0,"contrast":0,"rotate":0,"rtl":0} (Typography.fromJson ignores these keys, and a fixed book has no typography).
 */
public final class BookPrefs {
    private BookPrefs() {}

    public static ReflowStyle toStyle(Typography t) {
        ReflowStyle s = new ReflowStyle();
        s.font = t.font; s.sizePx = t.sizePx; s.lineSpacing = t.lineSpacing; s.marginPct = t.marginPct;
        s.justify = t.align == Typography.ALIGN_JUSTIFY; s.publisherStyles = t.publisherStyles; s.weight = t.weight;
        return s;
    }

    public static String toJson(FixedStyle f) {
        return "{\"fit\":" + f.fit + ",\"crop\":" + (f.crop ? 1 : 0) + ",\"contrast\":" + f.contrast + ",\"rotate\":" + f.rotate + ",\"rtl\":" + (f.rtl ? 1 : 0) + "}";
    }

    private static final Pattern KV = Pattern.compile("\"(\\w+)\"\\s*:\\s*(-?[0-9.]+)");

    /** Missing keys keep {@code base}. */
    public static FixedStyle fixedFromJson(String json, FixedStyle base) {
        FixedStyle f = base.copy();
        if (json == null) return f;
        Matcher m = KV.matcher(json);
        while (m.find()) {
            try {
                String k = m.group(1);
                int v = (int) Float.parseFloat(m.group(2));
                if (k.equals("fit")) f.fit = v;
                else if (k.equals("crop")) f.crop = v != 0;
                else if (k.equals("contrast")) f.contrast = v;
                else if (k.equals("rotate")) f.rotate = v;
                else if (k.equals("rtl")) f.rtl = v != 0;
            } catch (NumberFormatException ignored) {}
        }
        return f;
    }
}
