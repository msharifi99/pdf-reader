package app.quire.eink.ui.kit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import app.quire.eink.R;

/**
 * Row (72 px, 80 with a subtitle): optional leading icon, title (Inter 21), subtitle (17 ink-2), then ONE trailing
 * element: value text, chevron, check, switch, or any view (Stepper, Button). The whole row is the target and inverts
 * while pressed. "Current" = 6 px ink bar on the left edge + Medium title. Pressing needs an OnClickListener or a switch.
 */
public class ListRow extends ViewGroup implements Press.Owner {
    private String title = "", sub, value;
    private int icon, rowH = -1, indent;
    private boolean chevron, check, current, muted, hasSwitch, switchOn, dirty = true;
    private View trailing;
    private InkSwitch.OnChange onSwitch;
    private final Paint pT, pTM, pS, pV;
    private final Press press;
    private String tE, sE;

    public ListRow(Context c, String title) {
        super(c);
        setWillNotDraw(false);
        setBackgroundDrawable(null);
        setSoundEffectsEnabled(false);
        press = new Press(this, this, true);
        pT = Ink.paint(c, Ink.T_BODY);
        pTM = Ink.paint(c, Ink.T_BODY_MED);
        pS = Ink.paint(c, Ink.T_SUBTITLE);
        pV = Ink.paint(c, Ink.T_META);
        this.title = title;
    }

    public ListRow setTitle(String s) { title = s; dirty = true; invalidate(); return this; }
    public ListRow setSubtitle(String s) { sub = s; dirty = true; requestLayout(); invalidate(); return this; }
    /** Right-aligned text at the gutter (page number, "6 pages", "214 books"). */
    public ListRow setValue(String s) { value = s; dirty = true; invalidate(); return this; }
    /** Leading R.drawable.ic_* at x 32, text moves to x 88. */
    public ListRow setIcon(int res) { icon = res; dirty = true; invalidate(); return this; }
    public ListRow setChevron(boolean on) { chevron = on; dirty = true; invalidate(); return this; }
    public ListRow setCheck(boolean on) { check = on; dirty = true; invalidate(); return this; }
    public ListRow setCurrent(boolean on) { current = on; invalidate(); return this; }
    /** ink-2 title (nested TOC entries). */
    public ListRow setMuted(boolean on) { muted = on; invalidate(); return this; }
    /** Extra left inset in design px. */
    public ListRow setIndent(int designPx) { indent = Ink.px(designPx); dirty = true; invalidate(); return this; }
    /** Override the default 72/80 px height (design px), e.g. 64 for radio rows. */
    public ListRow setRowHeight(int designPx) { rowH = designPx; requestLayout(); return this; }
    /** Show a switch as the trailing element; tapping the row toggles it. */
    public ListRow setSwitch(boolean on, InkSwitch.OnChange l) { hasSwitch = true; switchOn = on; onSwitch = l; dirty = true; invalidate(); return this; }
    public void setSwitchOn(boolean on) { switchOn = on; invalidate(); }
    public boolean isSwitchOn() { return switchOn; }
    /** A view at the right edge (not the row's own target; the view handles its taps). */
    public ListRow setTrailing(View v) {
        if (trailing != null) removeView(trailing);
        trailing = v;
        if (v != null) addView(v);
        dirty = true;
        requestLayout();
        return this;
    }

