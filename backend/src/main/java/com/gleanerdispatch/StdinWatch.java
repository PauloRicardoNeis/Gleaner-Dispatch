package com.gleanerdispatch;

import java.io.IOException;
import java.io.InputStream;

/**
 * Ends the app when its standard input is closed, if it was started with
 * {@code GLEANER_EXIT_WHEN_STDIN_CLOSES=true}.
 *
 * <p>The desktop app starts the backend as a child and keeps a pipe to its standard input open
 * for as long as it lives. When the desktop app quits, crashes or is killed, the system closes
 * that pipe, this watch reads the end of it, and the backend shuts down the normal way: running
 * agents are stopped (see {@code Runner#shutdown}) and the database is closed. Without it, a
 * desktop app that was killed would leave the backend, and the agents it started, running with
 * no window to stop them. It works the same on Windows, Linux and macOS, which no signal does.
 *
 * <p>Started from {@code main}, before Spring, so a desktop app that goes away while the
 * backend is still starting is noticed too.
 */
public final class StdinWatch {

    static final String VARIABLE = "GLEANER_EXIT_WHEN_STDIN_CLOSES";

    private StdinWatch() {
    }

    /** True when the variable asks for the watch ({@code true}, in any case). */
    static boolean wanted(String value) {
        return value != null && value.trim().equalsIgnoreCase("true");
    }

    /**
     * Reads {@code in} on a background thread and throws away what it reads. When the stream
     * ends or fails, runs {@code onClosed} once.
     */
    static Thread start(InputStream in, Runnable onClosed) {
        Thread thread = new Thread(() -> {
            byte[] buffer = new byte[256];
            try {
                while (in.read(buffer) >= 0) {
                    // nothing is ever sent; anything that is, is ignored
                }
            } catch (IOException e) {
                // a broken pipe means the same as a closed one
            }
            onClosed.run();
        }, "stdin-watch");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }
}
