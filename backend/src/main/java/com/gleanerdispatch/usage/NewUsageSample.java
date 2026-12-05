package com.gleanerdispatch.usage;

import java.time.Instant;

/**
 * A reading that has not been stored yet. Collectors and the API both produce these.
 *
 * @param takenAt null means "now"
 */
public record NewUsageSample(
        String windowId,
        Instant takenAt,
        double usedPercent,
        Instant resetsAt,
        SampleSource source,
        String note) {
}
