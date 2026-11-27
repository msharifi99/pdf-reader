package app.quire.eink.ui.library;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.text.Layout;
import android.text.StaticLayout;

import app.quire.eink.R;
import app.quire.eink.core.Book;
import app.quire.eink.ui.common.Fmt;
import app.quire.eink.ui.common.Txt;
import app.quire.eink.ui.kit.Icons;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.ProgressBar;

/**
 * Draws a book cover at any size: the extracted bitmap (ALPHA_8, drawn with a black Paint on paper), a generated
 * typographic cover (4 variants picked by book id), a plain tint plate while the cover is still being extracted, or the
 * dashed "File not found" box. UI thread only (shared scratch objects).
 */
final class CoverArt {
    private CoverArt() {}

    private static final Paint BLACK = new Paint(Paint.FILTER_BITMAP_FLAG);
    private static final Paint DASH = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint BADGE = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Rect SRC = new Rect(), DST = new Rect();
    private static final RectF RF = new RectF();
    private static Paint pFound, pTitleItalic, pTitle, pAuthor;
    /** Generated-cover title layouts, by book id and width (tiles redraw on every page turn: no layout per draw). */
    private static final android.util.LruCache<Long, Object[]> LAYS = new android.util.LruCache<>(48);

    static void draw(Canvas c, Context ctx, Book b, Bitmap bmp, boolean noCover, float l, float t, float w, float h,
                     boolean badge, boolean strip) {
        float r = Ink.px(Ink.R_COVER);
        if (b.missing) {
            missing(c, ctx, l, t, w, h);
            return;
        }
        if (bmp != null) {
            Ink.rect(c, l, t, l + w, t + h, Ink.PAPER);
            int bw = bmp.getWidth(), bh = bmp.getHeight();
            float dr = w / h, sr = bw / (float) bh;
            if (dr < sr) { int sw = Math.round(bh * dr); SRC.set((bw - sw) / 2, 0, (bw - sw) / 2 + sw, bh); }
            else { int sh = Math.round(bw / dr); SRC.set(0, (bh - sh) / 2, bw, (bh - sh) / 2 + sh); }
            DST.set(Math.round(l), Math.round(t), Math.round(l + w), Math.round(t + h));
            c.drawBitmap(bmp, SRC, DST, BLACK);
        } else if (noCover) {
            generated(c, ctx, b, l, t, w, h);
        } else {
            Ink.box(c, l, t, l + w, t + h, r, 0, 0, Ink.TINT);
        }
        if (strip && b.isStarted()) ProgressBar.drawCoverStrip(c, l, t + h, w, b.fraction);
        Ink.box(c, l, t, l + w, t + h, r, Ink.px(1), Ink.INK, 0);
        if (badge) badge(c, Fmt.format(b.format), l + Ink.px(8), t + Ink.px(8));
    }

    /** Paper box with a 1 px ink border, Inter 500 13 caps. */
    private static void badge(Canvas c, String text, float x, float y) {
        if (BADGE.getTypeface() == null || BADGE.getTextSize() < 2) {
            BADGE.setTypeface(Ink.Typefaces.interMedium);
            BADGE.setTextSize(Ink.pxf(13));
        }
        float tw = BADGE.measureText(text), bw = tw + Ink.px(12), bh = Ink.px(24);
        Ink.box(c, x, y, x + bw, y + bh, Ink.px(Ink.R_BADGE), Ink.px(1), Ink.INK, Ink.PAPER);
        BADGE.setColor(Ink.INK);
        c.drawText(text, x + Ink.px(6), Ink.baseline(BADGE, y + bh / 2f), BADGE);
    }

