package com.gleanerdispatch.usage;

/** Thrown when a sample points at a window that is not in config/plans.yaml. */
public class UnknownWindowException extends RuntimeException {

    public UnknownWindowException(String windowId) {
        super("Unknown usage window '" + windowId + "'. Windows are defined in config/plans.yaml.");
    }
}
