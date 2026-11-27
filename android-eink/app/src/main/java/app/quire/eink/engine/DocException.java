package app.quire.eink.engine;

/** Open/layout failure with a coarse kind the UI maps to the DESIGN.md §4.13 wording. */
public final class DocException extends Exception {
    public static final int CORRUPT = 0, PASSWORD = 1, UNSUPPORTED = 2, DRM = 3;
    public final int kind;
    public DocException(int kind, String msg, Throwable cause) { super(msg, cause); this.kind = kind; }
}
