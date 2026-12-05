package com.gleanerdispatch.forecast;

import java.time.Instant;

/**
 * The time one of the app's own runs occupied a plan. The forecast leaves burn measured in
 * such a stretch out of the owner's baseline (see {@link OwnRuns}).
 *
 * @param from when the run was handed to the runner
 * @param to   when it ended; null while it is still going
 */
public record RunInterval(Instant from, Instant to) {
}
