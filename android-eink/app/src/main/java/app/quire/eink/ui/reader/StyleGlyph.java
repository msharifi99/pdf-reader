package app.quire.eink.ui.reader;

import android.graphics.Canvas;
import android.graphics.Paint;

import app.quire.eink.ui.kit.Ink;

/** "Ab" drawn in one of the four highlight styles (DESIGN 4.10): 0 fill, 1 underline, 2 dashed, 3 margin bar. */
final class StyleGlyph {
    private StyleGlyph() {}

    static final String[] NAMES = {"Fill", "Underline", "Dashed", "Margin bar"};

    /** p = Literata paint at the size wanted; the glyph is centred on (cx, cy). fg = text colour (paper when drawn inverted). */
    static void draw(Canvas c, Paint p, int style, float cx, float cy, int fg, boolean inv) {
        float tw = p.measureText("Ab"), s = p.getTextSize(), base = Ink.baseline(p, cy);
        float l = cx - tw / 2f, r = cx + tw / 2f, top = cy - s * 0.72f, bot = cy + s * 0.55f;
        int line = inv ? Ink.PAPER : Ink.INK;
        if (style == 0) Ink.rect(c, l - Ink.px(5), top, r + Ink.px(5), bot, inv ? Ink.INK2 : Ink.TINT);
        else if (style == 1) Ink.rect(c, l, base + s * 0.18f, r, base + s * 0.18f + Ink.px(3), line);
        else if (style == 2) {
            float y = base + s * 0.18f;
            for (float x = l; x < r; x += Ink.px(14)) Ink.rect(c, x, y, Math.min(r, x + Ink.px(8)), y + Ink.px(3), line);
        } else if (style == 3) Ink.rect(c, l - Ink.px(10), top, l - Ink.px(5), bot, line);
        p.setColor(fg);
        c.drawText("Ab", l, base, p);
    }
}
