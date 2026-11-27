package app.quire.eink.core;

import android.os.Handler;
import android.os.Looper;
import android.os.Process;

import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The one background thread. All MuPDF calls (render, layout, covers, indexing) run here:
 * MuPDF documents are not thread-safe and the CPU has two slow cores.
 * Lower priority number runs first; equal priorities run in submit order.
 */
public final class Worker {
    /** LAYOUT: the open book's page counting and link extraction (between PREFETCH and COVER, so indexing never delays them). */
    public static final int RENDER = 0, PREFETCH = 1, LAYOUT = 2, COVER = 3, INDEX = 4;
    /** Set while a book is open in the reader: background cover extraction waits (a huge PDF can hold the worker ~20 s). */
    public volatile boolean readerOpen;

    private static final AtomicLong SEQ = new AtomicLong();
    private final PriorityBlockingQueue<Job> queue = new PriorityBlockingQueue<>();
    public final Handler ui = new Handler(Looper.getMainLooper());

    public Worker() {
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND + Process.THREAD_PRIORITY_MORE_FAVORABLE);
                for (;;) {
                    try { queue.take().r.run(); }
                    catch (InterruptedException e) { return; }
                    catch (Throwable e) { android.util.Log.e("Quire", "worker job failed", e); }
                }
            }
        }, "quire-worker");
        t.setDaemon(true);
        t.start();
    }

    public void post(int priority, Runnable r) { queue.add(new Job(priority, r)); }

    /** Drop queued (not running) jobs of this priority, e.g. stale prefetches after a jump. */
    public void cancel(int priority) {
        for (Job j : queue.toArray(new Job[0])) if (j.p == priority) queue.remove(j);
    }

    private static final class Job implements Comparable<Job> {
        final int p; final long seq = SEQ.incrementAndGet(); final Runnable r;
        Job(int p, Runnable r) { this.p = p; this.r = r; }
        @Override public int compareTo(Job o) { return p != o.p ? (p < o.p ? -1 : 1) : (seq < o.seq ? -1 : seq > o.seq ? 1 : 0); }
    }
}
