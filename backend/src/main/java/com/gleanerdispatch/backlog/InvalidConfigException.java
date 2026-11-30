package com.gleanerdispatch.backlog;

/**
 * A task or routes file (or a task sent to the API) is wrong: bad YAML, a missing field, an
 * unknown route. The message is written for the person who has to fix it. It extends
 * IllegalArgumentException so the API answers 400 Bad Request.
 */
public class InvalidConfigException extends IllegalArgumentException {

    public InvalidConfigException(String message) {
        super(message);
    }
}
