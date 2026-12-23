package com.markoutte.textviewer;

import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Shared background executor for short-lived I/O and processing tasks. */
final class AppExecutors {
    private static final AtomicInteger COUNTER = new AtomicInteger();
    private static final ExecutorService IO = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "app-io-" + COUNTER.incrementAndGet());
        thread.setDaemon(true);
        return thread;
    });

    private static final ExecutorService BACKGROUND = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            runnable.run();
        }, "app-bg-" + COUNTER.incrementAndGet());
        thread.setDaemon(true);
        return thread;
    });

    private AppExecutors() {}

    static Executor io() {
        return IO;
    }

    /** Executor whose threads run at background priority. */
    static Executor background() {
        return BACKGROUND;
    }
}
