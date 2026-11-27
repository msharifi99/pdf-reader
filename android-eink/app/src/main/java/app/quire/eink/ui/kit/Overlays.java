package app.quire.eink.ui.kit;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Handler;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import java.util.ArrayList;

import app.quire.eink.eink.Keys;

/**
 * In-window overlay stack for one Activity (sheets, dialogs, popovers, toast). Not android.app.Dialog: a Dialog is
 * a second window (own surface, own refresh, window animations and dim to switch off); a view in a FrameLayout above
 * the content is one redraw and one known rect to refresh. The layer takes touches only while an overlay is open.
 *
 * Wire-up in an Activity: {@code onBackPressed: if (!overlays.back()) ...}, {@code onKeyDown: if (overlays.eatsKey(code)) return true}
 * (KitActivity does both).
 */
public final class Overlays {
    public static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final long TOAST_MS = 4000;

    private static final class Entry {
        View v; boolean outsideCloses; Runnable onClose;
    }

    private final Activity act;
    private final ArrayList<Entry> stack = new ArrayList<>();
    private final Handler h = new Handler();
    private Layer layer;
    private ToastView toast;
    private final Runnable hideToast = new Runnable() { @Override public void run() { dismissToast(); } };

    public Overlays(Activity a) { act = a; }

    public boolean isOpen() { return !stack.isEmpty(); }

    /** Hardware page keys do nothing while an overlay is up (DESIGN 2.6). */
    public boolean eatsKey(int keyCode) { return isOpen() && (Keys.pageDelta(keyCode) != 0); }

    /** BACK: closes the top overlay (popover, then sheet or dialog). Returns false if none was open. */
    public boolean back() {
        if (stack.isEmpty()) return false;
        pop(stack.get(stack.size() - 1).v, false);
        return true;
    }

