package com.gleanerdispatch.dispatch;

/** Thrown when no run has the given id, or the run has no transcript file. The API answers 404. */
public class RunNotFoundException extends RuntimeException {

    public RunNotFoundException(String message) {
        super(message);
    }

    public RunNotFoundException(long runId) {
        this("Unknown run " + runId + ".");
    }
}
