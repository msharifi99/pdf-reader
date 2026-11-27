package app.quire.eink.ui.kit;

import android.content.Context;
import android.graphics.Canvas;
import android.view.View;

/** 32 px icon in a 68 x 68 target (back, close, search, chevrons...). Pressed: black square with a paper icon. */
public class IconButton extends Ctl {
    private int res;

    public IconButton(Context c, int iconRes, View.OnClickListener l) {
        super(c);
        res = iconRes;
        if (l != null) setOnClickListener(l);
    }

    public void setIcon(int iconRes) { res = iconRes; invalidate(); }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension(fit(Ink.px(Ink.ICON_BOX), w), fit(Ink.px(Ink.ICON_BOX), h));
    }

    @Override protected void paint(Canvas c, int w, int h, boolean inv) {
        if (inv) Ink.box(c, 0, 0, w, h, Ink.px(Ink.R_BUTTON), 0, 0, Ink.INK);
        Icons.draw(c, getContext(), res, w / 2f, h / 2f, inv ? Ink.PAPER : isEnabled() ? Ink.INK : Ink.GRAY);
    }
}
