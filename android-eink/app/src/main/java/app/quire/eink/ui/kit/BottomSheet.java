package app.quire.eink.ui.kit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayList;

import app.quire.eink.R;

/**
 * Full-width sheet anchored at the bottom: 2 px ink top rule, 72 px header (title Literata 600 28 at x 32, trailing
 * controls right-aligned), then your content view. Height = header + content (max 760 px). Closed by BACK, a tap above
 * it, or a trailing control calling close(). Close repaints PARTIAL; pass fullOnClose=true when the page under it changed.
 */
public class BottomSheet extends ViewGroup {
    private String title;
    private View content;
    private final ArrayList<View> trailing = new ArrayList<>();
    private final Paint p;
    private Overlays host;
    private Runnable onClose;
    private boolean fullOnClose;
    private int maxH = 760;

    public BottomSheet(Context c, String title) {
        super(c);
        this.title = title;
        setWillNotDraw(false);
        setBackgroundDrawable(null);
        p = Ink.paint(c, Ink.T_TITLE);
    }

    public BottomSheet setContent(View v) {
        if (content != null) removeView(content);
        content = v;
        addView(v);
        requestLayout();
        return this;
    }

    public BottomSheet setMaxHeight(int designPx) { maxH = designPx; return this; }
    public BottomSheet setFullRefreshOnClose(boolean on) { fullOnClose = on; return this; }
    public BottomSheet setOnClose(Runnable r) { onClose = r; return this; }
    public BottomSheet setTitle(String s) { title = s; invalidate(); return this; }

    /** Trailing header control, far right first. IconButton is 68 px; other views keep their size. */
    public BottomSheet addTrailing(View v) { trailing.add(v); addView(v); requestLayout(); return this; }
    public IconButton addAction(int iconRes, View.OnClickListener l) {
        IconButton b = new IconButton(getContext(), iconRes, l);
        addTrailing(b);
        return b;
    }
    /** Trailing close icon. */
    public BottomSheet addClose() {
        addAction(R.drawable.ic_close, new View.OnClickListener() { @Override public void onClick(View v) { close(); } });
        return this;
    }

    public void show(Overlays o) {
        host = o;
        o.push(this, Gravity.BOTTOM | Gravity.LEFT, 0, 0, Overlays.MATCH, Overlays.WRAP, true, onClose);
    }

    public void close() { if (host != null) host.pop(this, fullOnClose); }

    private int headerH() { return Ink.px(Ink.W_STRONG + Ink.SHEET_HEADER_H); }

    @Override protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getMode(ws) == MeasureSpec.UNSPECIFIED ? Ink.screenW() : MeasureSpec.getSize(ws);
        for (View t : trailing) t.measure(MeasureSpec.makeMeasureSpec(w / 2, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(Ink.px(Ink.SHEET_HEADER_H), MeasureSpec.AT_MOST));
        int ch = 0;
        if (content != null) {
            content.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(Math.max(0, Ink.px(maxH) - headerH()), MeasureSpec.AT_MOST));
            ch = content.getMeasuredHeight();
        }
        setMeasuredDimension(w, headerH() + ch);
    }

    @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
        int right = getWidth() - Ink.px(14), mid = Ink.px(Ink.W_STRONG) + Ink.px(Ink.SHEET_HEADER_H) / 2;
        for (View v : trailing) {
            int w = v.getMeasuredWidth(), h = v.getMeasuredHeight();
            v.layout(right - w, mid - h / 2, right, mid + h / 2);
            right -= w + Ink.px(8);
        }
        if (content != null) content.layout(0, headerH(), getWidth(), headerH() + content.getMeasuredHeight());
    }

    @Override protected void onDraw(Canvas c) {
        Ink.rect(c, 0, 0, getWidth(), getHeight(), Ink.PAPER);
        Ink.rect(c, 0, 0, getWidth(), Ink.px(Ink.W_STRONG), Ink.INK);
        float mid = Ink.px(Ink.W_STRONG) + Ink.px(Ink.SHEET_HEADER_H) / 2f;
        c.drawText(title, Ink.px(Ink.GUTTER), Ink.baseline(p, mid), p);
    }
}
