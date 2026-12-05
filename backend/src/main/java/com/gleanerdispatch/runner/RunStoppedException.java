package com.gleanerdispatch.runner;

/** Thrown inside an executor when its run was cancelled or timed out, to unwind quickly. */
public class RunStoppedException extends RuntimeException {

    private final RunStatus reason;

    public RunStoppedException(RunStatus reason) {
        super("The run was stopped: " + reason);
        this.reason = reason;
    }

    public RunStatus reason() {
        return reason;
    }
}
