package com.gleanerdispatch.runner;

/**
 * Where a run is in its life. Stored in the database in lower case.
 *
 * <pre>
 * queued --> running --> succeeded | failed | timed_out | cancelled
 * </pre>
 */
public enum RunStatus {
    /** Handed to the runner, waiting for a free worker. */
    QUEUED,
    /** The agent is working. */
    RUNNING,
    /** The agent finished and its work was delivered. */
    SUCCEEDED,
    /** Something went wrong; the run's message says what. */
    FAILED,
    /** Stopped because it ran longer than the task's {@code max_minutes}. */
    TIMED_OUT,
    /** Stopped by the owner. */
    CANCELLED;

    /** True while the run still occupies its plan. */
    public boolean isActive() {
        return this == QUEUED || this == RUNNING;
    }
}
