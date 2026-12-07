package com.gleanerdispatch.runner.collectors;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * Turns the answer of Gemini Code Assist's {@code retrieveUserQuota} into readings. The answer
 * looks like
 *
 * <pre>
 * {"buckets": [
 *   {"modelId": "gemini-2.5-pro", "tokenType": "REQUESTS", "remainingFraction": 0.82,
 *    "remainingAmount": "820", "resetTime": "2026-12-08T07:00:00Z"},
 *   {"modelId": "gemini-2.5-flash", ...}]}
 * </pre>
 *
 * (the field names are Gemini CLI's own {@code BucketInfo} type). Each model becomes a reading
 * whose kind is the model id, for anyone who wants a window per model in plans.yaml. A model
 * with several buckets keeps its most used one. On top of that comes one {@code daily} reading
 * (1440 minutes) for the whole plan: the most used bucket of all, so the app never believes
 * there is more left than the tightest model has.
 */
public final class GeminiQuotaParser {

    /** The kind of the whole-plan reading; the default plans.yaml has a window of this kind. */
    public static final String DAILY = "daily";
    static final int DAILY_MINUTES = 24 * 60;

    private GeminiQuotaParser() {
    }

    public static List<WindowReading> parse(String json) throws SourceException {
        JsonNode root;
        try {
            root = CollectorJson.MAPPER.readTree(json);
        } catch (JacksonException e) {
            throw new SourceException("Gemini quota response is not valid JSON.");
        }
        Map<String, WindowReading> byModel = new LinkedHashMap<>();
        for (JsonNode bucket : root.path("buckets")) {
            JsonNode fraction = bucket.path("remainingFraction");
            String model = bucket.path("modelId").asString("");
            if (!fraction.isNumber() || model.isBlank()) {
                continue;
            }
            double used = 100.0 * (1.0 - Math.clamp(fraction.asDouble(), 0.0, 1.0));
            Instant resetsAt = CollectorJson.instant(bucket.get("resetTime"));
            WindowReading reading = new WindowReading(model, null, used, resetsAt, null);
            byModel.merge(model, reading, (a, b) -> a.usedPercent() >= b.usedPercent() ? a : b);
        }
        if (byModel.isEmpty()) {
            throw new SourceException("Gemini quota response had no quota buckets; the format may have changed.");
        }
        List<WindowReading> readings = new ArrayList<>(byModel.values());
        WindowReading tightest = readings.stream().max(Comparator.comparingDouble(WindowReading::usedPercent)).orElseThrow();
        readings.add(new WindowReading(DAILY, DAILY_MINUTES, tightest.usedPercent(), tightest.resetsAt(), null));
        return readings;
    }
}