    @Override protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getMode(ws) == MeasureSpec.UNSPECIFIED ? Ink.screenW() : MeasureSpec.getSize(ws);
        int h = Ink.px(rowH > 0 ? rowH : sub != null ? Ink.ROW_H_SUB : Ink.ROW_H);
        if (trailing != null) {   // honours an explicit LayoutParams size, else wraps
            ViewGroup.LayoutParams lp = trailing.getLayoutParams();
            trailing.measure(lp != null && lp.width > 0 ? MeasureSpec.makeMeasureSpec(lp.width, MeasureSpec.EXACTLY) : MeasureSpec.makeMeasureSpec(w / 2, MeasureSpec.AT_MOST),
                    lp != null && lp.height > 0 ? MeasureSpec.makeMeasureSpec(lp.height, MeasureSpec.EXACTLY) : MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST));
        }
        setMeasuredDimension(w, h);
        dirty = true;
    }

    @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
        if (trailing == null) return;
        // an icon button's 32 px glyph lines up with the drawn chevrons (target inset 14 px, DESIGN 2.4), not its 68 px box
        int right = getWidth() - Ink.px(trailing instanceof IconButton ? 14 : Ink.GUTTER), tw = trailing.getMeasuredWidth(), th = trailing.getMeasuredHeight();
        int top = (getHeight() - th) / 2;
        trailing.layout(right - tw, top, right, top + th);
    }

    @Override public boolean canPress(float x, float y) { return isEnabled() && (hasOnClickListeners() || hasSwitch); }

    @Override public void tap(float x, float y) {
        if (hasSwitch) { switchOn = !switchOn; invalidate(); if (onSwitch != null) onSwitch.onChange(switchOn); }
        performClick();
    }

    @Override public boolean onTouchEvent(MotionEvent e) { return press.onTouch(e, isEnabled()); }

    private float textLeft() { return Ink.px(icon != 0 ? 88 : Ink.GUTTER) + indent; }
    private float rightEdge() { return getWidth() - Ink.px(Ink.GUTTER); }

    private void relayoutText() {
        float right = rightEdge();
        float reserve = 0;
        if (trailing != null) reserve = trailing.getMeasuredWidth() + Ink.px(16);
        else if (hasSwitch) reserve = Ink.px(64 + 16);
        else {
            if (chevron || check) reserve += Ink.px(32 + 8);
            if (value != null) reserve += pV.measureText(value) + Ink.px(16);
        }
        float avail = right - reserve - textLeft();
        tE = Ink.ellipsize(title, current ? pTM : pT, avail);
        sE = sub == null ? null : Ink.ellipsize(sub, pS, avail);
        dirty = false;
    }

    @Override protected void onDraw(Canvas c) {
        if (dirty) relayoutText();
        int w = getWidth(), h = getHeight();
        boolean inv = press.down;
        int fg = inv ? Ink.PAPER : Ink.INK, fg2 = inv ? Ink.PAPER : Ink.INK2;
        if (inv) Ink.rect(c, 0, 0, w, h, Ink.INK);
        else if (current) Ink.rect(c, 0, Ink.px(12), Ink.px(6), h - Ink.px(12), Ink.INK);
        float x = textLeft(), right = rightEdge();
        boolean on = isEnabled();
        if (icon != 0) Icons.draw(c, getContext(), icon, Ink.px(Ink.GUTTER) + Ink.px(16) + indent, h / 2f, on ? fg : Ink.GRAY);

        Paint pt = current ? pTM : pT;
        pt.setColor(!on ? Ink.GRAY : muted && !current ? fg2 : fg);
        if (sE != null) {
            float l1 = Ink.pxf(21 * 1.3f), l2 = Ink.pxf(17 * 1.3f), gap = Ink.pxf(2), y0 = (h - (l1 + gap + l2)) / 2f;
            c.drawText(tE, x, Ink.baseline(pt, y0 + l1 / 2f), pt);
            pS.setColor(on ? fg2 : Ink.GRAY);
            c.drawText(sE, x, Ink.baseline(pS, y0 + l1 + gap + l2 / 2f), pS);
        } else {
            c.drawText(tE, x, Ink.baseline(pt, h / 2f), pt);
        }

        if (hasSwitch) {
            InkSwitch.draw(c, right - Ink.px(64), h / 2f, switchOn, fg, inv ? Ink.INK : Ink.PAPER, on);
        } else if (trailing == null) {
            float r = right;
            if (chevron || check) {
                Icons.draw(c, getContext(), chevron ? R.drawable.ic_chev_right : R.drawable.ic_check, r - Ink.px(16), h / 2f, !on ? Ink.GRAY : chevron && !inv ? Ink.INK2 : fg);
                r -= Ink.px(32 + 8);
            }
            if (value != null) {
                pV.setColor(inv ? Ink.PAPER : on ? Ink.INK2 : Ink.GRAY);
                pV.setTextAlign(Paint.Align.RIGHT);
                c.drawText(value, r, Ink.baseline(pV, h / 2f), pV);
            }
        }
    }
}
