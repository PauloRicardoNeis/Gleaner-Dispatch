package com.gleanerdispatch.dispatch;

/**
 * Thrown when a run cannot start or stop because of the state things are in: the plan already
 * has an active run, the route has no executor, the run is already over. The API answers 409 Conflict.
 */
public class RunConflictException extends RuntimeException {

    public RunConflictException(String message) {
        super(message);
    }
}
