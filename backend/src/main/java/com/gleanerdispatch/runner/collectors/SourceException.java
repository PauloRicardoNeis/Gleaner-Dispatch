package com.gleanerdispatch.runner.collectors;

/**
 * A usage source failed in a way we can explain. The message is written for the person
 * reading the event log, so it says what to do next where possible. It must never contain
 * a sign-in token.
 */
public class SourceException extends Exception {

    public SourceException(String message) {
        super(message);
    }
}
