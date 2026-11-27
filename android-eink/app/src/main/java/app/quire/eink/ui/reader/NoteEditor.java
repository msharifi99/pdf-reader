package app.quire.eink.ui.reader;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.View;
import android.view.ViewGroup;

import app.quire.eink.ui.kit.Button;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.TextInput;

/** Note editor (DESIGN 4.10): top-anchored 758 x 520 panel, "Note" title, Cancel / Save, the quote, a multi-line input. */
public final class NoteEditor extends ViewGroup {
    public interface Callback {
        void save(String text);
        /** changed = the text differs from what it was when opened (the owner asks "Discard this note?"). */
        void cancel(boolean changed);
    }

    public static final int HEIGHT = 520;
    public final TextInput input;
    private final Button cancel, save;
    private final String quote, original;
    private final Paint pTitle;
    private final TextPaint pQuote;
    private StaticLayout lay;

    public NoteEditor(Context c, String quote, String note, final Callback cb) {
        super(c);
        setWillNotDraw(false);
        setClickable(true);
        setBackgroundDrawable(null);
        this.quote = quote == null ? "" : quote;
        original = note == null ? "" : note.trim();
        pTitle = Ink.paint(c, Ink.T_TITLE);
        pQuote = new TextPaint(Ink.paint(c, Ink.T_LITERATA_ITALIC));
        pQuote.setTextSize(Ink.pxf(19));
        pQuote.setColor(Ink.INK2);
        input = new TextInput(c, "Add a note…", 6);
        input.setText(original);
        input.setSelection(input.getText().length());
        cancel = Button.text(c, "Cancel", new View.OnClickListener() { @Override public void onClick(View v) { cb.cancel(changed()); } });
        save = Button.primary(c, "Save", new View.OnClickListener() { @Override public void onClick(View v) { cb.save(text()); } });
        addView(input); addView(cancel); addView(save);
    }

    public String text() { return input.getText().toString().trim(); }
    public boolean changed() { return !text().equals(original); }

    @Override protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws);
        int at = MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), bh = MeasureSpec.makeMeasureSpec(Ink.px(56), MeasureSpec.EXACTLY);
        cancel.measure(at, MeasureSpec.makeMeasureSpec(Ink.px(64), MeasureSpec.EXACTLY));
        save.measure(at, bh);
        int qw = w - Ink.px(32 + 20 + 32);
        StaticLayout l = new StaticLayout(quote, pQuote, qw, Layout.Alignment.ALIGN_NORMAL, 1.4f, 0, false);
        if (l.getLineCount() > 3) {
            String t = quote.substring(0, Math.max(0, l.getLineEnd(2) - 3)).trim() + "…";
            l = new StaticLayout(t, pQuote, qw, Layout.Alignment.ALIGN_NORMAL, 1.4f, 0, false);
        }
        lay = l;
        // the field follows the quote (24 px under it) and fills the panel down to 32 px above the bottom rule
        input.measure(MeasureSpec.makeMeasureSpec(w - 2 * Ink.px(32), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(Ink.px(HEIGHT - 32) - inputTop(), MeasureSpec.EXACTLY));
        setMeasuredDimension(w, Ink.px(HEIGHT));
    }

    @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
        int w = r - l, right = w - Ink.px(32);
        save.layout(right - save.getMeasuredWidth(), Ink.px(HEAD_CY - 28), right, Ink.px(HEAD_CY + 28));
        int cr = right - save.getMeasuredWidth() - Ink.px(8);
        cancel.layout(cr - cancel.getMeasuredWidth(), Ink.px(HEAD_CY - 32), cr, Ink.px(HEAD_CY + 32));
        int it = inputTop();
        input.layout(Ink.px(32), it, Ink.px(32) + input.getMeasuredWidth(), it + input.getMeasuredHeight());
    }

    /** Header row centre: 16 px of paper above the 56 px Save button, so it doesn't crowd the screen edge. */
    private static final int HEAD_CY = 44, QUOTE_Y = 100;

    /** Bottom of the quote's last line of ink (the layout's height includes the 1.4 line gap under it). */
    private int quoteBottom() { return Ink.px(QUOTE_Y) + (lay == null ? 0 : lay.getLineBaseline(lay.getLineCount() - 1) + Ink.px(6)); }

    private int inputTop() { return quoteBottom() + Ink.px(24); }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        Ink.rect(c, 0, 0, w, h, Ink.PAPER);
        c.drawText("Note", Ink.px(32), Ink.baseline(pTitle, Ink.px(HEAD_CY)), pTitle);
        if (lay != null) {
            Ink.rect(c, Ink.px(32), Ink.px(QUOTE_Y), Ink.px(36), quoteBottom(), Ink.INK);
            c.save();
            c.translate(Ink.px(32 + 20), Ink.px(QUOTE_Y));
            lay.draw(c);
            c.restore();
        }
        Ink.rect(c, 0, h - Ink.px(2), w, h, Ink.INK);
    }
}
