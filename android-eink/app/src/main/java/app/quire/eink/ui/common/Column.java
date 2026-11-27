package app.quire.eink.ui.common;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import app.quire.eink.ui.kit.Ink;

/**
 * Plain vertical stack (no scrolling): children get a gap before them, an optional left inset and width.
 * add(v, gap) = full width; add(v, gap, left, width) with width -1 = rest of the row, -2 = wrap. center() centres wrapped children.
 * All numbers are design px.
 */
public class Column extends ViewGroup {
    private boolean center;

    public Column(Context c) { super(c); setWillNotDraw(true); setBackgroundDrawable(null); }

    public Column center() { center = true; return this; }

    public <T extends View> T add(T v, int gap) { return add(v, gap, 0, center ? -2 : -1); }

    public <T extends View> T add(T v, int gap, int left, int width) {
        v.setTag(new int[]{Ink.px(gap), Ink.px(left), width < 0 ? width : Ink.px(width)});
        addView(v);
        return v;
    }

    @Override protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getMode(ws) == MeasureSpec.UNSPECIFIED ? Ink.screenW() : MeasureSpec.getSize(ws);
        int y = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            int[] g = (int[]) v.getTag();
            int cw = g[2] == -1 ? w - g[1] : g[2];
            int wspec = g[2] == -2 ? MeasureSpec.makeMeasureSpec(w - g[1], MeasureSpec.AT_MOST) : MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY);
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            int hspec = lp != null && lp.height > 0 ? MeasureSpec.makeMeasureSpec(lp.height, MeasureSpec.EXACTLY)
                    : MeasureSpec.makeMeasureSpec(Ink.screenH(), MeasureSpec.AT_MOST);
            v.measure(wspec, hspec);
            y += g[0] + v.getMeasuredHeight();
        }
        setMeasuredDimension(w, y);
    }

    @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
        int y = 0, w = getWidth();
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            int[] g = (int[]) v.getTag();
            y += g[0];
            int x = center && g[1] == 0 ? (w - v.getMeasuredWidth()) / 2 : g[1];
            v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
            y += v.getMeasuredHeight();
        }
    }
}
