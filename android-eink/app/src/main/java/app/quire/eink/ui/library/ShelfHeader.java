package app.quire.eink.ui.library;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.view.ViewGroup;

import app.quire.eink.R;
import app.quire.eink.ui.kit.Chip;
import app.quire.eink.ui.kit.Ctl;
import app.quire.eink.ui.kit.Icons;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.Segmented;

/** Shelf header (DESIGN 4.1): collection picker "All books . 42 v", sort chip, grid/list segmented control. 64 px tall. */
final class ShelfHeader extends ViewGroup {
    interface Listener { void onPicker(); void onSort(); void onMode(boolean grid); }

    static final int H = 64;
    private final Picker picker;
    private final Chip sort;
    private final Segmented mode;

    ShelfHeader(Context c, final Listener l) {
        super(c);
        setWillNotDraw(true);
        picker = new Picker(c);
        picker.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { l.onPicker(); } });
        sort = new Chip(c, "Recent", R.drawable.ic_sort, new View.OnClickListener() { @Override public void onClick(View v) { l.onSort(); } });
        mode = Segmented.icons(c, R.drawable.ic_grid, R.drawable.ic_list);
        mode.setOnSelect(new Segmented.OnSelect() { @Override public void onSelect(int i) { l.onMode(i == 0); } });
        addView(picker);
        addView(sort);
        addView(mode);
    }

    void set(String name, int count, String sortLabel, boolean grid) {
        picker.set(name, count);
        sort.setLabel(sortLabel);
        mode.setSelectedIndex(grid ? 0 : 1);
    }

    @Override protected void onMeasure(int ws, int hs) {
        int w = Ink.screenW();
        picker.measure(MeasureSpec.makeMeasureSpec(Ink.px(340), MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(Ink.px(Ink.TARGET), MeasureSpec.EXACTLY));
        sort.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(Ink.px(Ink.TARGET), MeasureSpec.EXACTLY));
        mode.measure(MeasureSpec.makeMeasureSpec(Ink.px(120), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(Ink.px(44), MeasureSpec.EXACTLY));
        setMeasuredDimension(w, Ink.px(H));
    }

    @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
        picker.layout(Ink.px(24), 0, Ink.px(24) + picker.getMeasuredWidth(), Ink.px(H));
        int mx = Ink.px(726 - 120);
        mode.layout(mx, Ink.px(10), mx + Ink.px(120), Ink.px(54));
        int cx = mx - Ink.px(12) - sort.getMeasuredWidth();
        sort.layout(cx, 0, cx + sort.getMeasuredWidth(), Ink.px(H));
    }

    private static final class Picker extends Ctl {
        private String name = "All books", count = "";
        private final Paint pName, pCount;

        Picker(Context c) {
            super(c);
            pName = Ink.paint(c, Ink.T_BODY_MED);
            pCount = Ink.paint(c, Ink.T_BODY);
            pCount.setColor(Ink.INK2);
        }

        void set(String n, int cnt) { name = n; count = " · " + cnt; requestLayout(); invalidate(); }

        @Override protected void onMeasure(int w, int h) {
            float cw = pCount.measureText(count), chev = Ink.px(24 + 8), pad = Ink.px(8);
            int max = MeasureSpec.getMode(w) == MeasureSpec.UNSPECIFIED ? Ink.px(340) : MeasureSpec.getSize(w);
            float nameW = Math.min(pName.measureText(name), max - cw - chev - 2 * pad);
            setMeasuredDimension(Math.round(nameW + cw + chev + 2 * pad), Ink.px(Ink.TARGET));
        }

        @Override protected void paint(Canvas c, int w, int h, boolean inv) {
            float pad = Ink.px(8), cw = pCount.measureText(count), chev = Ink.px(24 + 8);
            if (inv) Ink.box(c, 0, Ink.px(8), w, h - Ink.px(8), Ink.px(Ink.R_BUTTON), 0, 0, Ink.INK);
            int fg = inv ? Ink.PAPER : Ink.INK;
            pName.setColor(fg);
            pCount.setColor(inv ? Ink.PAPER : Ink.INK2);
            String n = Ink.ellipsize(name, pName, w - cw - chev - 2 * pad);
            c.drawText(n, pad, Ink.baseline(pName, h / 2f), pName);
            c.drawText(count, pad + pName.measureText(n), Ink.baseline(pCount, h / 2f), pCount);
            Icons.draw(c, getContext(), R.drawable.ic_chev_down, w - pad - Ink.px(12), h / 2f, fg, Ink.px(24));
        }
    }
}