    private static void missing(Canvas c, Context ctx, float l, float t, float w, float h) {
        Ink.rect(c, l, t, l + w, t + h, Ink.PAPER);
        if (DASH.getPathEffect() == null) {
            DASH.setStyle(Paint.Style.STROKE);
            DASH.setStrokeWidth(Ink.pxf(2));
            DASH.setColor(Ink.INK2);
            DASH.setPathEffect(new DashPathEffect(new float[]{Ink.pxf(6), Ink.pxf(4)}, 0));
        }
        float in = Ink.pxf(1);
        RF.set(l + in, t + in, l + w - in, t + h - in);
        c.drawRoundRect(RF, Ink.pxf(4), Ink.pxf(4), DASH);
        float cx = l + w / 2f;
        if (w < Ink.px(100)) { Icons.draw(c, ctx, R.drawable.ic_info, cx, t + h / 2f, Ink.INK2, Math.round(w * 0.4f)); return; }
        float cy = t + h * 0.4f;
        Icons.draw(c, ctx, R.drawable.ic_info, cx, cy, Ink.INK2);
        if (pFound == null) { pFound = Ink.paint(ctx, Ink.T_MICRO); pFound.setColor(Ink.INK2); pFound.setTextAlign(Paint.Align.CENTER); }
        c.drawText("File not", cx, Ink.baseline(pFound, cy + Ink.pxf(38)), pFound);
        c.drawText("found", cx, Ink.baseline(pFound, cy + Ink.pxf(60)), pFound);
    }

    /** Typographic cover, same idea as the desktop's. All sizes in "units" = design px at the 144 px reference width. */
    private static void generated(Canvas c, Context ctx, Book b, float l, float t, float w, float h) {
        float u = Ink.pxf(1) * (w / Ink.px(144));
        int v = (int) (((b.id * 2654435761L) >>> 8) & 3);
        boolean dark = v == 1 || v == 3;
        int plate = v == 0 ? Ink.PAPER : v == 1 ? Ink.INK : v == 2 ? Ink.TINT : Ink.INK2;
        int fg = dark ? Ink.PAPER : Ink.INK;
        Ink.rect(c, l, t, l + w, t + h, plate);
        float cx = l + w / 2f;
        if (v != 3) {
            Ink.box(c, l + 10 * u, t + 10 * u, l + w - 10 * u, t + h - 10 * u, 0, Math.max(1, 2 * u), fg, 0);
            if (v != 2) Ink.box(c, l + 15 * u, t + 15 * u, l + w - 15 * u, t + h - 15 * u, 0, Math.max(1, u), dark ? Ink.PAPER : Ink.INK2, 0);
        } else {
            float cy = t + 50 * u;
            Ink.circle(c, cx, cy, 25 * u, Ink.PAPER, true, Math.max(1, 2 * u));
            Ink.circle(c, cx, cy, 16 * u, Ink.INK, false, 0);
        }
        float pad = 24 * u, aw = w - 2 * pad;
        if (pTitle == null) {
            pTitleItalic = Ink.paint(ctx, Ink.T_LITERATA_ITALIC);
            pTitle = Ink.paint(ctx, Ink.T_TITLE);
            pAuthor = Ink.paint(ctx, Ink.T_BADGE);
        }
        Long key = b.id * 4096 + Math.round(w);
        Object[] e = LAYS.get(key);
        StaticLayout lay;
        if (e != null && b.title.equals(e[0])) lay = (StaticLayout) e[1];
        else {
            // each layout gets its own paint copy: the cached layouts keep a reference to it
            Paint tp = new Paint(v < 2 ? pTitleItalic : pTitle);
            tp.setTextSize((v == 3 ? 18 : 22) * u);
            lay = Txt.wrap(b.title, tp, Math.round(aw), v == 3 ? 3 : 4, Layout.Alignment.ALIGN_CENTER, 1.1f);
            LAYS.put(key, new Object[]{b.title, lay});
        }
        float top = t + (v == 3 ? 88 : 34) * u;
        c.save();
        c.clipRect(l, t, l + w, t + h);
        c.translate(l + pad, top);
        lay.getPaint().setColor(fg);
        lay.draw(c);
        c.restore();
        if (b.author.length() > 0) {
            Paint ap = pAuthor;
            ap.setTextSize(Math.max(5, 10 * u));
            ap.setColor(fg);
            String a = b.author.toUpperCase();
            float tr = 0.16f * ap.getTextSize();
            while (a.length() > 3 && ap.measureText(a) + tr * (a.length() - 1) > aw) a = a.substring(0, a.length() - 2) + "…";
            float tw = ap.measureText(a) + tr * (a.length() - 1);
            Ink.drawTracked(c, a, cx - tw / 2f, t + (v == 3 ? 178 : 160) * u, ap, tr);
        }
    }
}
