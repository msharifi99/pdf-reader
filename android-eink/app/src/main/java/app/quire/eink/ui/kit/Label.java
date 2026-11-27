package app.quire.eink.ui.kit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

/**
 * Static text in a token style (Ink.T_*). Single line (default) or wrapped with maxLines + line spacing multiplier
 * (1.45 for UI paragraphs). T_BADGE is drawn uppercase with tracking. No ellipsis allocations after layout.
 */
public class Label extends View {
    private String text;
    private final Paint p;
    private int color, maxW = -1, maxLines = 1;
    private float spacing = 1.45f;
    private Paint.Align align = Paint.Align.LEFT;
    private final boolean badge;
    private StaticLayout layout;
    private String shown;

    public Label(Context c, String text, int style) {
        super(c);
        this.text = text;
        p = Ink.paint(c, style);
        color = p.getColor();
        badge = style == Ink.T_BADGE;
        setWillNotDraw(false);
    }

    public Label setText(String s) { text = s; layout = null; shown = null; requestLayout(); invalidate(); return this; }
    public Label setColor(int c) { color = c; invalidate(); return this; }
    public Label setAlign(Paint.Align a) { align = a; invalidate(); return this; }
    /** Max width in design px (wrap or ellipsize at it). */
    public Label setMaxWidth(int designPx) { maxW = Ink.px(designPx); requestLayout(); return this; }
    public Label setMaxLines(int n) { maxLines = n; requestLayout(); return this; }
    public Label setSpacing(float mult) { spacing = mult; requestLayout(); return this; }

    private int lineH() { return Math.round(p.getTextSize() * 1.3f); }

    @Override protected void onMeasure(int ws, int hs) {
        int avail = MeasureSpec.getMode(ws) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : MeasureSpec.getSize(ws);
        if (maxW > 0) avail = Math.min(avail, maxW);
        float natural = badge ? p.measureText(text.toUpperCase()) + 0.08f * p.getTextSize() * text.length() : p.measureText(text);
        int w, h;
        if (maxLines == 1) {
            w = (int) Math.ceil(Math.min(natural, avail));
            h = lineH();
            shown = null;
            layout = null;
        } else {
            int lw = (int) Math.ceil(Math.min(natural, avail));
            TextPaint tp = new TextPaint(p);
            StaticLayout l = new StaticLayout(text, tp, Math.max(1, lw), Layout.Alignment.ALIGN_NORMAL, spacing, 0, false);
            if (l.getLineCount() > maxLines) {
                int s0 = l.getLineStart(maxLines - 1), s1 = l.getLineStart(maxLines);
                String last = TextUtils.ellipsize(text.substring(s0, s1).trim() + "…", tp, lw, TextUtils.TruncateAt.END).toString();
                l = new StaticLayout(text.substring(0, s0) + last, tp, lw, Layout.Alignment.ALIGN_NORMAL, spacing, 0, false);
            }
            layout = l;
            w = lw;
            h = l.getHeight();
        }
        setMeasuredDimension(MeasureSpec.getMode(ws) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(ws) : w,
                MeasureSpec.getMode(hs) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(hs) : h);
    }

    @Override protected void onDraw(Canvas c) {
        p.setColor(color);
        if (layout != null) {
            layout.getPaint().setColor(color);
            c.save();
            if (align == Paint.Align.CENTER) c.translate((getWidth() - layout.getWidth()) / 2f, 0);
            layout.draw(c);
            c.restore();
            return;
        }
        if (shown == null) shown = badge ? text.toUpperCase() : Ink.ellipsize(text, p, getWidth());
        p.setTextAlign(align);
        float x = align == Paint.Align.LEFT ? 0 : align == Paint.Align.RIGHT ? getWidth() : getWidth() / 2f;
        float y = Ink.baseline(p, getHeight() / 2f);
        if (badge) { p.setTextAlign(Paint.Align.LEFT); Ink.drawTracked(c, shown, align == Paint.Align.LEFT ? 0 : x - (align == Paint.Align.RIGHT ? 1 : 0.5f) * (p.measureText(shown) + 0.08f * p.getTextSize() * shown.length()), y, p, 0.08f * p.getTextSize()); }
        else c.drawText(shown, x, y, p);
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { shown = null; }
}
