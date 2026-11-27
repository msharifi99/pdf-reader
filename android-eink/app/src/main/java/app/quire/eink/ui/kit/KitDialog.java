package app.quire.eink.ui.kit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayList;

/**
 * Modal dialog, 662 px wide, 2 px ink border, radius 8, padding 32, no scrim: a 12 px paper halo ring around the border.
 * Title (Inter 500 24), message (Inter 21 / 1.45), optional content view (inputs), buttons right-aligned 16 px apart
 * (secondary, then primary). Buttons close the dialog, then run their action. Centred, or top = 96 for the keyboard.
 */
public class KitDialog extends ViewGroup {
    private final String title;
    private String message;
    private View content;
    private boolean top;
    private final ArrayList<Button> buttons = new ArrayList<>();
    private final Paint pTitle;
    private final TextPaint pMsg;
    private StaticLayout msg;
    private Overlays host;
    private IconButton closeBtn;

    public KitDialog(Context c, String title) {
        super(c);
        this.title = title;
        setWillNotDraw(false);
        setBackgroundDrawable(null);
        setClickable(true);   // swallow taps on the dialog body
        pTitle = Ink.paint(c, Ink.T_LEAD);
        pMsg = new TextPaint(Ink.paint(c, Ink.T_BODY));
    }

    public KitDialog setMessage(String s) { message = s; requestLayout(); return this; }
    public KitDialog setContent(View v) { if (content != null) removeView(content); content = v; addView(v); requestLayout(); return this; }
    /** Place at top = 96 instead of centred (soft keyboard up). */
    public KitDialog setTopAligned(boolean on) { top = on; return this; }

    /** A close icon at the right of the title row, for dialogs whose content has its own action (Go to page). */
    public KitDialog closeIcon() {
        closeBtn = new IconButton(getContext(), app.quire.eink.R.drawable.ic_close, new View.OnClickListener() {
            @Override public void onClick(View v) { close(false); }
        });
        addView(closeBtn);
        return this;
    }

    public KitDialog secondary(String label, Runnable r) { return add(Button.secondary(getContext(), label, null), r); }
    public KitDialog primary(String label, Runnable r) { return add(Button.primary(getContext(), label, null), r); }

    private KitDialog add(Button b, final Runnable r) {
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { close(false); if (r != null) r.run(); }
        });
        buttons.add(b);
        addView(b);
        return this;
    }

    public void show(Overlays o) {
        host = o;
        int w = Ink.px(662) + 2 * Ink.px(Ink.HALO);
        if (top) o.push(this, Gravity.TOP | Gravity.CENTER_HORIZONTAL, 0, Ink.px(96) - Ink.px(Ink.HALO), w, Overlays.WRAP, false, null);
        else o.push(this, Gravity.CENTER, 0, 0, w, Overlays.WRAP, false, null);
    }

    /** full = FULL refresh (the screen under it changed). */
    public void close(boolean full) { if (host != null) host.pop(this, full); }
    public void close() { close(false); }

    private int pad() { return Ink.px(Ink.HALO) + Ink.px(32); }

    @Override protected void onMeasure(int ws, int hs) {
        int w = Ink.px(662) + 2 * Ink.px(Ink.HALO), inner = w - 2 * pad();
        int y = pad() + Math.round(pMsgSize(pTitle) * 1.3f) + Ink.px(16);
        if (message != null) {
            msg = new StaticLayout(message, pMsg, inner, Layout.Alignment.ALIGN_NORMAL, 1.45f, 0, false);
            y += msg.getHeight() + Ink.px(16);
        }
        if (content != null) {
            content.measure(MeasureSpec.makeMeasureSpec(inner, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(Ink.screenH() / 2, MeasureSpec.AT_MOST));
            y += content.getMeasuredHeight() + Ink.px(16);
        }
        int bs = MeasureSpec.makeMeasureSpec(Ink.px(Ink.BUTTON_H), MeasureSpec.EXACTLY);
        for (Button b : buttons) b.measure(MeasureSpec.makeMeasureSpec(inner, MeasureSpec.AT_MOST), bs);
        if (closeBtn != null) closeBtn.measure(MeasureSpec.makeMeasureSpec(Ink.px(Ink.ICON_BOX), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(Ink.px(Ink.ICON_BOX), MeasureSpec.EXACTLY));
        // 16 + the 16 above = 32 before the buttons; with no buttons the content ends 16 + pad - 16 = pad from the border
        y += buttons.isEmpty() ? pad() - Ink.px(16) : Ink.px(16) + Ink.px(Ink.BUTTON_H) + pad();
        setMeasuredDimension(w, y);
    }

    private static float pMsgSize(Paint p) { return p.getTextSize(); }

    @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
        int y = pad() + Math.round(pTitle.getTextSize() * 1.3f) + Ink.px(16);
        if (msg != null) y += msg.getHeight() + Ink.px(16);
        if (content != null) {
            content.layout(pad(), y, pad() + content.getMeasuredWidth(), y + content.getMeasuredHeight());
        }
        if (closeBtn != null) {   // icon centred on the title line, its 32 px glyph right-aligned to the padding
            int cx = getWidth() - pad() - Ink.px(16), cy = pad() + Math.round(pTitle.getTextSize() * 1.3f) / 2, hb = Ink.px(Ink.ICON_BOX) / 2;
            closeBtn.layout(cx - hb, cy - hb, cx + hb, cy + hb);
        }
        int right = getWidth() - pad(), by = getHeight() - pad() - Ink.px(Ink.BUTTON_H);
        for (int i = buttons.size() - 1; i >= 0; i--) {
            Button bt = buttons.get(i);
            bt.layout(right - bt.getMeasuredWidth(), by, right, by + Ink.px(Ink.BUTTON_H));
            right -= bt.getMeasuredWidth() + Ink.px(16);
        }
    }

    @Override protected void onDraw(Canvas c) {
        int halo = Ink.px(Ink.HALO);
        Ink.rect(c, 0, 0, getWidth(), getHeight(), Ink.PAPER);
        Ink.box(c, halo, halo, getWidth() - halo, getHeight() - halo, Ink.px(Ink.R_DIALOG), Ink.px(Ink.W_STRONG), Ink.INK, Ink.PAPER);
        float ty = pad() + Math.round(pTitle.getTextSize() * 1.3f) / 2f;
        c.drawText(title, pad(), Ink.baseline(pTitle, ty), pTitle);
        if (msg != null) {
            c.save();
            c.translate(pad(), pad() + Math.round(pTitle.getTextSize() * 1.3f) + Ink.px(16));
            msg.draw(c);
            c.restore();
        }
    }
}
