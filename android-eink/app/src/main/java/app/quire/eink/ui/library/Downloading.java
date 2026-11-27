package app.quire.eink.ui.library;

import android.view.ViewGroup;

import app.quire.eink.QuireApp;
import app.quire.eink.core.Book;
import app.quire.eink.sync.SyncEngine;
import app.quire.eink.ui.common.Bg;
import app.quire.eink.ui.common.Dialogs;
import app.quire.eink.ui.common.Fmt;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.KitActivity;
import app.quire.eink.ui.kit.KitDialog;
import app.quire.eink.ui.kit.ProgressBar;

/**
 * Opening a Synced Book that is only in the cloud (PRD story 13): a dialog with a progress bar and Cancel while it
 * downloads, then the book opens. Offline says so plainly. The bar repaints PARTIAL at most every 5 %.
 */
final class Downloading {
    private Downloading() {}

    static void show(final KitActivity a, final Book b) {
        final QuireApp app = QuireApp.get();
        final ProgressBar bar = new ProgressBar(a);
        bar.setLayoutParams(new ViewGroup.LayoutParams(Ink.px(598), Ink.px(24)));
        final KitDialog d = new KitDialog(a, "Downloading");
        d.setMessage("‘" + b.title + "’ · " + Fmt.size(b.size)).setContent(bar);
        final float[] shown = {0};
        final SyncEngine.Listener[] l = new SyncEngine.Listener[1];
        l[0] = new SyncEngine.Listener() {
            @Override public void onDownload(long id, long done, long total, String state, String message) {
                if (id != b.id) return;
                if ("downloading".equals(state)) {
                    float f = total > 0 ? done / (float) total : 0;
                    if (f - shown[0] >= 0.05f) { shown[0] = f; bar.setProgress(f); Ink.refresh(bar, Ink.PARTIAL); }
                    return;
                }
                app.sync.removeListener(l[0]);
                d.close(false);
                if ("done".equals(state)) Bg.post(new Runnable() { @Override public void run() {
                    final Book fresh = app.books.get(b.id);
                    app.worker.ui.post(new Runnable() { @Override public void run() { if (fresh != null && fresh.onDevice()) Open.book(a, fresh); } });
                } });
                else if ("failed".equals(state)) Dialogs.message(a, "Couldn’t download", message == null ? "Try again later." : message);
            }
        };
        app.sync.addListener(l[0]);
        d.secondary("Cancel", new Runnable() { @Override public void run() { app.sync.removeListener(l[0]); app.sync.cancelDownload(b.id); } });
        d.show(a.overlays);
        app.sync.download(b.id);
    }

    /** "Download" without opening (PRD story 13a): runs in the background, a toast when it ends. */
    static void inBackground(final KitActivity a, final Book b) {
        final QuireApp app = QuireApp.get();
        final SyncEngine.Listener[] l = new SyncEngine.Listener[1];
        l[0] = new SyncEngine.Listener() {
            @Override public void onDownload(long id, long done, long total, String state, String message) {
                if (id != b.id || "downloading".equals(state) || "queued".equals(state)) return;
                app.sync.removeListener(l[0]);
                if ("done".equals(state)) a.overlays.toast("Downloaded ‘" + b.title + "’.");
                else if ("failed".equals(state)) Dialogs.message(a, "Couldn’t download", message == null ? "Try again later." : message);
            }
        };
        app.sync.addListener(l[0]);
        a.overlays.toast("Downloading ‘" + b.title + "’ · " + Fmt.size(b.size) + "…");
        app.sync.download(b.id);
    }
}
