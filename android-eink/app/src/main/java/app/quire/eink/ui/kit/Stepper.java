package app.quire.eink.ui.kit;

import android.content.Context;
import android.graphics.Paint;

import app.quire.eink.R;

/** minus | value | plus. The value cell is never inverted or pressable. Width: setLayoutParams (mockup: 216 px). */
public class Stepper extends Segmented {
    public interface OnStep { void onStep(int dir); }
    private OnStep step;

    public Stepper(Context c, String value, OnStep l) {
        super(c, Integer.valueOf(R.drawable.ic_minus), value, Integer.valueOf(R.drawable.ic_plus));
        weights = new float[]{1f, 1.5f, 1f};
        step = l;
    }

    public void setValue(String s) { cells[1] = s; invalidate(); }
    /** Disable the minus or plus cell at the ends of the range. */
    public void setLimits(boolean canMinus, boolean canPlus) { off[0] = !canMinus; off[2] = !canPlus; invalidate(); }

    @Override protected boolean selectable(int i) { return i != 1; }
    @Override protected Paint paintFor(int i) { return i == 1 ? pReg : pMed; }

    @Override public void tap(float x, float y) {
        int i = cellAt(x);
        if (i != 1 && step != null) step.onStep(i == 0 ? -1 : 1);
        performClick();
    }
}
