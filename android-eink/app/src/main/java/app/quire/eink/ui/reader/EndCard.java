package app.quire.eink.ui.reader;

import android.content.Context;
import android.graphics.Canvas;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;

import app.quire.eink.ui.kit.Button;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.Overlays;

/**
 * End-of-book card (DESIGN 4.5): "The end of Title" in Literata 600 28, a primary "Back to library" and a secondary "Keep
 * reading". Dialog geometry (662 px, 2 px border, 12 px halo). The book is already marked finished when this shows.
 */
public final class EndCard extends ViewGroup {
    private final String text;
    private final TextPaint p;
    private final Button primary, secondary;
    private Overlays host;
    private StaticLayout lay;

    public EndCard(Context c, String bookTitle, final Runnable toLibrary, final Runnable stay) {
        super(c);
        text = "The end of “" + bookTitle + "”";
        setBackgroundDrawable(null);
        setWillNotDraw(false);
        setClickable(true);
        p = new TextPaint(Ink.paint(c, Ink.T_TITLE));
        primary = Button.primary(c, "Back to library", new OnClickListener() {
            @Override public void onClick(View v) { close(); if (toLibrary != null) toLibrary.run(); }
        });
        secondary = Button.secondary(c, "Keep reading", new OnClickListener() {
            @Override public void onClick(View v) { close(); if (stay != null) stay.run(); }
        });
        addView(primary);
        addView(secondary);
    }

    public void show(Overlays o) {
        host = o;
        o.push(this, Gravity.CENTER, 0, 0, Ink.px(662) + 2 * Ink.px(Ink.HALO), Overlays.WRAP, true, null);
    }

    public void close() { if (host != null) host.pop(this, false); }

    private int pad() { return Ink.px(Ink.HALO) + Ink.px(32); }

    @Override protected void onMeasure(int ws, int hs) {
        int w = Ink.px(662) + 2 * Ink.px(Ink.HALO), inner = w - 2 * pad();
        lay = new StaticLayout(text, p, inner, Layout.Alignment.ALIGN_CENTER, 1.3f, 0, false);
        int bw = MeasureSpec.makeMeasureSpec(inner, MeasureSpec.EXACTLY), bh = MeasureSpec.makeMeasureSpec(Ink.px(Ink.BUTTON_H), MeasureSpec.EXACTLY);
        primary.measure(bw, bh);
        secondary.measure(bw, bh);
        setMeasuredDimension(w, pad() + lay.getHeight() + Ink.px(32) + 2 * Ink.px(Ink.BUTTON_H) + Ink.px(16) + pad());
    }

    @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
        int y = pad() + lay.getHeight() + Ink.px(32);
        primary.layout(pad(), y, getWidth() - pad(), y + Ink.px(Ink.BUTTON_H));
        y += Ink.px(Ink.BUTTON_H) + Ink.px(16);
        secondary.layout(pad(), y, getWidth() - pad(), y + Ink.px(Ink.BUTTON_H));
    }

    @Override protected void onDraw(Canvas c) {
        int halo = Ink.px(Ink.HALO);
        Ink.rect(c, 0, 0, getWidth(), getHeight(), Ink.PAPER);
        Ink.box(c, halo, halo, getWidth() - halo, getHeight() - halo, Ink.px(Ink.R_DIALOG), Ink.px(Ink.W_STRONG), Ink.INK, Ink.PAPER);
        c.save();
        c.translate(pad(), pad());
        lay.draw(c);
        c.restore();
    }
}
