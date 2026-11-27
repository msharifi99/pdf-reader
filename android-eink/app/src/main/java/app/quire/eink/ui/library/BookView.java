package app.quire.eink.ui.library;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.MotionEvent;

import app.quire.eink.QuireApp;
import app.quire.eink.core.Book;
import app.quire.eink.core.Covers;
import app.quire.eink.ui.common.Fmt;
import app.quire.eink.ui.common.LongPress;
import app.quire.eink.ui.kit.Ctl;

/**
 * A pressable view of one book (grid tile, list row, hero): tap opens, long press opens the book sheet, and the cover
 * loads asynchronously. bind() is silent: it never invalidates; the owner repaints (coalesced) when it returns true.
 */
abstract class BookView extends Ctl {
    interface Host {
        void onOpen(Book b);
        void onMenu(Book b);
        /** The cover bitmap arrived (UI thread). Repaint this view, coalesced. */
        void onCoverReady(BookView v);
    }

    final Host host;
    Book book;
    Bitmap cover;
    boolean noCover, multiFormat;
    private long requested = -1;
    private final LongPress lp;
    private final Covers.Callback cb = new Covers.Callback() {
        @Override public void onCover(long id, Bitmap bmp) {
            if (requested == id) requested = -1;
            if (book != null && book.id == id) {
                cover = bmp;
                noCover = bmp == null;
                host.onCoverReady(BookView.this);
            }
        }
    };

    BookView(Context c, Host host) {
        super(c);
        this.host = host;
        lp = new LongPress(this, new Runnable() {
            @Override public void run() { if (BookView.this.book != null) BookView.this.host.onMenu(BookView.this.book); }
        });
    }

    /** Returns true when what the user sees changed. */
    boolean bind(Book b, boolean multi) {
        boolean newBook = book == null || book.id != b.id;
        boolean changed = newBook || multi != multiFormat || !Fmt.sameDisplay(book, b);
        book = b;
        multiFormat = multi;
        if (newBook) { cover = null; noCover = false; requested = -1; }
        if (cover == null && !noCover && !b.missing) {
            if (b.coverState == 3) { noCover = true; changed = true; }
            else if (requested != b.id) {
                Bitmap p = QuireApp.get().covers.get(b.id, cb);
                if (p != null) { cover = p; changed = true; } else requested = b.id;
            }
        }
        if (changed) prepare();
        return changed;
    }

    /** Recompute cached text for the bound book. */
    abstract void prepare();

    @Override public boolean onTouchEvent(MotionEvent e) {
        lp.track(e);
        return super.onTouchEvent(e);
    }

    @Override public void tap(float x, float y) { if (book != null) host.onOpen(book); }

    /** "64%", "New" or "" (finished uses a check icon instead). */
    static String status(Book b) {
        if (b.finished) return null;
        if (b.isNew()) return b.missing ? "" : "New";
        return b.fraction > 0 ? b.percent() + "%" : "";
    }
}
