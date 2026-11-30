package com.gleanerdispatch.runner;

import java.io.IOException;

/**
 * What the runner gives an executor while a job runs. Its one job is to make stopping
 * reliable: every child process is started through {@link #start}, so the runner knows what
 * to kill when the run is cancelled or runs out of time.
 */
public interface RunContext {

    /**
     * Starts a child process and remembers it. When the run is stopped, the runner kills the
     * process and everything it started.
     *
     * @throws RunStoppedException when the run has already been stopped; nothing is started
     */
    Process start(ProcessBuilder builder) throws IOException;

    /**
     * Null while the run may go on; {@link RunStatus#TIMED_OUT} or {@link RunStatus#CANCELLED}
     * once it must stop. Executors check this after a child process ends, because a killed
     * process looks like one that failed on its own.
     */
    RunStatus stopReason();

    /** @throws RunStoppedException when the run has been stopped */
    default void checkNotStopped() {
        RunStatus reason = stopReason();
        if (reason != null) {
            throw new RunStoppedException(reason);
        }
    }
}
