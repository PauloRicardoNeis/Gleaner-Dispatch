package com.gleanerdispatch.dispatch;

/** How a run was started. Stored in {@code run.trigger}, written in lower case. */
public enum RunTrigger {

    /** The dispatcher picked the task in live mode; a dispatch decision names the run. */
    DISPATCHED,

    /** The owner started it by hand: POST /api/tasks/{id}/run-now, or {@code gleaner run-now}. */
    RUN_NOW
}
