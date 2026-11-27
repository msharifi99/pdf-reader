package app.quire.eink.ui.reader;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.os.Handler;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import app.quire.eink.annot.PageMarks;
import app.quire.eink.eink.Epd;
import app.quire.eink.eink.Refresh;

/**
 * The page: blits one bitmap, plus the status line, the bookmark dog-ear, a calm notice ("Laying out...") and
 * an error message. No animation. Tap zones per DESIGN.md 4.5. All calls on the UI thread.
 */
public final class PageView extends View {
    public static final int ZONES_LEFT_THIRD = 0, ZONES_HALVES = 1, ZONES_TOP_BOTTOM = 2;

    public interface Listener {
        /** Return true to consume a tap before zone handling (E5: link under the finger). */
        boolean onTap(float x, float y);
        void onTurn(int delta);
        void onCenterTap();
        void onBookmarkTap();
        void onLongPress(float x, float y);
        /** Finger moves after a long press (E6 selection handles); up = finger lifted. */
        void onLongPressDrag(float x, float y, boolean up);
        /** Tap while an error message is showing. */
        void onMessageTap();
        /** E6: a selection handle (0 = start, 1 = end) is dragged; up = finger lifted. */
        void onHandleDrag(int which, float x, float y, boolean up);
        /** E6: a tap while interceptTaps is set (selection or popover up): dismiss it. */
        void onOverlayTap();
    }

    // plain settings
    public int zoneLayout = ZONES_LEFT_THIRD;
    public boolean mirror = false;          // flips left/right (left-handed); no effect on top/bottom
    public boolean swapPageKeys = false;    // read by the activity's key handler
    public Listener listener;
    public final Refresh refresh = new Refresh();
    /** E6: while true a tap only calls Listener.onOverlayTap (a selection or popover is up). */
    public boolean interceptTaps;

    // content
    private Bitmap bmp;
    private String statusLeft, statusRight, notice, msgTitle, msgBody;
    private boolean bookmarked;

    // highlights and selection (E6)
    private PageMarks marks;
    private float[] selRects;            // flat, 5 per line (left, top, right, bottom, baseline); null = no selection
    private boolean selHandles;
    private int dragHandle = -1;
    private final Paint fill = new Paint(), dash = new Paint(), inverter = new Paint();
    private static final int KNOB_R = 11;

    private static Typeface inter;
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint small = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint titleP = new TextPaint(Paint.ANTI_ALIAS_FLAG), bodyP = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path ear = new Path();

    // touch
    private final int slop, longMs;
    private float downX, downY;
    private boolean tracking, longFired;
    private final Handler h = new Handler();
    private final Runnable longPress = new Runnable() { public void run() {
        longFired = true;
        Epd.fastMode(PageView.this, true);
        if (listener != null) listener.onLongPress(downX, downY);
    }};

