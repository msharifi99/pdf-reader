package app.quire.eink.ui.library;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;

import app.quire.eink.R;
import app.quire.eink.ui.kit.Icons;
import app.quire.eink.ui.kit.Ink;

/** Grid tile (DESIGN 4.1): 144 x 208 cover, title (Inter 500 18), author line with the status right-aligned. 144 x 260. */
final class Tile extends BookView {
    private final Paint pTitle, pAuthor, pStatus;
    private String title, author, status;

    Tile(Context c, Host h) {
        super(c, h);
        pTitle = Ink.paint(c, Ink.T_META_MED);
        pTitle.setColor(Ink.INK);
        pAuthor = Ink.paint(c, Ink.T_MICRO);
        pAuthor.setColor(Ink.INK2);
        pStatus = Ink.paint(c, Ink.T_MICRO);
        pStatus.setColor(Ink.INK2);
        pStatus.setTextAlign(Paint.Align.RIGHT);
    }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension(fit(Ink.px(144), w), fit(Ink.px(260), h));
    }

    @Override void prepare() {
        float w = Ink.px(144);
        title = Ink.ellipsize(book.title, pTitle, w);
        status = status(book);
        float sw = status == null ? Ink.px(24) : pStatus.measureText(status);
        String a = book.missing && book.author.length() == 0 ? "" : book.author;
        author = Ink.ellipsize(a, pAuthor, w - sw - Ink.px(8));
    }

    @Override protected void paint(Canvas c, int w, int h, boolean inv) {
        if (book == null) return;
        float cw = Ink.px(144), ch = Ink.px(208);
        if (inv) Ink.box(c, 0, 0, cw, ch, Ink.px(Ink.R_COVER), 0, 0, Ink.INK);
        else CoverArt.draw(c, getContext(), book, cover, noCover, 0, 0, cw, ch, multiFormat, true);
        pTitle.setColor(book.missing ? Ink.INK2 : Ink.INK);
        c.drawText(title, 0, Ink.baseline(pTitle, ch + Ink.px(8) + Ink.px(12)), pTitle);
        float cy = ch + Ink.px(8) + Ink.px(24) + Ink.px(10);
        c.drawText(author, 0, Ink.baseline(pAuthor, cy), pAuthor);
        if (status == null) Icons.draw(c, getContext(), R.drawable.ic_check, cw - Ink.px(12), cy, Ink.INK, Ink.px(24));
        else if (status.length() > 0) c.drawText(status, cw, Ink.baseline(pStatus, cy), pStatus);
    }
}
