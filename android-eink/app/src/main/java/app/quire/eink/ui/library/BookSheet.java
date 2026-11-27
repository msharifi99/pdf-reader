package app.quire.eink.ui.library;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.Layout;
import android.text.StaticLayout;
import android.view.View;

import java.io.File;

import app.quire.eink.QuireApp;
import app.quire.eink.R;
import app.quire.eink.core.Book;
import app.quire.eink.core.Covers;
import app.quire.eink.core.Worker;
import app.quire.eink.ui.common.Bg;
import app.quire.eink.ui.common.Column;
import app.quire.eink.ui.common.Dialogs;
import app.quire.eink.ui.common.Fmt;
import app.quire.eink.ui.common.Fmt;
import app.quire.eink.ui.common.Txt;
import app.quire.eink.ui.kit.BottomSheet;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.Label;
import app.quire.eink.ui.kit.ListRow;
import app.quire.eink.ui.kit.ProgressBar;

/** Book sheet (DESIGN 4.3): long press on a book, or a tap on a missing one. */
public final class BookSheet {
    private BookSheet() {}

    /** Reader "Book details" (DESIGN 4.6): the same header as the library's Book sheet, without the actions. */
    public static void details(Context c, app.quire.eink.ui.kit.Overlays o, Book b) {
        BottomSheet sh = new BottomSheet(c, "Book details");
        sh.setMaxHeight(800).addClose();
        Column col = new Column(c);
        col.add(new Header(c, b), 0);
        View pad = new View(c);   // 32 px of paper under the path line
        pad.setLayoutParams(new android.view.ViewGroup.LayoutParams(-1, Ink.px(32)));
        col.add(pad, 0);
        sh.setContent(col);
        sh.show(o);
    }

    static void show(final LibraryActivity a, final Book b) {
        final QuireApp app = QuireApp.get();
        final BottomSheet sh = new BottomSheet(a, "Book");
        sh.setMaxHeight(800).addClose();
        Column col = new Column(a);
        col.add(new Header(a, b), 0);
        if (b.missing) {
            col.add(new Label(a, "Not found at " + Fmt.path(b.path), Ink.T_META).setMaxLines(2).setMaxWidth(694), 0, 32, 694);
            row(a, col, sh, R.drawable.ic_folder, "Locate file…", new Runnable() { @Override public void run() { a.locate(b); } });
            row(a, col, sh, R.drawable.ic_close, "Remove from library", new Runnable() {
                @Override public void run() {
                    post(new Runnable() { @Override public void run() { app.books.deleteBook(b.id); } });
                }
            });
        } else {
            row(a, col, sh, R.drawable.ic_book, !b.onDevice() ? "Download and open" : b.isStarted() ? "Resume" : "Open", new Runnable() { @Override public void run() { a.openBook(b); } });
            syncRows(a, col, sh, b);
            row(a, col, sh, R.drawable.ic_collection, "Add to collection…", new Runnable() { @Override public void run() { CollectionsSheet.show(a, b.id); } });
            row(a, col, sh, R.drawable.ic_check, b.finished ? "Mark as unread" : "Mark as finished", new Runnable() {
                @Override public void run() {
                    post(new Runnable() { @Override public void run() { app.books.setFinished(b.id, !b.finished); } });
                }
            });
            row(a, col, sh, R.drawable.ic_edit, "Edit title & author…", new Runnable() {
                @Override public void run() {
                    Dialogs.input(a, "Edit title & author", new String[]{"Title", "Author"}, new String[]{b.title, b.author}, "Save", new Dialogs.OnText() {
                        @Override public void onText(final String[] v) {
                            post(new Runnable() { @Override public void run() { app.books.setTitleAuthor(b.id, v[0], v[1]); } });
                        }
                    });
                }
            });
            if (!b.isNew()) row(a, col, sh, R.drawable.ic_refresh, "Reset progress", new Runnable() {
                @Override public void run() {
                    Dialogs.confirm(a, "Reset progress?", "Quire forgets where you stopped in ‘" + b.title + "’.", "Reset", new Runnable() {
                        @Override public void run() { post(new Runnable() { @Override public void run() { app.books.resetProgress(b.id); } }); }
                    });
                }
            });
            row(a, col, sh, R.drawable.ic_close, "Remove from library", new Runnable() {
                @Override public void run() {
                    Dialogs.confirm(a, "Remove from library?", "‘" + b.title + "’ is hidden from Quire. The file stays on the device.", "Remove", new Runnable() {
                        @Override public void run() { post(new Runnable() { @Override public void run() { app.books.setHidden(b.id, true); } }); }
                    });
                }
            });
            if ("local".equals(b.downloadState)) row(a, col, sh, R.drawable.ic_trash, "Delete file…", new Runnable() {
                @Override public void run() {
                    Dialogs.confirm(a, "Delete file?", "Delete ‘" + b.title + "’? The file is removed from the device. This can’t be undone.", "Delete", new Runnable() {
                        @Override public void run() {
                            post(new Runnable() {
                                @Override public void run() {
                                    new File(b.path).delete();
                                    app.books.deleteBook(b.id);
                                }
                            });
                        }
                    });
                }
            });
        }
        sh.setContent(col);
        sh.show(a.overlays);
    }

