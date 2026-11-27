package app.quire.eink.ui.kit;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.util.SparseArray;

/** The 32 px PNG icons (R.drawable.ic_*), drawn centred in a target in any gray token. Bitmaps and filters are cached. */
public final class Icons {
    private Icons() {}
    private static final SparseArray<Bitmap> BMP = new SparseArray<>();
    private static final SparseArray<PorterDuffColorFilter> FILTERS = new SparseArray<>();
    private static final Paint P = new Paint(Paint.FILTER_BITMAP_FLAG);
    private static final Rect DST = new Rect();

    private static Bitmap bitmap(Context c, int res) {
        Bitmap b = BMP.get(res);
        if (b == null) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inScaled = false;
            b = BitmapFactory.decodeResource(c.getResources(), res, o);
            BMP.put(res, b);
        }
        return b;
    }

    /** Draw icon res centred on (cx, cy) at 32 design px. color: Ink.INK, Ink.PAPER (inverted) or Ink.GRAY (disabled). */
    public static void draw(Canvas cv, Context c, int res, float cx, float cy, int color) {
        draw(cv, c, res, cx, cy, color, Ink.px(Ink.ICON));
    }

    public static void draw(Canvas cv, Context c, int res, float cx, float cy, int color, int size) {
        Bitmap b = bitmap(c, res);
        PorterDuffColorFilter f = null;
        if (color != Ink.INK) {
            f = FILTERS.get(color);
            if (f == null) { f = new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN); FILTERS.put(color, f); }
        }
        P.setColorFilter(f);
        int l = Math.round(cx - size / 2f), t = Math.round(cy - size / 2f);
        DST.set(l, t, l + size, t + size);
        cv.drawBitmap(b, null, DST, P);
    }
}
