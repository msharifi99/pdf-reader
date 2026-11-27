package app.quire.eink.ui.common;

import android.graphics.Paint;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;

/** Text layout helpers. */
public final class Txt {
    private Txt() {}

    /** Wrapped text, at most maxLines, the last line ellipsized. Paint is copied. */
    public static StaticLayout wrap(String s, Paint base, int width, int maxLines, Layout.Alignment al, float mult) {
        TextPaint tp = new TextPaint(base);
        width = Math.max(1, width);
        StaticLayout l = new StaticLayout(s, tp, width, al, mult, 0, false);
        if (l.getLineCount() > maxLines) {
            int s0 = l.getLineStart(maxLines - 1), s1 = l.getLineStart(maxLines);
            String last = TextUtils.ellipsize(s.substring(s0, s1).trim() + "…", tp, width, TextUtils.TruncateAt.END).toString();
            l = new StaticLayout(s.substring(0, s0) + last, tp, width, al, mult, 0, false);
        }
        return l;
    }

    /** Ellipsize in the middle (file paths). */
    public static String middle(String s, Paint p, float width) {
        return TextUtils.ellipsize(s, new TextPaint(p), width, TextUtils.TruncateAt.MIDDLE).toString();
    }
}
