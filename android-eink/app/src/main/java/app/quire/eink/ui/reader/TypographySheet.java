package app.quire.eink.ui.reader;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;

import app.quire.eink.R;
import app.quire.eink.core.Typography;
import app.quire.eink.ui.kit.BottomSheet;
import app.quire.eink.ui.kit.Ctl;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.InkSwitch;
import app.quire.eink.ui.kit.Label;
import app.quire.eink.ui.kit.Segmented;

/**
 * The Typography bottom sheet (DESIGN 4.8, mockup typography.png), 0, 392, 758 x 632. It owns the current Typography and
 * "This book only" state and reports every change through {@link Callback}; the activity applies it to the Reader and
 * stores it (global default or per book).
 */
public final class TypographySheet {
    public interface Callback {
        /** A value changed (scopeChanged false) or "This book only" was flipped (scopeChanged true, values unchanged). */
        void onChange(Typography t, boolean bookOnly, boolean scopeChanged);
    }

    public final BottomSheet sheet;
    private final Callback cb;
    private Typography t;
    private boolean bookOnly;
    private final FontTiles tiles;
    private final SizeStepper size;
    private final Segmented weight, spacing, margins, align, pub;

    public TypographySheet(final Context c, Typography start, boolean bookOnly, Callback cb) {
        this.t = start; this.bookOnly = bookOnly; this.cb = cb;
        sheet = new BottomSheet(c, "Typography");
        sheet.setMaxHeight(712);
        AbsLayout p = new AbsLayout(c, 638);

        tiles = new FontTiles(c);
        tiles.selected = t.font;
        tiles.listener = new Segmented.OnSelect() {
            @Override public void onSelect(int i) { change(t.withFont(i)); }
        };
        p.add(tiles, 0, 0, 758, 112);

        size = new SizeStepper(c);
        size.listener = new Segmented.OnSelect() {
            @Override public void onSelect(int d) { change(t.withSize(stepSize(t.sizePx, d))); }
        };
        row(p, "Size", size, 141);

        weight = Segmented.text(c, "Regular", "Medium", "Bold");
        weight.setOnSelect(new Segmented.OnSelect() {
            @Override public void onSelect(int i) { change(t.withWeight(i)); }
        });
        row(p, "Weight", weight, 221);

        spacing = Segmented.glyphs(c, lines(4, 7), lines(3, 11), lines(3, 15), lines(2, 22));
        spacing.setOnSelect(new Segmented.OnSelect() {
            @Override public void onSelect(int i) { change(t.withLineSpacing(Typography.LINE_SPACINGS[i])); }
        });
        row(p, "Line spacing", spacing, 301);

        margins = Segmented.glyphs(c, page(22), page(18), page(14), page(10));
        margins.setOnSelect(new Segmented.OnSelect() {
            @Override public void onSelect(int i) { change(t.withMargin(Typography.MARGINS[i])); }
        });
        row(p, "Margins", margins, 381);

        align = new Segmented(c, new AlignCell(c, "Left", false), new AlignCell(c, "Justified", true));
        align.setOnSelect(new Segmented.OnSelect() {
            @Override public void onSelect(int i) { change(t.withAlign(i)); }
        });
        row(p, "Alignment", align, 461);

        pub = Segmented.text(c, "Keep", "Fonts", "All");
        pub.setOnSelect(new Segmented.OnSelect() {
            @Override public void onSelect(int i) { change(t.withPublisherStyles(i)); }
        });
        row(p, "Publisher styles", pub, 541);

        sheet.setContent(p);
        sheet.addAction(R.drawable.ic_refresh, new View.OnClickListener() {
            @Override public void onClick(View v) { change(Typography.DEFAULT); }
        });
        final InkSwitch sw = new InkSwitch(c, bookOnly, new InkSwitch.OnChange() {
            @Override public void onChange(boolean on) { TypographySheet.this.bookOnly = on; TypographySheet.this.cb.onChange(t, on, true); }
        });
        sheet.addTrailing(sw);
        sheet.addTrailing(new Label(c, "This book only", Ink.T_META));
        sync();
    }

    private void row(AbsLayout p, String label, View control, int y) {
        p.add(new Label(p.getContext(), label, Ink.T_BODY), 32, y + 14, -1, 28);
        p.add(control, 326, y, 400, 56);
    }

    /** Applies a changed value: updates the controls and tells the activity. */
    private void change(Typography nt) {
        if (nt.equals(t)) return;
        t = nt;
        sync();
        cb.onChange(t, bookOnly, false);
    }

