package com.gleanerdispatch.runner.collectors;

/** Thrown when a collector, or a source of one, does not exist in this app. The API answers 404. */
public class UnknownCollectorException extends RuntimeException {

    public UnknownCollectorException(String collector) {
        super("Unknown collector '" + collector + "'. GET /api/collectors lists the ones this app has.");
    }

    public UnknownCollectorException(String collector, String source) {
        super("Collector '%s' has no source '%s'.".formatted(collector, source));
    }
}
