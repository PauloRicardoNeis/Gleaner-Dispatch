package com.gleanerdispatch.dispatch;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.OptionalDouble;

import com.gleanerdispatch.dispatch.Run.WindowUsage;

/**
 * Works out what a run cost: how far a usage window rose between the reading taken when the
 * run started and a later reading. No database and no Spring in here.
 *
 * <p>The answer is "unknown" rather than a guess whenever the two readings cannot be trusted
 * to bracket the run:
 * <ul>
 * <li>a reading is missing;</li>
 * <li>the first reading was taken more than {@link #MAX_READING_AGE} before the run started,
 * or the second more than that before the moment it stands for (this is what happens on a
 * plan with no working collector, where the newest reading can be hours old);</li>
 * <li>the second reading is not newer than the first;</li>
 * <li>usage went down, which means the window reset in between.</li>
 * </ul>
 *
 * The rise is everything spent on the plan in that time, the owner's own use included. That
 * cannot be told apart, so the cost of a run errs on the high side.
 */
public final class RunCost {

    /** A reading older than this does not describe "now" well enough to measure a run with. */
    public static final Duration MAX_READING_AGE = Duration.ofMinutes(5);

    private RunCost() {
    }

    /**
     * @param before    the plan's windows when the run started
     * @param later     the plan's windows now, or when the run ended
     * @param windowId  the window to measure in
     * @param startedAt when the run was handed to the runner
     * @param at        the moment {@code later} stands for
     * @return the rise in percentage points (0 or more), or empty when it cannot be measured
     */
    public static OptionalDouble rise(List<WindowUsage> before, List<WindowUsage> later, String windowId,
            Instant startedAt, Instant at) {
        WindowUsage first = find(before, windowId);
        WindowUsage second = find(later, windowId);
        if (first == null || second == null) {
            return OptionalDouble.empty();
        }
        if (first.takenAt().isBefore(startedAt.minus(MAX_READING_AGE)) || second.takenAt().isBefore(at.minus(MAX_READING_AGE))) {
            return OptionalDouble.empty();
        }
        if (!second.takenAt().isAfter(first.takenAt())) {
            return OptionalDouble.empty();
        }
        double rise = second.usedPercent() - first.usedPercent();
        return rise < 0 ? OptionalDouble.empty() : OptionalDouble.of(rise);
    }

    /** The window's entry if it has a reading, else null. */
    private static WindowUsage find(List<WindowUsage> usage, String windowId) {
        if (usage == null || windowId == null) {
            return null;
        }
        return usage.stream()
                .filter(entry -> entry.windowId().equals(windowId) && entry.usedPercent() != null && entry.takenAt() != null)
                .findFirst()
                .orElse(null);
    }
}
