package app.quire.eink.ui.kit;

import android.content.Context;
import android.graphics.Canvas;

/** 64 x 36 pill switch. Off: paper track with a ringed knob on the left. On: ink track, paper knob on the right. */
public class InkSwitch extends Ctl {
    public interface OnChange { void onChange(boolean on); }
    private boolean on;
    private OnChange listener;

    public InkSwitch(Context c, boolean on, OnChange l) {
        super(c, false);
        this.on = on;
        listener = l;
    }

    public boolean isOn() { return on; }
    public void setOn(boolean v) { on = v; invalidate(); }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension(fit(Ink.px(64), w), fit(Ink.px(Ink.TARGET), h));
    }

    @Override public void tap(float x, float y) { on = !on; invalidate(); if (listener != null) listener.onChange(on); performClick(); }

    @Override protected void paint(Canvas c, int w, int h, boolean inv) { draw(c, (w - Ink.px(64)) / 2f, h / 2f, on, Ink.INK, Ink.PAPER, isEnabled()); }

    /** Draws the switch with its left edge at left and vertical centre cy. fg/bg swap when the row is pressed (inverted). */
    static void draw(Canvas c, float left, float cy, boolean on, int fg, int bg, boolean enabled) {
        float tw = Ink.px(64), th = Ink.px(36), bw = Ink.px(2), kr = Ink.px(12), pad = Ink.px(6);
        int line = enabled ? fg : Ink.GRAY;
        float t = cy - th / 2f;
        if (on) {
            Ink.box(c, left, t, left + tw, t + th, th / 2f, 0, 0, line);
            Ink.circle(c, left + tw - pad - kr, cy, kr, bg, false, 0);
        } else {
            Ink.box(c, left, t, left + tw, t + th, th / 2f, bw, line, bg);
            Ink.circle(c, left + pad + kr, cy, kr - bw / 2f, line, true, bw);
        }
    }
}
