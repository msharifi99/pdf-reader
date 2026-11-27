package app.quire.eink.ui.kit;

import android.content.Context;
import android.content.res.AssetManager;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.DisplayMetrics;
import android.view.View;

import app.quire.eink.eink.Epd;

/**
 * Design tokens (DESIGN.md section 2) and the single door to the e-ink refresh API.
 * All sizes below are DESIGN px on the 758-px-wide reference panel; always pass them through {@link #px(float)}.
 */
public final class Ink {
    private Ink() {}

    // ---- grays (2.1). Exact values only. ----
    public static final int INK = 0xFF000000, INK2 = 0xFF555555, GRAY = 0xFFAAAAAA, TINT = 0xFFCCCCCC, PAPER = 0xFFFFFFFF;

    // ---- type scale (2.3), design px ----
    public static final int BADGE = 15, MICRO = 16, META = 18, BODY = 21, LEAD = 24, TITLE = 28, DISPLAY = 36, SUBTITLE = 17;

    // ---- text styles for paint(ctx, style) ----
    public static final int T_BADGE = 0, T_MICRO = 1, T_META = 2, T_META_MED = 3, T_BODY = 4, T_BODY_MED = 5, T_LEAD = 6,
            T_TITLE = 7, T_DISPLAY = 8, T_SUBTITLE = 9, T_TOAST = 10, T_LITERATA = 11, T_LITERATA_ITALIC = 12;

    // ---- spacing / geometry, design px ----
    public static final int GUTTER = 32, TARGET = 64, ICON = 32, ICON_BOX = 68, BAR_H = 96, FOOTER_H = 60, ROW_H = 72,
            ROW_H_SUB = 80, BUTTON_H = 56, CHIP_H = 44, SEG_H = 56, SHEET_HEADER_H = 72, POPOVER_ROW_H = 64, PRESS_SLOP = 16;
    public static final int[] STEPS = {4, 8, 12, 16, 20, 24, 32, 48, 64};
    // radii
    public static final int R_BADGE = 3, R_COVER = 4, R_BUTTON = 6, R_SEG = 8, R_DIALOG = 8;
    // line weights
    public static final int W_HAIR = 1, W_STRONG = 2, HALO = 12;

    // ---- refresh modes for refresh() ----
    /** Black and white only, ~150 ms (pressed state, typing). Always follow with PARTIAL. */
    public static final int FAST = 0;
    /** Normal UI redraw without a flash. */
    public static final int PARTIAL = 1;
    /** Flashing full-panel refresh. */
    public static final int FULL = 2;

    private static final float SCALE;
    private static final int SCREEN_W, SCREEN_H;
    static {
        DisplayMetrics dm = Resources.getSystem().getDisplayMetrics();
        int w = Math.min(dm.widthPixels, dm.heightPixels), h = Math.max(dm.widthPixels, dm.heightPixels);
        SCALE = w / 758f;
        SCREEN_W = w;
        SCREEN_H = h;
    }

    /** Design px to device px (identity on the 758-px reference panel). */
    public static int px(float design) { return Math.round(design * SCALE); }
    public static float pxf(float design) { return design * SCALE; }
    public static int screenW() { return SCREEN_W; }
    public static int screenH() { return SCREEN_H; }

    // ---- refresh ----

    /** Request an e-ink update of the whole view. FAST sets the black/white waveform; callers must follow with PARTIAL. */
    public static void refresh(View v, int mode) { refresh(v, mode, null); }

    /** Same, limited to a rect (view coordinates) for FAST and PARTIAL. FULL always flashes the panel. */
    public static void refresh(View v, int mode, Rect r) {
        if (mode == FULL) { Epd.fullRefresh(v); return; }
        Epd.fastMode(v, mode == FAST);
        if (r == null) v.invalidate(); else v.invalidate(r);
    }

    // ---- typefaces: loaded once ----

    public static final class Typefaces {
        public static Typeface inter, interMedium, literata, literataSemiBold, literataItalic;
        private static boolean loaded;
        public static synchronized void load(Context c) {
            if (loaded) return;
            AssetManager am = c.getApplicationContext().getAssets();
            inter = Typeface.createFromAsset(am, "fonts/Inter-Regular.ttf");
            interMedium = Typeface.createFromAsset(am, "fonts/Inter-Medium.ttf");
            literata = Typeface.createFromAsset(am, "fonts/Literata-Regular.ttf");
            literataSemiBold = Typeface.createFromAsset(am, "fonts/Literata-SemiBold.ttf");
            literataItalic = Typeface.createFromAsset(am, "fonts/Literata-Italic.ttf");
            loaded = true;
        }
    }

