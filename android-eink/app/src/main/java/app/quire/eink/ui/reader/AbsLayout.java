package app.quire.eink.ui.reader;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import app.quire.eink.ui.kit.Ink;

/** Absolute layout in design px for sheet content: add(view, x, y, w, h); w or h = -1 wraps. Height is fixed by the constructor. */
final class AbsLayout extends ViewGroup {
    private final int designH;

    AbsLayout(Context c, int designH) { super(c); this.designH = designH; setWillNotDraw(true); }

    <T extends View> T add(T v, int x, int y, int w, int h) { v.setTag(new int[]{x, y, w, h}); addView(v); return v; }

    @Override protected void onMeasure(int ws, int hs) {
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            int[] g = (int[]) v.getTag();
            v.measure(g[2] >= 0 ? MeasureSpec.makeMeasureSpec(Ink.px(g[2]), MeasureSpec.EXACTLY) : MeasureSpec.makeMeasureSpec(Ink.screenW(), MeasureSpec.AT_MOST),
                    g[3] >= 0 ? MeasureSpec.makeMeasureSpec(Ink.px(g[3]), MeasureSpec.EXACTLY) : MeasureSpec.makeMeasureSpec(Ink.screenH(), MeasureSpec.AT_MOST));
        }
        setMeasuredDimension(MeasureSpec.getSize(ws), Ink.px(designH));
    }

    @Override protected void onLayout(boolean c, int l, int t, int r, int b) {
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            int[] g = (int[]) v.getTag();
            int x = Ink.px(g[0]), y = Ink.px(g[1]);
            v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
        }
    }
}