    private void sync() {
        tiles.selected = t.font;
        tiles.invalidate();
        size.setValue(t.sizePx + " px");
        size.canMinus = indexOf(Typography.SIZES, t.sizePx) > 0;
        size.canPlus = indexOf(Typography.SIZES, t.sizePx) < Typography.SIZES.length - 1;
        size.setCellEnabled(0, size.canMinus);
        size.setCellEnabled(2, size.canPlus);
        boolean medium = t.font == Typography.FONT_LITERATA;   // only Literata ships a face between Regular and Bold
        weight.setCellEnabled(1, medium);
        weight.setSelectedIndex(t.weight == Typography.WEIGHT_MEDIUM && !medium ? Typography.WEIGHT_REGULAR : t.weight);
        spacing.setSelectedIndex(nearest(Typography.LINE_SPACINGS, t.lineSpacing));
        margins.setSelectedIndex(nearestInt(Typography.MARGINS, t.marginPct));
        align.setSelectedIndex(t.align);
        pub.setSelectedIndex(t.publisherStyles);
    }

    // ---- helpers ----

    private static int indexOf(int[] a, int v) { return nearestInt(a, v); }

    private static int nearestInt(int[] a, int v) {
        int best = 0;
        for (int i = 1; i < a.length; i++) if (Math.abs(a[i] - v) < Math.abs(a[best] - v)) best = i;
        return best;
    }

    private static int nearest(float[] a, float v) {
        int best = 0;
        for (int i = 1; i < a.length; i++) if (Math.abs(a[i] - v) < Math.abs(a[best] - v)) best = i;
        return best;
    }

    private static int stepSize(int cur, int dir) {
        int i = Math.max(0, Math.min(Typography.SIZES.length - 1, nearestInt(Typography.SIZES, cur) + dir));
        return Typography.SIZES[i];
    }

    static Segmented.Glyph lines(final int n, final int gap) {
        return new Segmented.Glyph() {
            @Override public void draw(Canvas c, float cx, float cy, int color) {
                float w = Ink.px(32), g = Ink.pxf(gap), y0 = cy - g * (n - 1) / 2f;
                for (int i = 0; i < n; i++) {
                    float y = y0 + i * g;
                    Ink.rect(c, cx - w / 2, y - Ink.px(1), cx + (i == n - 1 && n > 2 ? 0 : w / 2), y + Ink.px(1), color);
                }
            }
        };
    }

    /** A page outline with a text block of the given width (narrower = wider margins). */
    static Segmented.Glyph page(final int block) {
        return new Segmented.Glyph() {
            @Override public void draw(Canvas c, float cx, float cy, int color) {
                float w = Ink.pxf(32), h = Ink.pxf(36);
                Ink.box(c, cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2, Ink.px(3), Ink.px(2), color, 0);
                float bw = Ink.pxf(block);
                for (int i = 0; i < 5; i++) {
                    float y = cy - h / 2 + Ink.pxf(8) + i * Ink.pxf(5);
                    Ink.rect(c, cx - bw / 2f, y, cx + bw / 2f, y + Ink.px(1), color);
                }
            }
        };
    }

    /** "A" in Literata at a size, for the stepper ends. */
    static Segmented.Glyph letterA(final float size) {
        return new Segmented.Glyph() {
            private Paint p;
            @Override public void draw(Canvas c, float cx, float cy, int color) {
                if (p == null) { p = new Paint(Paint.ANTI_ALIAS_FLAG); p.setTypeface(Ink.Typefaces.literata); p.setTextAlign(Paint.Align.CENTER); }
                p.setTextSize(Ink.pxf(size));
                p.setColor(color);
                c.drawText("A", cx, Ink.baseline(p, cy), p);
            }
        };
    }

    /** Alignment cell: a small lines glyph left of the label. */
    private static final class AlignCell implements Segmented.Glyph {
        private final String label;
        private final boolean justify;
        private final Paint p;
        AlignCell(Context c, String label, boolean justify) { this.label = label; this.justify = justify; p = Ink.paint(c, Ink.T_META_MED); }
        @Override public void draw(Canvas c, float cx, float cy, int color) {
            p.setColor(color);
            float tw = p.measureText(label), gw = Ink.pxf(24), gap = Ink.pxf(12), x0 = cx - (gw + gap + tw) / 2f;
            for (int i = 0; i < 4; i++) {
                float y = cy - Ink.pxf(9) + i * Ink.pxf(6), r = justify || i % 2 == 0 ? gw : gw * 0.6f;
                Ink.rect(c, x0, y - Ink.px(1), x0 + r, y + Ink.px(1), color);
            }
            c.drawText(label, x0 + gw + gap, Ink.baseline(p, cy), p);
        }
    }