    /**
     * Show v above everything and PARTIAL-refresh its rect. gravity + margins place it (mx = left or right margin by
     * gravity, my = top or bottom); w/h are px or MATCH/WRAP. Returns the rect shown.
     */
    public Rect push(View v, int gravity, int mx, int my, int w, int h, boolean outsideCloses, Runnable onClose) {
        ensureLayer();
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h, gravity);
        int hg = gravity & Gravity.HORIZONTAL_GRAVITY_MASK, vg = gravity & Gravity.VERTICAL_GRAVITY_MASK;
        if ((hg & Gravity.RIGHT) == Gravity.RIGHT) lp.rightMargin = mx; else if (hg != Gravity.CENTER_HORIZONTAL) lp.leftMargin = mx;
        if (vg == Gravity.BOTTOM) lp.bottomMargin = my; else if (vg == Gravity.TOP) lp.topMargin = my;
        Entry e = new Entry();
        e.v = v; e.outsideCloses = outsideCloses; e.onClose = onClose;
        stack.add(e);
        layer.setVisibility(View.VISIBLE);
        layer.addView(v, lp);
        Rect r = predict(v, gravity, lp);
        Ink.refresh(decor(), Ink.PARTIAL, r);
        return r;
    }

    /** Close v and anything above it. full = FULL refresh (content under it changed) instead of PARTIAL of its rect. */
    public void pop(View v, boolean full) {
        int i = indexOf(v);
        if (i < 0) return;
        Rect r = bounds(v);
        ArrayList<Runnable> closers = new ArrayList<>();
        for (int k = stack.size() - 1; k >= i; k--) {
            Entry e = stack.remove(k);
            Rect b = bounds(e.v);
            if (b != null) { if (r == null) r = b; else r.union(b); }
            layer.removeView(e.v);
            if (e.onClose != null) closers.add(e.onClose);
        }
        syncLayer();
        if (full) Ink.refresh(decor(), Ink.FULL); else Ink.refresh(decor(), Ink.PARTIAL, r);
        for (Runnable c : closers) c.run();
    }

    /** Toast: one at a time, 4 s, region repainted PARTIAL afterwards. Not modal. */
    public void toast(String text) { toast(text, null, null); }

    /** A toast with one action at its right ("Undo"), shown 8 s; tapping it runs the action and closes the toast. */
    public void toast(String text, String action, final Runnable onAction) {
        ensureLayer();
        dismissToast();
        toast = new ToastView(act, text, action);
        if (onAction != null) toast.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dismissToast(); onAction.run(); }
        });
        layer.setVisibility(View.VISIBLE);
        int w = Math.min(Ink.px(662), toast.maxWidth());
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, Ink.px(56), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lp.topMargin = Ink.px(872);
        layer.addView(toast, lp);
        Rect r = new Rect((Ink.screenW() - w) / 2, Ink.px(872), (Ink.screenW() + w) / 2, Ink.px(928));
        Ink.refresh(decor(), Ink.PARTIAL, r);
        h.postDelayed(hideToast, onAction != null ? 2 * TOAST_MS : TOAST_MS);
    }

    private void dismissToast() {
        h.removeCallbacks(hideToast);
        if (toast == null) return;
        Rect r = bounds(toast);
        layer.removeView(toast);
        toast = null;
        syncLayer();
        Ink.refresh(decor(), Ink.PARTIAL, r);
    }

    // ---- internals ----

    private View decor() { return act.getWindow().getDecorView(); }

    private void ensureLayer() {
        if (layer == null) layer = new Layer(act);
        if (layer.getParent() == null) act.addContentView(layer, new ViewGroup.LayoutParams(MATCH, MATCH));
    }

    private void syncLayer() { if (stack.isEmpty() && toast == null && layer != null) layer.setVisibility(View.GONE); }

    private int indexOf(View v) {
        for (int i = 0; i < stack.size(); i++) if (stack.get(i).v == v) return i;
        return -1;
    }

    private static Rect bounds(View v) {
        if (v == null || v.getWidth() == 0) return null;
        return new Rect(v.getLeft(), v.getTop(), v.getRight(), v.getBottom());
    }

    /** Where FrameLayout will put v: measure now (before the first layout pass) so we can refresh exactly that rect. */
    private Rect predict(View v, int gravity, FrameLayout.LayoutParams lp) {
        int sw = Ink.screenW(), sh = Ink.screenH();
        int cw = sw - lp.leftMargin - lp.rightMargin, ch = sh - lp.topMargin - lp.bottomMargin;
        v.measure(lp.width == MATCH ? View.MeasureSpec.makeMeasureSpec(cw, View.MeasureSpec.EXACTLY)
                        : lp.width == WRAP ? View.MeasureSpec.makeMeasureSpec(cw, View.MeasureSpec.AT_MOST)
                        : View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY),
                lp.height == MATCH ? View.MeasureSpec.makeMeasureSpec(ch, View.MeasureSpec.EXACTLY)
                        : lp.height == WRAP ? View.MeasureSpec.makeMeasureSpec(ch, View.MeasureSpec.AT_MOST)
                        : View.MeasureSpec.makeMeasureSpec(lp.height, View.MeasureSpec.EXACTLY));
        Rect out = new Rect();
        Gravity.apply(gravity, v.getMeasuredWidth(), v.getMeasuredHeight(),
                new Rect(lp.leftMargin, lp.topMargin, sw - lp.rightMargin, sh - lp.bottomMargin), out);
        return out;
    }

    /** Full-screen transparent host. Modal while overlays are open: swallows touches, taps outside close the top one. */
    private final class Layer extends FrameLayout {
        Layer(Context c) { super(c); setVisibility(View.GONE); setWillNotDraw(true); }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (stack.isEmpty()) return false;   // toast only: let touches through to the content
            if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                Entry top = stack.get(stack.size() - 1);
                int x = (int) e.getX(), y = (int) e.getY();
                if (top.outsideCloses && !(x >= top.v.getLeft() && x < top.v.getRight() && y >= top.v.getTop() && y < top.v.getBottom()))
                    pop(top.v, false);
            }
            return true;
        }
    }

    /** Ink box, paper text, radius 8. */
    private static final class ToastView extends View {
        private final String text, action;
        private final android.graphics.Paint p, pa;
        ToastView(Context c, String text, String action) {
            super(c); this.text = text; this.action = action;
            p = Ink.paint(c, Ink.T_TOAST); p.setTextAlign(android.graphics.Paint.Align.CENTER);
            pa = Ink.paint(c, Ink.T_TOAST); pa.setFakeBoldText(true); pa.setUnderlineText(true); pa.setTextAlign(android.graphics.Paint.Align.RIGHT);
        }
        private int actionW() { return action == null ? 0 : Math.round(pa.measureText(action)) + Ink.px(32); }
        int maxWidth() { return Math.round(p.measureText(text)) + 2 * Ink.px(24) + actionW(); }
        @Override protected void onDraw(Canvas c) {
            Ink.box(c, 0, 0, getWidth(), getHeight(), Ink.px(8), 0, 0, Ink.INK);
            int aw = actionW();
            c.drawText(Ink.ellipsize(text, p, getWidth() - 2 * Ink.px(24) - aw), (getWidth() - aw) / 2f, Ink.baseline(p, getHeight() / 2f), p);
            if (action != null) c.drawText(action, getWidth() - Ink.px(24), Ink.baseline(pa, getHeight() / 2f), pa);
        }
    }
}
