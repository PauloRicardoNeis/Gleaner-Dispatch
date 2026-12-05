package com.gleanerdispatch.usage;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * A budget that resets on a schedule, such as Claude's 5-hour or weekly limit.
 *
 * @param id            {@code <plan id>.<kind>}, for example {@code claude-max.five_hour}
 * @param lengthMinutes window length, or null when it is unknown
 * @param limitUnit     what {@code usedPercent} in a sample is a percentage of; {@code percent} for now
 */
public record UsageWindow(String id, String planId, String kind, Integer lengthMinutes, String limitUnit) {

    public static String idFor(String planId, String kind) {
        return planId + "." + kind;
    }

    /**
     * The longest window of one plan (usually the weekly one). Task estimates, the cost of a
     * run and the protected last hours are all measured in it. Windows with unknown length do
     * not count, so the result is empty when no window has a known length. On a tie the first
     * id wins, so the answer is the same every time.
     */
    public static Optional<UsageWindow> longest(List<UsageWindow> planWindows) {
        return planWindows.stream()
                .filter(window -> window.lengthMinutes() != null)
                .max(Comparator.comparingInt(UsageWindow::lengthMinutes)
                        .thenComparing(UsageWindow::id, Comparator.reverseOrder()));
    }
}