    /** Quire Sync (PRD stories 6, 14, 18, 28): only while this Device is paired. */
    private static void syncRows(final LibraryActivity a, Column col, BottomSheet sh, final Book b) {
        final QuireApp app = QuireApp.get();
        if (!app.sync.status().paired()) return;
        if (!b.synced()) {
            if ("queued".equals(b.uploadState)) return;
            row(a, col, sh, R.drawable.ic_plus, "failed".equals(b.uploadState) ? "Add to Remote Library (try again)" : "Add to Remote Library", new Runnable() {
                @Override public void run() { app.sync.addToLibrary(b.id); a.overlays.toast("Adding ‘" + b.title + "’ to your Remote Library…"); }
            });
            return;
        }
        if ("downloaded".equals(b.downloadState)) {
            row(a, col, sh, R.drawable.ic_check, b.kept ? "Don’t keep on this Device" : "Keep on this Device", new Runnable() {
                @Override public void run() { app.sync.keepOnDevice(b.id, !b.kept); }
            });
            row(a, col, sh, R.drawable.ic_close, "Remove download", new Runnable() {
                @Override public void run() { app.sync.removeDownload(b.id); a.overlays.toast("Removed the download. The book stays in your Remote Library."); }
            });
        } else if ("downloading".equals(b.downloadState) || "queued".equals(b.downloadState)) {
            row(a, col, sh, R.drawable.ic_close, "Cancel download", new Runnable() {
                @Override public void run() { app.sync.cancelDownload(b.id); a.overlays.toast("Download canceled."); }
            });
        } else if (!b.onDevice()) {
            row(a, col, sh, R.drawable.ic_chev_down, "Download", new Runnable() { @Override public void run() { Downloading.inBackground(a, b); } });
            row(a, col, sh, R.drawable.ic_check, "Keep on this Device", new Runnable() { @Override public void run() { app.sync.keepOnDevice(b.id, true); } });
        }
        row(a, col, sh, R.drawable.ic_trash, "Remove from Remote Library…", new Runnable() {
            @Override public void run() {
                Dialogs.confirm(a, "Remove from Remote Library?", "‘" + b.title + "’ moves to the server’s Trash on every Device. You can restore it there for 30 days.", "Remove", new Runnable() {
                    @Override public void run() {
                        app.sync.removeFromLibrary(b.id, false);
                        a.overlays.toast("Moved to the Trash", "Undo", new Runnable() { @Override public void run() { app.sync.removeFromLibrary(b.id, true); } });
                    }
                });
            }
        });
    }

