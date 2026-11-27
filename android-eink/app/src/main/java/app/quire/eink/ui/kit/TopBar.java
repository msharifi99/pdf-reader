package app.quire.eink.ui.kit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayList;

/**
 * 96 px bar: leading back/close icon button (x 14), title at x 92 (Literata 600 28; x 32 without a nav icon),
 * trailing icon buttons at 68 px pitch from the right. Optional 1 px ink bottom rule (reader chrome only).
 */
public class TopBar extends ViewGroup {
    private IconButton nav;
    private String title = "", shown;
    private boolean rule;
    private final ArrayList<IconButton> actions = new ArrayList<>();
    private final Paint p;

    public TopBar(Context c, String title) {
        super(c);
        setWillNotDraw(false);
        setBackgroundDrawable(null);
        p = Ink.paint(c, Ink.T_TITLE);
        this.title = title;
    }

    /** Switch the title to the 36 px display face (library greeting). */
    public TopBar setDisplay() { p.setTextSize(Ink.pxf(Ink.DISPLAY)); shown = null; return this; }
    public TopBar setTitle(String s) { title = s; shown = null; invalidate(); return this; }
    public TopBar setRule(boolean on) { rule = on; invalidate(); return this; }

    /** Leading icon (R.drawable.ic_back / ic_close). */
    public TopBar setNav(int iconRes, View.OnClickListener l) {
        if (nav != null) removeView(nav);
        nav = new IconButton(getContext(), iconRes, l);
        addView(nav);
        shown = null;
        return this;
    }

    /** Trailing icon button; the first added sits at the far right. */
    public IconButton addAction(int iconRes, View.OnClickListener l) {
        IconButton b = new IconButton(getContext(), iconRes, l);
        actions.add(b);
        addView(b);
        shown = null;
        return b;
    }

    @Override protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getMode(ws) == MeasureSpec.UNSPECIFIED ? Ink.screenW() : MeasureSpec.getSize(ws);
        int box = MeasureSpec.makeMeasureSpec(Ink.px(Ink.ICON_BOX), MeasureSpec.EXACTLY);
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).measure(box, box);
        setMeasuredDimension(w, Ink.px(Ink.BAR_H));
        shown = null;
    }

    @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
        int inset = Ink.px(14), box = Ink.px(Ink.ICON_BOX), top = (getHeight() - box) / 2;
        if (nav != null) nav.layout(inset, top, inset + box, top + box);
        int right = getWidth() - inset;
        for (IconButton a : actions) { a.layout(right - box, top, right, top + box); right -= box; }
    }

    @Override protected void onDraw(Canvas c) {
        float x = Ink.px(nav != null ? 92 : Ink.GUTTER);
        if (shown == null) {
            float right = getWidth() - Ink.px(14) - actions.size() * Ink.px(Ink.ICON_BOX) - Ink.px(8);
            shown = Ink.ellipsize(title, p, right - x);
        }
        c.drawText(shown, x, Ink.baseline(p, getHeight() / 2f), p);
        if (rule) Ink.rect(c, 0, getHeight() - Ink.px(1), getWidth(), getHeight(), Ink.INK);
    }
}
