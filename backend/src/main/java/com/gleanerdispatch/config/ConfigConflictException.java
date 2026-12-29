package com.gleanerdispatch.config;

/**
 * A file of the config folder cannot be changed as it is now: it has a mistake, or the place to
 * change is written in a way the app does not edit. Nothing was written; the message says what
 * to fix by hand. The API answers 409 Conflict.
 */
public class ConfigConflictException extends RuntimeException {

    public ConfigConflictException(String message) {
        super(message);
    }
}
