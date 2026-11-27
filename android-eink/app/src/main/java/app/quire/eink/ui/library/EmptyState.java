package app.quire.eink.ui.library;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.View;
import android.view.ViewGroup;

import app.quire.eink.ui.kit.Button;
import app.quire.eink.ui.kit.Ink;

/**
 * Centred state screens (DESIGN 4.1): "No books yet" / "Looking for books..." (book icon, headline, paragraph, up to two
 * buttons) and "Nothing matches" (headline + Clear filters). Fixed column at y 280 (y 300 without the icon).
 */
final class EmptyState extends ViewGroup {
    private final Button primary, secondary;
    private final Paint pHead, pStroke;
    private final TextPaint pBody;
    private boolean icon;
    private String head = "", body = "";
    private StaticLayout bodyLay;

    EmptyState(Context c, View.OnClickListener onPrimary, View.OnClickListener onSecondary) {
        super(c);
        setWillNotDraw(false);
        setBackgroundDrawable(null);
        primary = Button.primary(c, "", onPrimary);
        secondary = Button.secondary(c, "", onSecondary);
        addView(primary);
        addView(secondary);
        pHead = Ink.paint(c, Ink.T_DISPLAY);
        pHead.setTextAlign(Paint.Align.CENTER);
        pBody = new TextPaint(Ink.paint(c, Ink.T_META));
        pBody.setTextSize(Ink.pxf(21));
        pStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        pStroke.setStyle(Paint.Style.STROKE);
        pStroke.setStrokeWidth(Ink.pxf(3));
        pStroke.setStrokeJoin(Paint.Join.ROUND);
        pStroke.setStrokeCap(Paint.Cap.ROUND);
        pStroke.setColor(Ink.INK);
    }

    /** icon: the big book line icon; a null label hides that button. */
    void set(boolean icon, boolean display, String head, String body, String primaryLabel, String secondaryLabel) {
        this.icon = icon;
        this.head = head;
        this.body = body == null ? "" : body;
        pHead.setTextSize(Ink.pxf(display ? Ink.DISPLAY : Ink.TITLE));
        if (primaryLabel != null) primary.setLabel(primaryLabel);
        primary.setVisibility(primaryLabel == null ? GONE : VISIBLE);
        if (secondaryLabel != null) secondary.setLabel(secondaryLabel);
        secondary.setVisibility(secondaryLabel == null ? GONE : VISIBLE);
        requestLayout();
        invalidate();
    }

    private int top() { return Ink.px(icon ? 280 : 300); }
    private int headY() { return top() + (icon ? Ink.px(96 + 24) : 0); }
    private int bodyY() { return headY() + Ink.px(icon ? 48 : 40) + Ink.px(12); }
    private int buttonsY() { return bodyY() + (bodyLay == null ? 0 : bodyLay.getHeight()) + Ink.px(32); }

    @Override protected void onMeasure(int ws, int hs) {
        int w = Ink.screenW(), h = Ink.screenH();
        bodyLay = body.length() == 0 ? null : new StaticLayout(body, pBody, Ink.px(560), Layout.Alignment.ALIGN_CENTER, 1.45f, 0, false);
        for (View v : new View[]{primary, secondary})
            v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(Ink.px(Ink.BUTTON_H), MeasureSpec.EXACTLY));
        setMeasuredDimension(w, h);
    }

    @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
        int pw = primary.getMeasuredWidth(), sw = secondary.getMeasuredWidth();
        boolean p = primary.getVisibility() != GONE, s = secondary.getVisibility() != GONE;
        int total = (p ? pw : 0) + (s ? sw : 0) + (p && s ? Ink.px(16) : 0);
        int x = (getWidth() - total) / 2, y = buttonsY();
        if (p) { primary.layout(x, y, x + pw, y + primary.getMeasuredHeight()); x += pw + Ink.px(16); }
        if (s) secondary.layout(x, y, x + sw, y + secondary.getMeasuredHeight());
    }

    @Override protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f;
        if (icon) {   // open book, 96 px
            float y = top(), k = Ink.pxf(1);
            Path p = new Path();
            p.moveTo(cx, y + 24 * k);
            p.cubicTo(cx - 18 * k, y + 12 * k, cx - 38 * k, y + 12 * k, cx - 46 * k, y + 16 * k);
            p.lineTo(cx - 46 * k, y + 76 * k);
            p.cubicTo(cx - 38 * k, y + 72 * k, cx - 18 * k, y + 72 * k, cx, y + 84 * k);
            p.cubicTo(cx + 18 * k, y + 72 * k, cx + 38 * k, y + 72 * k, cx + 46 * k, y + 76 * k);
            p.lineTo(cx + 46 * k, y + 16 * k);
            p.cubicTo(cx + 38 * k, y + 12 * k, cx + 18 * k, y + 12 * k, cx, y + 24 * k);
            p.lineTo(cx, y + 84 * k);
            c.drawPath(p, pStroke);
        }
        c.drawText(head, cx, headY() + Ink.px(icon ? 40 : 30), pHead);
        if (bodyLay != null) {
            pBody.setColor(Ink.INK2);
            c.save();
            c.translate((getWidth() - bodyLay.getWidth()) / 2f, bodyY());
            bodyLay.draw(c);
            c.restore();
        }
    }
}
