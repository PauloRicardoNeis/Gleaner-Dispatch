package com.gleanerdispatch.forecast;

import java.time.Duration;
import java.time.Instant;

/**
 * How much of a window was spent between two consecutive readings of the same cycle.
 * The raw material of the forecast: {@link BurnBaseline} and {@link LeftoverProjector} both
 * learn from a list of these.
 *
 * @param burnPercent percentage points spent between {@code from} and {@code to}, never negative
 */
public record BurnSpan(Instant from, Instant to, double burnPercent) {

    public double hours() {
        return hoursBetween(from, to);
    }

    static double hoursBetween(Instant from, Instant to) {
        return Duration.between(from, to).toMillis() / 3_600_000.0;
    }
}
