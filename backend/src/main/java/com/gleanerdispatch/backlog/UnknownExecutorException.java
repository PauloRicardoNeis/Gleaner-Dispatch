package com.gleanerdispatch.backlog;

/** Thrown when an executor is not in config/routes.yaml (or was removed from it). The API answers 404. */
public class UnknownExecutorException extends RuntimeException {

    public UnknownExecutorException(String executorId) {
        super("Unknown executor '" + executorId + "'. Executors are defined in config/routes.yaml.");
    }
}
