package com.gleanerdispatch.runner.collectors;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;

/**
 * Turns Codex rate-limit JSON into readings. Codex reports the same thing in two spellings:
 *
 * <pre>
 * app-server (camelCase):   {"rateLimits": {"primary":   {"usedPercent": 25, "windowDurationMins": 300,   "resetsAt": 1764500000},
 *                                           "secondary": {"usedPercent": 40, "windowDurationMins": 10080, "resetsAt": 1764900000}}}
 * session logs (snake_case): {"rate_limits": {"primary": {"used_percent": 25.0, "window_minutes": 300, "resets_at": 1764500000}, ...}}
 * </pre>
 *
 * "primary" and "secondary" are only slots: on most plans primary is the 5-hour window and
 * secondary the weekly one, but not on all. So a window is identified by its duration
 * (300 minutes = {@code five_hour}, 10080 = {@code seven_day}), never by its slot.
 */
public final class CodexRateLimitsParser {

    private CodexRateLimitsParser() {
    }

    /** Reads the {@code result} of the app-server call {@code account/rateLimits/read}. */
    public static List<WindowReading> fromAppServer(JsonNode result) {
        JsonNode snapshot = result.path("rateLimits");
        if (!snapshot.isObject()) {
            // Newer servers also group limits by id; "codex" is the account-wide one.
            snapshot = result.path("rateLimitsByLimitId").path("codex");
        }
        List<WindowReading> readings = new ArrayList<>();
        for (String slot : List.of("primary", "secondary")) {
            JsonNode window = snapshot.path(slot);
            if (window.path("usedPercent").isNumber()) {
                readings.add(reading(window.path("usedPercent").asDouble(), window.get("windowDurationMins"),
                        CollectorJson.instant(window.get("resetsAt")), null));
            }
        }
        return readings;
    }

    /**
     * Reads the {@code rate_limits} object of a {@code token_count} event in a session log.
     *
     * @param takenAt when the event was written; the readings carry this time
     */
    public static List<WindowReading> fromSessionLog(JsonNode rateLimits, Instant takenAt) {
        List<WindowReading> readings = new ArrayList<>();
        for (String slot : List.of("primary", "secondary")) {
            JsonNode window = rateLimits.path(slot);
            if (!window.path("used_percent").isNumber()) {
                continue;
            }
            Instant resetsAt = CollectorJson.instant(window.get("resets_at"));
            if (resetsAt == null && window.path("resets_in_seconds").isNumber() && takenAt != null) {
                // Older Codex versions wrote "seconds from now" instead of a timestamp.
                resetsAt = takenAt.plusSeconds(window.path("resets_in_seconds").asLong());
            }
            readings.add(reading(window.path("used_percent").asDouble(), window.get("window_minutes"), resetsAt, takenAt));
        }
        return readings;
    }

    private static WindowReading reading(double usedPercent, JsonNode minutesNode, Instant resetsAt, Instant takenAt) {
        Integer minutes = minutesNode != null && minutesNode.isNumber() ? minutesNode.asInt() : null;
        return new WindowReading(kindFor(minutes), minutes, usedPercent, resetsAt, takenAt);
    }

    /** The window kind used in plans.yaml for a duration, or null for a duration we have no name for. */
    static String kindFor(Integer minutes) {
        if (minutes == null) {
            return null;
        }
        return switch (minutes) {
            case 300 -> "five_hour";
            case 1440 -> "daily";
            case 10080 -> "seven_day";
            default -> null;
        };
    }
}
