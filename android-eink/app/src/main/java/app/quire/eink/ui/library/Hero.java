package app.quire.eink.ui.library;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.Layout;
import android.text.StaticLayout;
import android.view.View;
import android.view.ViewGroup;

import app.quire.eink.core.Book;
import app.quire.eink.ui.common.Txt;
import app.quire.eink.ui.kit.Button;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.ProgressBar;

/**
 * "Continue reading" block (DESIGN 4.1), 758 x 256 placed at y 96: label, 120 x 180 cover, title, author, progress,
 * Resume. Local y = design y - 96. Tapping the cover or text opens the book, long press opens its sheet.
 */
final class Hero extends ViewGroup {
    static final int H = 256;
    private final Body body;
    final Button resume;
    private int btnTop = Ink.px(168);

    Hero(Context c, BookView.Host host, View.OnClickListener onResume) {
        super(c);
        setWillNotDraw(true);
        body = new Body(c, host);
        resume = Button.primary(c, "Resume", onResume);
        addView(body);
        addView(resume);
    }

    Book book() { return body.book; }
    View body() { return body; }

    /** Silent bind; true if the visible state changed. */
    boolean bind(Book b) {
        boolean ch = body.bind(b, false);
        if (ch) { btnTop = body.btnTop; requestLayout(); }
        return ch;
    }

    @Override protected void onMeasure(int ws, int hs) {
        int w = Ink.screenW();
        body.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(Ink.px(H), MeasureSpec.EXACTLY));
        resume.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(Ink.px(Ink.BUTTON_H), MeasureSpec.EXACTLY));
        setMeasuredDimension(w, Ink.px(H));
    }

    @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
        body.layout(0, 0, body.getMeasuredWidth(), body.getMeasuredHeight());
        resume.layout(Ink.px(176), btnTop, Ink.px(176) + resume.getMeasuredWidth(), btnTop + resume.getMeasuredHeight());
    }

    private static final class Body extends BookView {
        private final Paint pLabel, pTitle, pAuthor, pMeta;
        private StaticLayout title;
        private String author, meta;
        private float authorY, barY;
        int btnTop = Ink.px(168);

        Body(Context c, Host h) {
            super(c, h);
            pLabel = Ink.paint(c, Ink.T_BADGE);
            pTitle = Ink.paint(c, Ink.T_TITLE);
            pAuthor = Ink.paint(c, Ink.T_BODY);
            pAuthor.setColor(Ink.INK2);
            pMeta = Ink.paint(c, Ink.T_META);
        }

        @Override void prepare() {
            int tw = Ink.px(550);
            title = Txt.wrap(book.title, pTitle, tw, 2, Layout.Alignment.ALIGN_NORMAL, 1.0f);
            float ty = Ink.px(42);
            authorY = ty + title.getHeight() + Ink.px(4) + Ink.px(13);
            author = Ink.ellipsize(book.author, pAuthor, tw);
            barY = authorY + Ink.px(13) + Ink.px(22);
            btnTop = Math.max(Ink.px(168), Math.round(barY + Ink.px(4) + Ink.px(14)));
            String left = book.timeLeftText();
            meta = book.percent() + "%" + (left.length() > 0 ? " · " + left : "");
        }

        @Override protected void paint(Canvas c, int w, int h, boolean inv) {
            if (book == null) return;
            Ink.drawBadge(c, "Continue reading", Ink.px(Ink.GUTTER), Ink.baseline(pLabel, Ink.px(20)), pLabel);
            float cw = Ink.px(120), ch = Ink.px(180);
            if (inv) Ink.box(c, Ink.px(32), Ink.px(44), Ink.px(32) + cw, Ink.px(44) + ch, Ink.px(Ink.R_COVER), 0, 0, Ink.INK);
            else CoverArt.draw(c, getContext(), book, cover, noCover, Ink.px(32), Ink.px(44), cw, ch, false, false);
            float x = Ink.px(176);
            c.save();
            c.translate(x, Ink.px(42));
            title.draw(c);
            c.restore();
            c.drawText(author, x, Ink.baseline(pAuthor, authorY), pAuthor);
            ProgressBar.draw(c, x, barY, Ink.px(220), book.fraction);
            c.drawText(meta, x + Ink.px(220 + 16), Ink.baseline(pMeta, barY + Ink.px(2)), pMeta);
        }
    }
}
