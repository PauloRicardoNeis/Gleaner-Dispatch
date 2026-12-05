package com.gleanerdispatch.dispatch;

/** Thrown when a plan id is not in config/plans.yaml. The API answers 404. */
public class UnknownPlanException extends RuntimeException {

    public UnknownPlanException(String planId) {
        super("Unknown plan '" + planId + "'");
    }
}
