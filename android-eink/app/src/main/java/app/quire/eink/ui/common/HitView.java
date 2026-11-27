package app.quire.eink.ui.common;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Handler;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.MetricAffectingSpan;
import android.text.style.UnderlineSpan;
import android.view.MotionEvent;
import android.view.View;

import app.quire.eink.core.SearchText;
import app.quire.eink.ui.kit.Ink;

/**
 * A search result row (DESIGN 4.9): a head line (chapter or book title, page on the right) and a 2-line Literata snippet
 * with the match in semibold + underline. Pressed = inverted, like the kit rows. One class for the book and the library search.
 */
public final class HitView extends View {
    private final Paint pHead, pRight;
    private final TextPaint pSnip;
    private final int snipSize;
    private final boolean headMedium;
    private String head = "", right = "";
    private StaticLayout lay;
    private SearchText.Snip snip;
    private boolean down;
    private float x0, y0;
    private final Handler h = new Handler();
    private final Runnable settle = new Runnable() { @Override public void run() { if (getWindowToken() != null) Ink.refresh(HitView.this, Ink.PARTIAL); } };

    private static final class Bold extends MetricAffectingSpan {
        @Override public void updateDrawState(TextPaint p) { p.setTypeface(Ink.Typefaces.literataSemiBold); }
        @Override public void updateMeasureState(TextPaint p) { p.setTypeface(Ink.Typefaces.literataSemiBold); }
    }

    /** headMedium: head line in Inter 500 18 (library); otherwise micro ink-2 (in book). snipSize: 21 or 19 design px. */
    public HitView(Context c, boolean headMedium, int snipSize) {
        super(c);
        this.headMedium = headMedium; this.snipSize = snipSize;
        pHead = Ink.paint(c, headMedium ? Ink.T_META_MED : Ink.T_MICRO);
        pHead.setColor(headMedium ? Ink.INK : Ink.INK2);
        pRight = Ink.paint(c, Ink.T_MICRO);
        pRight.setColor(Ink.INK2);
        pRight.setTextAlign(Paint.Align.RIGHT);
        pSnip = new TextPaint(Ink.paint(c, Ink.T_LITERATA));
        pSnip.setTextSize(Ink.pxf(snipSize));
        setWillNotDraw(false);
        setBackgroundDrawable(null);
        setSoundEffectsEnabled(false);
    }

    public void set(String head, String right, SearchText.Snip s) {
        this.head = head == null ? "" : head; this.right = right == null ? "" : right; snip = s; lay = null;
        invalidate();
    }

    private StaticLayout build(int w) {
        SpannableStringBuilder b = new SpannableStringBuilder(snip.text);
        for (int i = 0; i + 1 < snip.hl.length; i += 2) {
            int a = Math.max(0, snip.hl[i]), e = Math.min(b.length(), snip.hl[i + 1]);
            if (a < e) { b.setSpan(new Bold(), a, e, 0); b.setSpan(new UnderlineSpan(), a, e, 0); }
        }
        StaticLayout l = new StaticLayout(b, pSnip, w, Layout.Alignment.ALIGN_NORMAL, 1.35f, 0, false);
        if (l.getLineCount() > 2) {
            int end = Math.max(1, l.getLineEnd(1) - 1);
            SpannableStringBuilder c = new SpannableStringBuilder(b.subSequence(0, end));
            c.append('…');
            l = new StaticLayout(c, pSnip, w, Layout.Alignment.ALIGN_NORMAL, 1.35f, 0, false);
        }
        return l;
    }

    @Override protected void onMeasure(int ws, int hs) {
        setMeasuredDimension(MeasureSpec.getSize(ws), MeasureSpec.getSize(hs));
    }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), g = Ink.px(Ink.GUTTER);
        if (down) Ink.rect(c, 0, 0, w, getHeight(), Ink.INK);
        int fg = down ? Ink.PAPER : Ink.INK, fg2 = down ? Ink.PAPER : Ink.INK2;
        pRight.setColor(fg2);
        pHead.setColor(headMedium ? fg : fg2);
        c.drawText(right, w - g, Ink.baseline(pRight, Ink.px(24)), pRight);
        float room = w - 2 * g - pRight.measureText(right) - Ink.px(16);
        c.drawText(Ink.ellipsize(head, pHead, room), g, Ink.baseline(pHead, Ink.px(24)), pHead);
        if (snip == null) return;
        if (lay == null) lay = build(w - 2 * g);
        pSnip.setColor(fg);
        c.save();
        c.translate(g, Ink.px(40));
        lay.draw(c);
        c.restore();
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                x0 = e.getX(); y0 = e.getY(); down = true; Ink.refresh(this, Ink.FAST); return true;
            case MotionEvent.ACTION_MOVE:
                if (down && (Math.abs(e.getX() - x0) > Ink.px(Ink.PRESS_SLOP) || Math.abs(e.getY() - y0) > Ink.px(Ink.PRESS_SLOP))) cancel();
                return true;
            case MotionEvent.ACTION_UP:
                if (down) { down = false; Ink.refresh(this, Ink.PARTIAL); performClick(); }   // not FAST: the click redraws text
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (down) cancel();
                return true;
        }
        return true;
    }

    private void cancel() { down = false; Ink.refresh(this, Ink.FAST); h.postDelayed(settle, 250); }
}