    private static void post(Runnable r) { Bg.post(r); }

    private static void row(Context c, Column col, final BottomSheet sh, int icon, String label, final Runnable action) {
        ListRow r = new ListRow(c, label).setIcon(icon);
        r.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sh.close(); action.run(); }
        });
        col.add(r, 0);
    }

    /** Cover 96 x 144 at (32, 24); title, author, meta, progress and path at x 152. */
    private static final class Header extends View {
        private final Book b;
        private Bitmap cover;
        private boolean noCover;
        private final Paint pTitle, pAuthor, pMeta;
        private final StaticLayout title;
        private final String author, meta, path;
        private final Covers.Callback cb = new Covers.Callback() {
            @Override public void onCover(long id, Bitmap bmp) {
                cover = bmp; noCover = bmp == null;
                if (getWindowToken() != null) Ink.refresh(Header.this, Ink.PARTIAL);
            }
        };

        Header(Context c, Book b) {
            super(c);
            this.b = b;
            setWillNotDraw(false);
            pTitle = Ink.paint(c, Ink.T_TITLE);
            pTitle.setTextSize(Ink.pxf(24));
            pAuthor = Ink.paint(c, Ink.T_META);
            pAuthor.setTextSize(Ink.pxf(19));
            pMeta = Ink.paint(c, Ink.T_MICRO);
            pMeta.setColor(Ink.INK2);
            int tw = Ink.px(574);
            title = Txt.wrap(b.title, pTitle, tw, 2, Layout.Alignment.ALIGN_NORMAL, 1.0f);
            author = Ink.ellipsize(b.author, pAuthor, tw);
            StringBuilder m = new StringBuilder(Fmt.format(b.format)).append(" · ").append(Fmt.size(b.size))
                    .append(" · Added ").append(Fmt.day(b.addedAt));
            if (b.lastOpenedAt > 0) m.append(" · Read ").append(Fmt.when(b.lastOpenedAt));
            meta = Ink.ellipsize(m.toString(), pMeta, tw);
            path = Txt.middle(b.onDevice() ? Fmt.path(b.path) : "In your Remote Library", pMeta, tw);
            Covers cv = QuireApp.get().covers;
            if (b.coverState == 3) noCover = true;
            else if (!b.missing) cover = cv.get(b.id, cb);
        }

        @Override protected void onMeasure(int w, int h) { setMeasuredDimension(Ink.screenW(), Ink.px(184)); }

        @Override protected void onDraw(Canvas c) {
            CoverArt.draw(c, getContext(), b, cover, noCover, Ink.px(32), Ink.px(24), Ink.px(96), Ink.px(144), false, false);
            float x = Ink.px(152), y = Ink.px(24);
            c.save();
            c.translate(x, y);
            title.draw(c);
            c.restore();
            y += title.getHeight() + Ink.px(2);
            if (author.length() > 0) { c.drawText(author, x, Ink.baseline(pAuthor, y + Ink.px(13)), pAuthor); y += Ink.px(28); }
            c.drawText(meta, x, Ink.baseline(pMeta, y + Ink.px(11)), pMeta);
            y += Ink.px(32);
            boolean line = true;
            if (b.finished) c.drawText("Finished", x, Ink.baseline(pMeta, y + Ink.px(2)), pMeta);
            else if (b.fraction > 0) {
                ProgressBar.draw(c, x, y, Ink.px(200), b.fraction);
                c.drawText(b.percent() + "%", x + Ink.px(200 + 12), Ink.baseline(pMeta, y + Ink.px(2)), pMeta);
            } else line = false;
            // the path follows the text block (no gap when there is no author or progress), never below the cover
            if (!b.missing) c.drawText(path, x, Ink.baseline(pMeta, Math.min(Ink.px(160), y + Ink.px(line ? 30 : 2))), pMeta);
        }
    }
}
