package com.gleanerdispatch.backlog;

/** Thrown when no task has the given id. The API answers 404. */
public class TaskNotFoundException extends RuntimeException {

    public TaskNotFoundException(String taskId) {
        super("Unknown task '" + taskId + "'.");
    }
}