    // ---- font tiles ----

    /** Four 158 x 112 tiles: "Aa" in the face at 40 px and its name. Selected: 3 px ink border and a 12 px dot (not inverted, so the face stays readable). */
    static final class FontTiles extends Ctl {
        int selected;
        Segmented.OnSelect listener;
        private float downX;
        private final Paint pName, pAa = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Typeface[] faces = new Typeface[4];
        private final String[] names = {"Book’s own", "Literata", "Atkinson", "System serif"};

        FontTiles(Context c) {
            super(c);
            pName = Ink.paint(c, Ink.T_MICRO);
            pName.setTextAlign(Paint.Align.CENTER);
            faces[0] = Ink.Typefaces.literataItalic;
            faces[1] = Ink.Typefaces.literata;
            try { faces[2] = Typeface.createFromAsset(c.getAssets(), "fonts/AtkinsonHyperlegibleNext-Regular.ttf"); } catch (Throwable e) { faces[2] = Typeface.SANS_SERIF; }
            faces[3] = Typeface.SERIF;
            pAa.setTextAlign(Paint.Align.CENTER);
            pAa.setTextSize(Ink.pxf(40));
        }

        private int cellAt(float x) {
            for (int i = 3; i >= 0; i--) if (x >= Ink.px(32 + i * 178)) return i;
            return 0;
        }

        @Override public boolean canPress(float x, float y) { downX = x; return true; }
        @Override public void tap(float x, float y) { if (listener != null) listener.onSelect(cellAt(x)); performClick(); }

        @Override protected void paint(Canvas c, int w, int h, boolean inv) {
            int pressed = inv ? cellAt(downX) : -1;
            for (int i = 0; i < 4; i++) {
                float l = Ink.px(32 + i * 178), r = l + Ink.px(158);
                boolean sel = i == selected, dark = i == pressed;
                int fg = dark ? Ink.PAPER : Ink.INK;
                Ink.box(c, l, 0, r, h, Ink.px(Ink.R_SEG), Ink.px(sel ? 3 : 1), sel ? Ink.INK : Ink.INK2, dark ? Ink.INK : Ink.PAPER);
                if (sel) Ink.circle(c, r - Ink.px(18), Ink.px(18), Ink.px(6), fg, false, 0);
                pAa.setTypeface(faces[i]);
                pAa.setColor(fg);
                c.drawText("Aa", (l + r) / 2f, Ink.baseline(pAa, Ink.pxf(44)), pAa);
                pName.setColor(fg);
                c.drawText(names[i], (l + r) / 2f, Ink.baseline(pName, Ink.pxf(91)), pName);
            }
        }

        @Override protected void onMeasure(int w, int h) { setMeasuredDimension(fit(Ink.screenW(), w), fit(Ink.px(112), h)); }
    }

    // ---- size stepper: small A | "28 px" | large A ----

    static final class SizeStepper extends Segmented {
        Segmented.OnSelect listener;      // gets -1 or +1
        boolean canMinus = true, canPlus = true;
        private String value = "";
        private final Paint pv;

        SizeStepper(Context c) {
            super(c, letterA(15), new Valued(), letterA(26));
            setWeights(1f, 1.4f, 1f);
            pv = Ink.paint(c, Ink.T_META_MED);
            pv.setColor(Ink.INK);
            ((Valued) cells[1]).owner = this;
        }

        void setValue(String s) { value = s; invalidate(); }

        @Override protected boolean selectable(int i) { return i != 1; }
        @Override public void tap(float x, float y) {
            int i = cellAt(x);
            if (i != 1 && listener != null) listener.onSelect(i == 0 ? -1 : 1);
            performClick();
        }

        private static final class Valued implements Segmented.Glyph {
            SizeStepper owner;
            private Paint p;
            @Override public void draw(Canvas c, float cx, float cy, int color) {
                if (owner == null) return;
                if (p == null) { p = owner.pv; p.setTextAlign(Paint.Align.CENTER); }
                p.setColor(Ink.INK);
                c.drawText(owner.value, cx, Ink.baseline(p, cy), p);
            }
        }
    }
}
