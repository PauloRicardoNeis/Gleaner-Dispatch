package com.gleanerdispatch.runner.collectors;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Small JSON helpers shared by the collectors. Jackson is the JSON library Spring Boot ships with. */
final class CollectorJson {

    /** Thread-safe and reusable, so one instance serves every collector. */
    static final ObjectMapper MAPPER = new ObjectMapper();

    /** Numbers below this are Unix seconds, numbers above are milliseconds (seconds reach it in the year 2286). */
    private static final long SECONDS_LIMIT = 10_000_000_000L;

    private CollectorJson() {
    }

    /**
     * Reads a time that may be ISO-8601 text ({@code 2026-11-30T05:00:00+00:00}) or a Unix
     * timestamp in seconds or milliseconds. Returns null for anything else, including JSON null
     * and numbers too large or too small to be a time.
     */
    static Instant instant(JsonNode node) {
        if (node == null) {
            return null;
        }
        try {
            if (node.isNumber()) {
                if (!node.canConvertToLong()) {
                    return null;
                }
                long value = node.asLong();
                return value < SECONDS_LIMIT ? Instant.ofEpochSecond(value) : Instant.ofEpochMilli(value);
            }
            if (node.isString()) {
                return OffsetDateTime.parse(node.asString()).toInstant();
            }
        } catch (DateTimeException e) {
            // Out of Instant's range, or text that is not a time (DateTimeParseException is one too).
            return null;
        }
        return null;
    }
}
