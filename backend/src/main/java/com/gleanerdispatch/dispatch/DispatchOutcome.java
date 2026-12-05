package com.gleanerdispatch.dispatch;

/** What the dispatcher decided about one task in one tick. Stored in lower case in the database. */
public enum DispatchOutcome {
    /** Dry-run mode: the task fits and would have been started. */
    WOULD_RUN,
    /** Live mode: the task was handed to the runner. */
    LAUNCHED,
    /** The task was left for a later tick; the reason says why. */
    SKIPPED,
    /** No task was looked at in this tick: everything is paused, or nothing is ready. */
    IDLE
}
