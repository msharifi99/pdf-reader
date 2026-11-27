package app.quire.eink.ui.common;

import android.os.Process;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * One light background thread for the library's DB reads and writes (a few ms each). The MuPDF worker can sit in a
 * 20 s cover extraction, so UI queries must not queue behind it. Never use it for MuPDF.
 */
public final class Bg {
    private Bg() {}

    private static final ExecutorService EX = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override public Thread newThread(final Runnable r) {
            return new Thread(new Runnable() {
                @Override public void run() {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                    r.run();
                }
            }, "quire-ui-db");
        }
    });

    public static void post(final Runnable r) {
        EX.execute(new Runnable() {
            @Override public void run() {
                try { r.run(); } catch (Throwable e) { android.util.Log.e("Quire", "bg job failed", e); }
            }
        });
    }
}
