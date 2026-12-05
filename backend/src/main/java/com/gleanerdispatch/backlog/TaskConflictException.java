package com.gleanerdispatch.backlog;

/**
 * Thrown when a request is valid but does not fit the task's current state, for example
 * approving a task that is already running, or creating a task whose id is taken.
 * The API answers 409 Conflict.
 */
public class TaskConflictException extends RuntimeException {

    public TaskConflictException(String message) {
        super(message);
    }
}
