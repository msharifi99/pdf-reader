package app.quire.eink;

import android.app.Application;
import android.os.SystemClock;

import app.quire.eink.core.BookStore;
import app.quire.eink.core.Covers;
import app.quire.eink.core.Db;
import app.quire.eink.core.Scanner;
import app.quire.eink.core.Settings;
import app.quire.eink.core.Worker;

/**
 * App singleton. Everything here is constructed without I/O (the DB file is opened lazily; a warm-up job on the
 * worker opens it right after start), so onCreate stays cheap.
 */
public final class QuireApp extends Application {
    private static QuireApp app;
    public Worker worker;
    public Db db;
    public BookStore books;
    public Settings settings;
    public Covers covers;
    public Scanner scanner;
    public app.quire.eink.core.Indexer indexer;
    public app.quire.eink.sync.SyncEngine sync;
    /** Application.onCreate duration in ms (diagnostics). */
    public long onCreateMs;

    public static QuireApp get() { return app; }

    @Override public void onCreate() {
        super.onCreate();
        long t0 = SystemClock.elapsedRealtime();
        app = this;
        worker = new Worker();
        db = new Db(this);
        books = new BookStore(db, worker.ui);
        settings = new Settings(this);
        covers = new Covers(this, db, books, worker);
        scanner = new Scanner(db, books, settings, covers, worker.ui);
        indexer = new app.quire.eink.core.Indexer(books, worker);
        sync = new app.quire.eink.sync.SyncEngine(this, db, books, covers, settings, worker.ui);
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {   // E7: index only while the app is in front
            private int started;
            @Override public void onActivityStarted(android.app.Activity a) { if (started++ == 0) indexer.setForeground(true); }
            @Override public void onActivityStopped(android.app.Activity a) { if (--started == 0) indexer.setForeground(false); }
            @Override public void onActivityCreated(android.app.Activity a, android.os.Bundle b) {}
            @Override public void onActivityResumed(android.app.Activity a) {}
            @Override public void onActivityPaused(android.app.Activity a) {}
            @Override public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle b) {}
            @Override public void onActivityDestroyed(android.app.Activity a) {}
        });
        worker.post(Worker.COVER, new Runnable() {
            @Override public void run() { books.warm(); covers.enqueueAll(); worker.ui.post(new Runnable() { @Override public void run() { sync.start(); } }); }   // open DB, resume missing covers, then sync (D12: on app start)
        });
        onCreateMs = SystemClock.elapsedRealtime() - t0;
    }
}
