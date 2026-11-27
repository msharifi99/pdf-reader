package app.quire.eink.ui.common;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import app.quire.eink.ui.kit.Chip;
import app.quire.eink.ui.kit.Ink;

/** Two small layout groups used by sheets: a right-aligned button row and a row of single-select chips. */
public final class Rows {
    private Rows() {}

    /** Buttons right-aligned at the gutter, 16 px apart, 16 px above and below. Add in reading order. */
    public static class Buttons extends ViewGroup {
        public Buttons(Context c) { super(c); setWillNotDraw(true); }

        @Override protected void onMeasure(int ws, int hs) {
            int w = MeasureSpec.getMode(ws) == MeasureSpec.UNSPECIFIED ? Ink.screenW() : MeasureSpec.getSize(ws);
            for (int i = 0; i < getChildCount(); i++)
                getChildAt(i).measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(Ink.px(Ink.BUTTON_H), MeasureSpec.EXACTLY));
            setMeasuredDimension(w, Ink.px(Ink.BUTTON_H + 32));
        }

        @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
            int right = getWidth() - Ink.px(Ink.GUTTER);
            for (int i = getChildCount() - 1; i >= 0; i--) {
                View v = getChildAt(i);
                v.layout(right - v.getMeasuredWidth(), Ink.px(16), right, Ink.px(16) + v.getMeasuredHeight());
                right -= v.getMeasuredWidth() + Ink.px(16);
            }
        }
    }

    /** Chips with 12 px gaps starting at the gutter; one is selected (inverted). */
    public static class Chips extends ViewGroup {
        public interface OnPick { void onPick(int index); }
        private final Chip[] chips;

        public Chips(Context c, String[] labels, int selected, final OnPick l) {
            super(c);
            setWillNotDraw(true);
            chips = new Chip[labels.length];
            for (int i = 0; i < labels.length; i++) {
                final int idx = i;
                chips[i] = new Chip(c, labels[i], new View.OnClickListener() {
                    @Override public void onClick(View v) { select(idx); l.onPick(idx); }
                });
                addView(chips[i]);
            }
            select(selected);
        }

        public void select(int sel) { for (int i = 0; i < chips.length; i++) chips[i].setSelected(i == sel); }

        @Override protected void onMeasure(int ws, int hs) {
            int w = MeasureSpec.getMode(ws) == MeasureSpec.UNSPECIFIED ? Ink.screenW() : MeasureSpec.getSize(ws);
            for (Chip c : chips) c.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(Ink.px(Ink.TARGET), MeasureSpec.EXACTLY));
            setMeasuredDimension(w, Ink.px(Ink.TARGET));
        }

        @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
            int x = Ink.px(Ink.GUTTER);
            for (Chip c : chips) { c.layout(x, 0, x + c.getMeasuredWidth(), c.getMeasuredHeight()); x += c.getMeasuredWidth() + Ink.px(12); }
        }
    }
}