    public PageView(Context c) {
        super(c);
        setBackgroundColor(Color.WHITE);
        setFocusable(false);
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        longMs = ViewConfiguration.getLongPressTimeout();
        if (inter == null) {
            try { inter = Typeface.createFromAsset(c.getAssets(), "fonts/Inter-Regular.ttf"); } catch (Throwable t) { inter = Typeface.SANS_SERIF; }
        }
        float d = c.getResources().getDisplayMetrics().density;
        small.setTypeface(inter); small.setTextSize(16 * 1.0f); small.setColor(0xff555555);
        titleP.setTypeface(Typeface.SERIF); titleP.setTextSize(28); titleP.setFakeBoldText(true); titleP.setColor(Color.BLACK);
        bodyP.setTypeface(inter); bodyP.setTextSize(21); bodyP.setColor(Color.BLACK);
        ink.setColor(Color.BLACK);
        ink.setStrokeWidth(Math.max(1, d));
        fill.setColor(0xFFCCCCCC);
        fill.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DARKEN));
        dash.setColor(Color.BLACK);
        inverter.setColorFilter(new ColorMatrixColorFilter(new ColorMatrix(new float[]{-1, 0, 0, 0, 255, 0, -1, 0, 0, 255, 0, 0, -1, 0, 255, 0, 0, 0, 1, 0})));
    }

    // ---- E6: highlights over the page, selection, handles ---------------------------------------------------------

    /** Highlight quads of the page now shown (computed on the worker with the page); null = none. Does not refresh by itself. */
    public void setMarks(PageMarks m) { marks = m; }
    public PageMarks marks() { return marks; }

    /** The highlight under (x, y) (rects padded by 6 px, or the margin bar), newest first, or null. */
    public PageMarks.Mark markAt(float x, float y) {
        if (marks == null) return null;
        float pad = 6;
        for (int k = marks.marks.size() - 1; k >= 0; k--) {
            PageMarks.Mark m = marks.marks.get(k);
            float[] r = m.rects;
            for (int i = 0; i < r.length; i += 5) if (x >= r[i] - pad && x <= r[i + 2] + pad && y >= r[i + 1] - pad && y <= r[i + 3] + pad) return m;
            if (m.row.style == 3 && x >= m.barX - 14 && x <= m.barX + 19 && y >= r[1] && y <= r[r.length - 4]) return m;
        }
        return null;
    }

    /** Selection as line rects (inverted), with end handles when handles is true. null clears. Refreshes the changed area only. */
    public void setSelection(float[] rects, boolean handles) {
        Rect a = selBounds();
        selRects = rects; selHandles = handles;
        Rect b = selBounds();
        if (a != null && b != null) a.union(b); else if (a == null) a = b;
        if (a != null) invalidate(a);
    }

    public boolean hasSelection() { return selRects != null; }

    private Rect selBounds() {
        if (selRects == null || selRects.length == 0) return null;
        float l = 1e9f, t = 1e9f, r = -1e9f, b = -1e9f;
        for (int i = 0; i < selRects.length; i += 5) { l = Math.min(l, selRects[i]); t = Math.min(t, selRects[i + 1]); r = Math.max(r, selRects[i + 2]); b = Math.max(b, selRects[i + 3]); }
        return new Rect((int) l - 40, (int) t - 8, (int) r + 40, (int) b + 8 + (selHandles ? 3 * KNOB_R + 4 : 0));
    }

    private float handleX(int which) { return which == 0 ? selRects[0] : selRects[selRects.length - 3]; }
    private float handleTop(int which) { return which == 0 ? selRects[1] : selRects[selRects.length - 4]; }
    private float handleBottom(int which) { return which == 0 ? selRects[3] : selRects[selRects.length - 2]; }

    private int handleAt(float x, float y) {
        if (selRects == null || !selHandles || selRects.length == 0) return -1;
        int best = -1;
        float bd = Float.MAX_VALUE;
        for (int h = 0; h < 2; h++) {
            float cx = handleX(h), cy = handleBottom(h) + KNOB_R;
            boolean knob = Math.abs(x - cx) <= 32 && Math.abs(y - cy) <= 32;
            boolean stem = Math.abs(x - cx) <= 20 && y >= handleTop(h) && y <= handleBottom(h);
            if (!knob && !stem) continue;
            float d = Math.abs(x - cx) + Math.abs(y - cy);
            if (d < bd) { bd = d; best = h; }
        }
        return best;
    }

    private void back(Canvas c, float x, float base, float tw) {
        Paint f = new Paint(); f.setColor(Color.WHITE);
        c.drawRect(x - 6, base - small.getTextSize() - 4, x + tw + 6, base + 8, f);
    }

    private void drawMarks(Canvas c) {
        for (PageMarks.Mark m : marks.marks) {
            float[] r = m.rects;
            int style = m.row.style;
            for (int i = 0; i < r.length; i += 5) {
                float l = r[i], t = r[i + 1], rr = r[i + 2], b = r[i + 3];
                if (style == 0) c.drawRect(l, t, rr, b, fill);
                else if (style == 1 || style == 2) {
                    float y = r[i + 4] + (b - t) * 0.15f;
                    if (style == 1) c.drawRect(l, y, rr, y + 3, dash);
                    else for (float x = l; x < rr; x += 14) c.drawRect(x, y, Math.min(rr, x + 8), y + 3, dash);
                }
            }
            if (style == 3) c.drawRect(m.barX, r[1] + 4, m.barX + 5, r[r.length - 2] - 4, dash);
            if (m.noteDot) {
                float cx = Math.min(getWidth() - 6, r[r.length - 3] + 9), cy = r[r.length - 4] + 6;
                c.drawCircle(cx, cy, 5, dash);
            }
        }
    }

    private void drawSelection(Canvas c) {
        if (bmp != null) for (int i = 0; i < selRects.length; i += 5) {
            c.save();
            c.clipRect(selRects[i], selRects[i + 1], selRects[i + 2], selRects[i + 3]);
            c.drawBitmap(bmp, 0, 0, inverter);
            c.restore();
        }
        if (!selHandles || selRects.length == 0) return;
        for (int h = 0; h < 2; h++) {
            float x = handleX(h), t = handleTop(h), b = handleBottom(h);
            c.drawRect(x - 1.5f, t, x + 1.5f, b, dash);
            c.drawCircle(x, b + KNOB_R, KNOB_R, dash);
        }
    }

    // ---- content setters ----------------------------------------------------------------------------------------

    /** Show a page; how it is refreshed on the panel is given by Refresh.FULL / PARTIAL. */
    public void show(Bitmap b, int refreshMode) {
        bmp = b; msgTitle = null; msgBody = null;
        if (refreshMode == Refresh.FULL) Epd.fullRefresh(this); else Epd.partial(this);
    }

    /** Status line (chrome hidden). Pass nulls to hide. Takes effect with the next show(). */
    public void setStatus(String left, String right) { statusLeft = left; statusRight = right; }
    /** Fixed-layout pages fill the screen: put the status text on paper so it stays legible over the page. */
    public boolean statusBacking;
    public void setBookmarked(boolean b) { bookmarked = b; }

    /** Calm notice over the page ("Laying out..."); null clears. Partial refresh. */
    public void setNotice(String s) {
        if (s == null ? notice == null : s.equals(notice)) return;
        notice = s;
        Epd.partial(this);
    }

    /** Error text in place of the page (DESIGN.md 4.13 wording). */
    public void showMessage(String title, String body) {
        msgTitle = title; msgBody = body; notice = null; bmp = null;
        Epd.fullRefresh(this);
    }

    public Bitmap bitmap() { return bmp; }

    // ---- drawing ------------------------------------------------------------------------------------------------

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), hh = getHeight();
        if (bmp != null) c.drawBitmap(bmp, 0, 0, null); else c.drawColor(Color.WHITE);
        if (bmp != null && marks != null) drawMarks(c);
        if (selRects != null && selRects.length > 0) drawSelection(c);
        if (bmp != null) {
            if (bookmarked) {
                ear.reset(); ear.moveTo(w - 44, 0); ear.lineTo(w, 0); ear.lineTo(w, 44); ear.close();
                c.drawPath(ear, ink);
            }
            float base = hh - 14, margin = w * 0.07f;
            if (statusLeft != null) {
                String s = (String) android.text.TextUtils.ellipsize(statusLeft, small, w * 0.6f, android.text.TextUtils.TruncateAt.END);
                if (statusBacking) back(c, margin, base, small.measureText(s));
                c.drawText(s, margin, base, small);
            }
            if (statusRight != null && statusBacking) back(c, w - margin - small.measureText(statusRight), base, small.measureText(statusRight));
            if (statusRight != null) c.drawText(statusRight, w - margin - small.measureText(statusRight), base, small);
        }
        if (notice != null) {
            float tw = small.measureText(notice) + 48, bx = (w - tw) / 2f, by = hh - 120;
            Paint f = new Paint(); f.setColor(Color.WHITE);
            c.drawRect(bx, by, bx + tw, by + 44, f);
            ink.setStyle(Paint.Style.STROKE); c.drawRect(bx, by, bx + tw, by + 44, ink); ink.setStyle(Paint.Style.FILL);
            c.drawText(notice, bx + 24, by + 30, small);
        }
        if (msgTitle != null) {
            int tw = (int) (w * 0.76f);
            StaticLayout t = new StaticLayout(msgTitle, titleP, tw, Layout.Alignment.ALIGN_CENTER, 1.2f, 0, false);
            StaticLayout b = new StaticLayout(msgBody, bodyP, tw, Layout.Alignment.ALIGN_CENTER, 1.45f, 0, false);
            float y = (hh - (t.getHeight() + 28 + b.getHeight())) / 2f;
            c.save(); c.translate((w - tw) / 2f, y); t.draw(c); c.restore();
            c.save(); c.translate((w - tw) / 2f, y + t.getHeight() + 28); b.draw(c); c.restore();
        }
    }

    // ---- touch --------------------------------------------------------------------------------------------------

    @Override public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x; downY = y; tracking = true; longFired = false; dragHandle = handleAt(x, y);
                if (dragHandle >= 0) { tracking = false; Epd.fastMode(this, true); return true; }
                if (msgTitle == null && !interceptTaps) h.postDelayed(longPress, longMs);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (dragHandle >= 0) { if (listener != null) listener.onHandleDrag(dragHandle, x, y, false); }
                else if (longFired) { if (listener != null) listener.onLongPressDrag(x, y, false); }
                else if (tracking && (Math.abs(x - downX) > slop || Math.abs(y - downY) > slop)) { tracking = false; h.removeCallbacks(longPress); }
                return true;
            case MotionEvent.ACTION_UP:
                h.removeCallbacks(longPress);
                if (dragHandle >= 0) {
                    if (listener != null) listener.onHandleDrag(dragHandle, x, y, true);
                    dragHandle = -1;
                    settle();
                } else if (longFired) {
                    if (listener != null) listener.onLongPressDrag(x, y, true);
                    settle();
                } else if (tracking) tap(x, y);
                tracking = false; longFired = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                h.removeCallbacks(longPress); tracking = false;
                if (dragHandle >= 0) { if (listener != null) listener.onHandleDrag(dragHandle, x, y, true); dragHandle = -1; Epd.partial(this); }
                if (longFired) Epd.partial(this);
                longFired = false;
                return true;
        }
        return true;
    }

    /** Back to the normal waveform after dragging; repaints only the selection's area. */
    private void settle() {
        Epd.fastMode(this, false);
        Rect r = selBounds();
        if (r != null) invalidate(r); else invalidate();
    }

    private void tap(float x, float y) {
        Listener l = listener;
        if (l == null) return;
        if (msgTitle != null) { l.onMessageTap(); return; }
        if (interceptTaps) { l.onOverlayTap(); return; }
        if (l.onTap(x, y)) return;
        int w = getWidth(), hh = getHeight();
        if (x > w - 88 && y < 88) { l.onBookmarkTap(); return; }
        if (x > w * 0.334f && x < w * 0.666f && y > hh * 0.333f && y < hh * 0.667f) { l.onCenterTap(); return; }
        boolean prev;
        if (zoneLayout == ZONES_TOP_BOTTOM) prev = y < hh / 2f;
        else {
            boolean left = x < (zoneLayout == ZONES_HALVES ? w / 2f : w / 3f);
            prev = mirror ? (zoneLayout == ZONES_HALVES ? !left : x > w * 2f / 3f) : left;
        }
        l.onTurn(prev ? -1 : 1);
    }
}
