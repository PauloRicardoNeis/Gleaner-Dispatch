package com.gleanerdispatch.usage;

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
}
