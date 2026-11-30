package com.gleanerdispatch.usage;

import java.time.Instant;

/**
 * One reading of how much of a window is spent.
 *
 * @param usedPercent 0 to 100
 * @param resetsAt    when the window next resets, or null if the source did not say
 * @param note        free text, optional
 */
public record UsageSample(
        long id,
        String windowId,
        Instant takenAt,
        double usedPercent,
        Instant resetsAt,
        SampleSource source,
        String note) {
}
