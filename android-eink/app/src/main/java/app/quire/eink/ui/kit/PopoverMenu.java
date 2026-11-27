package app.quire.eink.ui.kit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;

import java.util.ArrayList;

/**
 * Anchored menu: 2 px ink border, radius 8, 12 px paper halo, 64 px rows (32 px icon + Inter 21 label), min width 360.
 * Right-aligned to x 726, directly under its anchor. A tap on a row closes it, then runs the action. BACK / tap outside closes.
 */
public class PopoverMenu extends Ctl {
    private final ArrayList<Integer> icons = new ArrayList<>();
    private final ArrayList<String> labels = new ArrayList<>();
    private final ArrayList<Runnable> actions = new ArrayList<>();
    private final Paint p;
    private final Path clip = new Path();
    private final RectF rr = new RectF();
    private Overlays host;

    public PopoverMenu(Context c) { super(c); p = Ink.paint(c, Ink.T_BODY); }

    /** icon = R.drawable.ic_* or 0. */
    public PopoverMenu add(int icon, String label, Runnable action) {
        icons.add(icon); labels.add(label); actions.add(action);
        return this;
    }

    public void showBelow(Overlays o, View anchor) {
        host = o;
        int[] xy = new int[2];
        anchor.getLocationInWindow(xy);
        int halo = Ink.px(Ink.HALO);
        int top = Math.min(xy[1] + anchor.getHeight() - halo, Ink.screenH() - (labels.size() * Ink.px(Ink.POPOVER_ROW_H) + 2 * (halo + Ink.px(Ink.W_STRONG))));
        int rightMargin = Math.max(0, Ink.screenW() - (Ink.px(726) + halo));
        o.push(this, Gravity.TOP | Gravity.RIGHT, rightMargin, Math.max(0, top), Overlays.WRAP, Overlays.WRAP, true, null);
    }

    public void close() { if (host != null) host.pop(this, false); }

    private int border() { return Ink.px(Ink.HALO) + Ink.px(Ink.W_STRONG); }

    @Override protected void onMeasure(int ws, int hs) {
        float tw = 0;
        boolean anyIcon = false;
        for (int i = 0; i < labels.size(); i++) { tw = Math.max(tw, p.measureText(labels.get(i))); anyIcon |= icons.get(i) != 0; }
        int inner = Math.max(Ink.px(360) - 2 * Ink.px(Ink.W_STRONG), Math.round(tw) + Ink.px(16 + 16) + (anyIcon ? Ink.px(32 + 16) : 0));
        setMeasuredDimension(inner + 2 * border(), labels.size() * Ink.px(Ink.POPOVER_ROW_H) + 2 * border());
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        clip.reset();
        int b = border();
        rr.set(b, b, w - b, h - b);
        clip.addRoundRect(rr, Ink.px(6), Ink.px(6), Path.Direction.CW);
    }

    @Override public boolean canPress(float x, float y) { return rowAt(y) >= 0; }

    private int rowAt(float y) {
        int r = (int) ((y - border()) / Ink.px(Ink.POPOVER_ROW_H));
        return r >= 0 && r < labels.size() ? r : -1;
    }

    @Override public void tap(float x, float y) {
        int r = rowAt(y);
        if (r < 0) return;
        Runnable a = actions.get(r);
        close();
        if (a != null) a.run();
    }

    @Override protected void paint(Canvas c, int w, int h, boolean inv) {
        int halo = Ink.px(Ink.HALO), b = border(), rh = Ink.px(Ink.POPOVER_ROW_H);
        Ink.rect(c, 0, 0, w, h, Ink.PAPER);
        Ink.box(c, halo, halo, w - halo, h - halo, Ink.px(Ink.R_SEG), Ink.px(Ink.W_STRONG), Ink.INK, Ink.PAPER);
        int pressed = inv ? rowAt(press.y0) : -1;
        if (pressed >= 0) {
            c.save();
            c.clipPath(clip);
            Ink.rect(c, b, b + pressed * rh, w - b, b + (pressed + 1) * rh, Ink.INK);
            c.restore();
        }
        for (int i = 0; i < labels.size(); i++) {
            int fg = i == pressed ? Ink.PAPER : Ink.INK;
            float cy = b + i * rh + rh / 2f, x = b + Ink.px(16);
            if (icons.get(i) != 0) { Icons.draw(c, getContext(), icons.get(i), x + Ink.px(16), cy, fg); x += Ink.px(32 + 16); }
            p.setColor(fg);
            c.drawText(labels.get(i), x, Ink.baseline(p, cy), p);
        }
    }
}
