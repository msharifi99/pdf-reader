package app.quire.eink.ui.kit;

import android.content.Context;
import android.graphics.Canvas;
import android.text.Editable;
import android.text.Layout;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;

/**
 * EditText styled per DESIGN: 56 px, radius 6, 1 px ink-2 border (2 px ink when focused), Inter 21, padding 16.
 * The system cursor is hidden (it blinks and would redraw the field twice a second); a static 2 px ink caret is
 * drawn instead. Typing refreshes FAST, then PARTIAL 600 ms after the last key.
 */
public class TextInput extends EditText {
    private final int lines;
    private final Runnable settle = new Runnable() {
        // The whole window: results redrawn while typing were drawn in A2 too.
        @Override public void run() { if (getWindowToken() != null) Ink.refresh(getRootView(), Ink.PARTIAL); }
    };
    /** false only for the cursor-blink measurement in the gallery (system cursor visible, no static caret). */
    public static boolean hideSystemCursor = true;
    /** Draw counter for the cursor-blink measurement (see KitGalleryActivity). */
    public int draws;

    public TextInput(Context c, String hint) { this(c, hint, 1); }

    /** lines > 1: multi-line (note editor), height = lines of text + padding. */
    public TextInput(Context c, String hint, int lines) {
        super(c);
        this.lines = lines;
        setBackgroundDrawable(null);
        setTypeface(Ink.Typefaces.inter != null ? Ink.Typefaces.inter : Ink.paint(c, Ink.T_BODY).getTypeface());
        setTextSize(TypedValue.COMPLEX_UNIT_PX, Ink.pxf(Ink.BODY));
        setTextColor(Ink.INK);
        setHintTextColor(Ink.INK2);
        setHighlightColor(Ink.TINT);
        setHint(hint);
        int pad = Ink.px(16);
        setPadding(pad, 0, pad, 0);
        setCursorVisible(!hideSystemCursor);
        setSoundEffectsEnabled(false);
        if (lines <= 1) { setSingleLine(true); setGravity(android.view.Gravity.CENTER_VERTICAL); }
        else { setGravity(android.view.Gravity.TOP); setPadding(pad, pad, pad, pad); setMinLines(lines); }
        setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int d) {}
            @Override public void afterTextChanged(Editable e) {
                Ink.refresh(TextInput.this, Ink.FAST);
                removeCallbacks(settle);
                postDelayed(settle, 600);
            }
        });
    }

    @Override protected void onMeasure(int ws, int hs) {
        if (lines <= 1) super.onMeasure(ws, MeasureSpec.makeMeasureSpec(Ink.px(Ink.BUTTON_H), MeasureSpec.EXACTLY));
        else super.onMeasure(ws, hs);
    }

    @Override protected void onDraw(Canvas c) {
        draws++;
        boolean f = isFocused();
        c.save();
        c.translate(getScrollX(), getScrollY());
        Ink.box(c, 0, 0, getWidth(), getHeight(), Ink.px(Ink.R_BUTTON), Ink.px(f ? Ink.W_STRONG : Ink.W_HAIR), f ? Ink.INK : Ink.INK2, Ink.PAPER);
        c.restore();
        super.onDraw(c);
        Layout l = getLayout();
        if (hideSystemCursor && f && l != null && getSelectionStart() == getSelectionEnd()) {
            int line = l.getLineForOffset(getSelectionStart());
            // empty: sit just left of the hint so the caret doesn't cut through its first letter
            float x = getCompoundPaddingLeft() + l.getPrimaryHorizontal(getSelectionStart()) - (length() == 0 ? Ink.px(4) : 0);
            // total (not extended) padding: it includes the CENTER_VERTICAL offset, so the caret lines up with the text
            float top = getTotalPaddingTop() + l.getLineTop(line), bot = getTotalPaddingTop() + l.getLineBottom(line);
            Ink.rect(c, x, top, x + Ink.px(2), bot, Ink.INK);
        }
    }
}