    /** A new antialiased Paint for a text style (token size, face, default color). Make once per view, not per draw. */
    public static Paint paint(Context c, int style) {
        Typefaces.load(c);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Typeface tf = Typefaces.inter;
        int size = BODY, color = INK;
        switch (style) {
            case T_BADGE: tf = Typefaces.interMedium; size = BADGE; color = INK2; break;
            case T_MICRO: size = MICRO; break;
            case T_META: size = META; color = INK2; break;
            case T_META_MED: tf = Typefaces.interMedium; size = META; break;
            case T_BODY: break;
            case T_BODY_MED: tf = Typefaces.interMedium; break;
            case T_LEAD: tf = Typefaces.interMedium; size = LEAD; break;
            case T_TITLE: tf = Typefaces.literataSemiBold; size = TITLE; break;
            case T_DISPLAY: tf = Typefaces.literataSemiBold; size = DISPLAY; break;
            case T_SUBTITLE: size = SUBTITLE; color = INK2; break;
            case T_TOAST: size = 19; color = PAPER; break;
            case T_LITERATA: tf = Typefaces.literata; break;
            case T_LITERATA_ITALIC: tf = Typefaces.literataItalic; break;
        }
        p.setTypeface(tf);
        p.setTextSize(pxf(size));
        p.setColor(color);
        return p;
    }

    // ---- drawing helpers (UI thread only; they share scratch objects) ----

    private static final Paint FILL = new Paint(Paint.ANTI_ALIAS_FLAG), LINE = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF R = new RectF();
    static { LINE.setStyle(Paint.Style.STROKE); }

    /** Fill a (rounded) rect, then stroke a border of width w INSIDE the bounds. rad/w in device px; fill 0 = none. */
    public static void box(Canvas c, float l, float t, float r, float b, float rad, float w, int stroke, int fill) {
        if (fill != 0) {
            FILL.setColor(fill);
            R.set(l, t, r, b);
            if (rad > 0) c.drawRoundRect(R, rad, rad, FILL); else c.drawRect(R, FILL);
        }
        if (w > 0) {
            LINE.setColor(stroke);
            LINE.setStrokeWidth(w);
            R.set(l + w / 2, t + w / 2, r - w / 2, b - w / 2);
            float rr = Math.max(0, rad - w / 2);
            if (rr > 0) c.drawRoundRect(R, rr, rr, LINE); else c.drawRect(R, LINE);
        }
    }

    public static void rect(Canvas c, float l, float t, float r, float b, int color) {
        FILL.setColor(color);
        c.drawRect(l, t, r, b, FILL);
    }

    public static void circle(Canvas c, float cx, float cy, float r, int color, boolean stroke, float w) {
        Paint p = stroke ? LINE : FILL;
        p.setColor(color);
        if (stroke) p.setStrokeWidth(w);
        c.drawCircle(cx, cy, r, p);
    }

    /** Baseline y so that text is vertically centred on cy. */
    public static float baseline(Paint p, float cy) {
        Paint.FontMetrics fm = p.getFontMetrics();
        return cy - (fm.ascent + fm.descent) / 2f;
    }

    /** Text drawn with extra tracking (letterSpacing needs API 21). Used for badges. */
    public static void drawTracked(Canvas c, String s, float x, float y, Paint p, float track) {
        for (int i = 0; i < s.length(); i++) {
            c.drawText(s, i, i + 1, x, y, p);
            x += p.measureText(s, i, i + 1) + track;
        }
    }

    /** Uppercase badge text ("CONTINUE READING") at x, baseline y. Paint from paint(ctx, T_BADGE). */
    public static void drawBadge(Canvas c, String s, float x, float y, Paint p) {
        drawTracked(c, s.toUpperCase(), x, y, p, 0.08f * p.getTextSize());
    }

    /** Ellipsize on layout, not per draw. */
    public static String ellipsize(String s, Paint p, float width) {
        if (s == null) return "";
        return android.text.TextUtils.ellipsize(s, new android.text.TextPaint(p), width, android.text.TextUtils.TruncateAt.END).toString();
    }
}
