package com.gleanerdispatch.runner.collectors;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * Turns the JSON from Claude's usage endpoint into readings. The {@code rate_limits} object of
 * Claude Code's own {@code get_usage} answer has the same shape. The response looks like
 *
 * <pre>
 * {"five_hour": {"utilization": 42.0, "resets_at": "2026-11-30T05:00:00+00:00"},
 *  "seven_day": {"utilization": 61.0, "resets_at": "..."},
 *  "seven_day_opus": null, ...}
 * </pre>
 *
 * Every top-level key whose value is an object with a numeric {@code utilization} becomes a
 * reading whose kind is the key, so a window Anthropic adds later needs no code change: list
 * it in plans.yaml and it is picked up. {@code extra_usage} (pay-as-you-go credits) is left
 * out because it is money, not a window that resets.
 */
public final class ClaudeUsageParser {

    private ClaudeUsageParser() {
    }

    public static List<WindowReading> parse(String json) throws SourceException {
        JsonNode root;
        try {
            root = CollectorJson.MAPPER.readTree(json);
        } catch (JacksonException e) {
            throw new SourceException("Claude usage response is not valid JSON.");
        }
        return parse(root);
    }

    /** The same, for JSON already read: also the {@code rate_limits} object of Claude Code's {@code get_usage}. */
    public static List<WindowReading> parse(JsonNode root) throws SourceException {
        List<WindowReading> readings = new ArrayList<>();
        for (Map.Entry<String, JsonNode> entry : root.properties()) {
            JsonNode window = entry.getValue();
            if (entry.getKey().equals("extra_usage") || !window.path("utilization").isNumber()) {
                continue;
            }
            readings.add(new WindowReading(entry.getKey(), null, window.path("utilization").asDouble(),
                    CollectorJson.instant(window.get("resets_at")), null));
        }
        if (readings.isEmpty()) {
            throw new SourceException("Claude usage response had no usage windows; the format may have changed.");
        }
        return readings;
    }
}
