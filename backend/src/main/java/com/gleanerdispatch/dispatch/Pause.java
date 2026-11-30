package com.gleanerdispatch.dispatch;

import java.time.Instant;

/**
 * One active pause.
 *
 * @param scope  {@link #ALL} for everything, otherwise a plan id
 * @param reason free text from whoever paused it, or null
 */
public record Pause(String scope, Instant pausedAt, String reason) {

    /** The scope of the "pause everything" switch. */
    public static final String ALL = "all";
}
