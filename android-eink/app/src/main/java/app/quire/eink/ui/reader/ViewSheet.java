package app.quire.eink.ui.reader;

import android.content.Context;
import android.graphics.Canvas;
import android.view.View;

import app.quire.eink.R;

import app.quire.eink.engine.FixedStyle;
import app.quire.eink.ui.kit.BottomSheet;
import app.quire.eink.ui.kit.Icons;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.Label;
import app.quire.eink.ui.kit.Segmented;

/**
 * The "View" sheet for fixed-layout books (DESIGN section 5): fit (page / width / height), crop margins, contrast, rotate and,
 * for comics, reading direction. Settings are per book (the activity stores them); no "This book only" switch.
 */
public final class ViewSheet {
    public interface Callback { void onChange(FixedStyle s); }

    public final BottomSheet sheet;
    private final FixedStyle s;
    private final Callback cb;

    public ViewSheet(Context c, FixedStyle start, boolean comic, Callback cb) {
        s = start.copy();
        this.cb = cb;
        sheet = new BottomSheet(c, "View");
        sheet.setMaxHeight(552);
        AbsLayout p = new AbsLayout(c, comic ? 424 : 344);
        row(p, 0, "Fit", Segmented.text(c, "Page", "Width", "Height"), s.fit, 24, new Segmented.OnSelect() {
            @Override public void onSelect(int i) { s.fit = i; fire(); }
        });
        row(p, 0, "Crop margins", Segmented.text(c, "Off", "Auto"), s.crop ? 1 : 0, 104, new Segmented.OnSelect() {
            @Override public void onSelect(int i) { s.crop = i == 1; fire(); }
        });
        row(p, R.drawable.ic_contrast, "Contrast", Segmented.text(c, "Off", "Medium", "Strong"), s.contrast, 184, new Segmented.OnSelect() {
            @Override public void onSelect(int i) { s.contrast = i; fire(); }
        });
        row(p, R.drawable.ic_rotate, "Rotate", Segmented.text(c, "0°", "90°"), s.rotate == 90 ? 1 : 0, 264, new Segmented.OnSelect() {
            @Override public void onSelect(int i) { s.rotate = i == 1 ? 90 : 0; fire(); }
        });
        if (comic) row(p, 0, "Direction", Segmented.text(c, "Left to right", "Right to left"), s.rtl ? 1 : 0, 344, new Segmented.OnSelect() {
            @Override public void onSelect(int i) { s.rtl = i == 1; fire(); }
        });
        sheet.setContent(p);
        sheet.addClose();
    }

    private void fire() { cb.onChange(s.copy()); }

    private static void row(AbsLayout p, final int icon, String label, Segmented seg, int sel, int y, Segmented.OnSelect l) {
        final Context c = p.getContext();
        if (icon != 0) p.add(new View(c) {   // DESIGN 5: the contrast and rotate rows carry their icon
            @Override protected void onDraw(Canvas cv) { Icons.draw(cv, c, icon, getWidth() / 2f, getHeight() / 2f, Ink.INK, Ink.px(24)); }
        }, 32, y + 16, 24, 24);
        p.add(new Label(c, label, Ink.T_BODY), icon != 0 ? 68 : 32, y + 14, -1, 28);
        seg.setSelectedIndex(sel);
        seg.setOnSelect(l);
        p.add(seg, 326, y, 400, 56);
    }
}
