package com.gleanerdispatch.runner.collectors;

import java.time.Instant;

/**
 * One window's usage as a provider reported it, before it is matched to a window in
 * config/plans.yaml. {@link ProviderCollector} does the matching: by {@code kind} when the
 * provider names its windows (Claude), or by {@code lengthMinutes} when it only gives a
 * duration (Codex).
 *
 * @param kind          window kind such as {@code five_hour}, or null if only the length is known
 * @param lengthMinutes window length in minutes, or null if only the kind is known
 * @param usedPercent   0 to 100
 * @param resetsAt      when the window resets, or null if the source did not say
 * @param takenAt       when the reading was true; null means "now" (log files give an older time)
 */
public record WindowReading(String kind, Integer lengthMinutes, double usedPercent, Instant resetsAt, Instant takenAt) {
}
