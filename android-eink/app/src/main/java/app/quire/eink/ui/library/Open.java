package app.quire.eink.ui.library;

import android.app.Activity;
import android.content.Intent;

import app.quire.eink.QuireApp;
import app.quire.eink.core.Book;
import app.quire.eink.ui.common.Bg;

/** The one way into the reader (contract with the reader UI): extras path, bookId, position, fraction. */
public final class Open {
    private Open() {}

    public static void book(Activity a, Book b) {
        if (b.synced() && !b.onDevice()) {   // only in the cloud: download, then open (PRD story 13)
            if (a instanceof app.quire.eink.ui.kit.KitActivity) Downloading.show((app.quire.eink.ui.kit.KitActivity) a, b);
            return;
        }
        final long id = b.id;
        Bg.post(new Runnable() {
            @Override public void run() { QuireApp.get().books.markOpened(id); }
        });
        Intent i = new Intent();
        i.setClassName(a, "app.quire.eink.ReaderActivity");
        i.putExtra("path", b.path);
        i.putExtra("bookId", b.id);
        i.putExtra("position", (String) b.position);
        i.putExtra("fraction", b.fraction);
        a.startActivity(i);
    }

    /** Full-text hit (E7): open at the hit's chapter (page for fixed layout); the reader searches from there and boxes the match. */
    public static void bookAt(Activity a, Book b, String query, int unit, boolean fixed) {
        final long id = b.id;
        Bg.post(new Runnable() {
            @Override public void run() { QuireApp.get().books.markOpened(id); }
        });
        Intent i = new Intent();
        i.setClassName(a, "app.quire.eink.ReaderActivity");
        i.putExtra("path", b.path);
        i.putExtra("bookId", b.id);
        i.putExtra("position", fixed ? "p:" + unit : "t:" + unit + ":0:1:");
        i.putExtra("fraction", b.fraction);
        i.putExtra("searchQuery", query);
        i.putExtra("searchUnit", unit);
        a.startActivity(i);
    }
}
