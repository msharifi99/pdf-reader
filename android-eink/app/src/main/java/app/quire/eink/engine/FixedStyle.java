package app.quire.eink.engine;

/** View options for fixed-layout formats (PDF, CBZ, images). */
public final class FixedStyle {
    public static final int FIT_PAGE = 0, FIT_WIDTH = 1, FIT_HEIGHT = 2;
    public static final int CONTRAST_OFF = 0, CONTRAST_MEDIUM = 1, CONTRAST_STRONG = 2;

    public int fit = FIT_PAGE;
    public boolean crop = false;        // auto-trim white borders
    public int contrast = CONTRAST_OFF;
    public int rotate = 0;              // 0 or 90
    public boolean rtl = false;         // comics read right to left (the view swaps zones/keys)

    public FixedStyle copy() {
        FixedStyle s = new FixedStyle();
        s.fit = fit; s.crop = crop; s.contrast = contrast; s.rotate = rotate; s.rtl = rtl;
        return s;
    }
}
