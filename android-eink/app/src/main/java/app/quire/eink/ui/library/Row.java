package app.quire.eink.ui.library;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.Layout;
import android.text.StaticLayout;

import app.quire.eink.R;
import app.quire.eink.ui.common.Fmt;
import app.quire.eink.ui.common.Txt;
import app.quire.eink.ui.kit.Icons;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.ProgressBar;

/** List-mode row (DESIGN 4.2): 108 px, 56 x 84 thumb, title (2 lines), author, format / progress on the right. */
final class Row extends BookView {
    private final Paint pTitle, pAuthor, pRight;
    private StaticLayout title;
    private String author, fmt, status;
    private int titleW;

    Row(Context c, Host h) {
        super(c, h);
        pTitle = Ink.paint(c, Ink.T_BODY_MED);
        pAuthor = Ink.paint(c, Ink.T_META);
        pRight = Ink.paint(c, Ink.T_META);
        pRight.setTextAlign(Paint.Align.RIGHT);
    }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension(fit(Ink.screenW(), w), fit(Ink.px(108), h));
    }

    @Override void prepare() {
        float right = Ink.screenW() - Ink.px(Ink.GUTTER), x = Ink.px(108);
        fmt = Fmt.format(book.format);
        status = status(book);
        float reserve = Math.max(Ink.px(120 + 8 + 48), pRight.measureText(fmt)) + Ink.px(16);
        titleW = Math.round(right - reserve - x);
        title = Txt.wrap(book.title, pTitle, titleW, 2, Layout.Alignment.ALIGN_NORMAL, 1.0f);
        String cl = cloud(book, true);
        author = Ink.ellipsize(book.missing ? "File not found" : cl != null ? (book.author.isEmpty() ? cl : book.author + " · " + cl) : book.author, pAuthor, titleW);
    }

    @Override protected void paint(Canvas c, int w, int h, boolean inv) {
        if (book == null) return;
        if (inv) Ink.rect(c, 0, 0, w, h, Ink.INK);
        float x = Ink.px(108), right = w - Ink.px(Ink.GUTTER);
        CoverArt.draw(c, getContext(), book, cover, noCover, Ink.px(Ink.GUTTER), Ink.px(12), Ink.px(56), Ink.px(84), false, true);
        int fg = inv ? Ink.PAPER : book.missing ? Ink.INK2 : Ink.INK, fg2 = inv ? Ink.PAPER : Ink.INK2;
        pTitle.setColor(fg);
        pAuthor.setColor(fg2);
        pRight.setColor(fg2);
        float total = title.getHeight() + Ink.px(2) + Ink.px(24), top = (h - total) / 2f;
        c.save();
        c.translate(x, top);
        title.getPaint().setColor(fg);
        title.draw(c);
        c.restore();
        c.drawText(author, x, Ink.baseline(pAuthor, top + title.getHeight() + Ink.px(2) + Ink.px(12)), pAuthor);
        c.drawText(fmt, right, Ink.baseline(pRight, h * 0.32f), pRight);
        float cy = h * 0.68f;
        if (status == null) Icons.draw(c, getContext(), R.drawable.ic_check, right - Ink.px(12), cy, fg, Ink.px(24));
        else if (status.length() > 0) {
            c.drawText(status, right, Ink.baseline(pRight, cy), pRight);
            if (book.fraction > 0 && !book.isNew()) {
                float bx = right - pRight.measureText("100%") - Ink.px(8) - Ink.px(120);
                ProgressBar.draw(c, bx, cy - Ink.px(2), Ink.px(120), book.fraction);
            }
        }
    }
}
