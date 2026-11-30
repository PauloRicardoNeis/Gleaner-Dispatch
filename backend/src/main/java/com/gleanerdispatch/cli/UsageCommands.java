package com.gleanerdispatch.cli;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The commands about quota: {@code status} (every window with its reading and forecast),
 * {@code sample} (type a reading by hand), {@code events} and {@code collectors}.
 */
final class UsageCommands {

    private static final int DEFAULT_EVENTS = 20;

    private UsageCommands() {
    }

    /** GET /api/status, plus GET /api/dispatch when the backend has it. */
    static void status(CliContext ctx, CliArgs args) {
        String body = ctx.api().get("/api/status");
        if (ctx.printedRaw(args, body)) {
            return;
        }
        JsonNode status = ApiClient.parse(body);
        Format format = ctx.format();
        Instant lastTick = Format.instant(status.get("lastTickAt"));
        ctx.out().println("Gleaner Dispatch at " + ctx.api().baseUrl());
        ctx.out().println("Last tick: " + (lastTick == null ? "none yet" : format.timeWithDistance(lastTick)));
        String dispatch = dispatchLine(ctx);
        if (dispatch != null) {
            ctx.out().println("Dispatch:  " + dispatch);
        }
        ctx.out().println();

        TextTable table = new TextTable("PLAN", "WINDOW", "USED", "RESETS IN", "READING",
                "LEFTOVER P10/P50/P90", "SPENDABLE", "FORECAST");
        for (JsonNode planStatus : status.path("plans")) {
            String planName = text(planStatus.path("plan"), "name");
            if (planName == null) {
                planName = text(planStatus.path("plan"), "id");
            }
            for (JsonNode window : planStatus.path("windows")) {
                JsonNode latest = window.path("latest");
                JsonNode forecast = window.path("forecast");
                Instant resetsAt = Format.instant(latest.get("resetsAt"));
                if (resetsAt == null) {
                    resetsAt = Format.instant(forecast.get("resetsAt"));
                }
                table.row(
                        planName,
                        text(window, "windowId"),
                        latest.isObject() ? Format.percent(number(latest, "usedPercent")) : null,
                        format.until(resetsAt),
                        latest.isObject()
                                ? format.ago(Format.instant(latest.get("takenAt"))) + ", " + Format.word(text(latest, "source"))
                                : "no reading",
                        forecast.isObject() ? leftover(forecast) : null,
                        forecast.isObject() ? Format.percent(number(forecast, "spendablePercent")) : null,
                        forecast.isObject() ? forecastStatus(forecast) : "none yet");
            }
        }
        if (table.isEmpty()) {
            ctx.out().println("No plans. Add them to config/plans.yaml and restart.");
        } else {
            ctx.print(table.render());
        }
    }

    /**
     * The dispatcher's state in one line, or null when the backend has no dispatcher yet or
     * the question fails. Its fields are not fixed, so whatever simple fields it has are listed.
     */
    private static String dispatchLine(CliContext ctx) {
        JsonNode dispatch;
        try {
            dispatch = ApiClient.parse(ctx.api().get("/api/dispatch"));
        } catch (CliException e) {
            return null;
        }
        if (dispatch == null || !dispatch.isObject()) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, JsonNode> field : dispatch.properties()) {
            JsonNode value = field.getValue();
            // Lists and nested objects (plans, decisions) belong to `gleaner dispatch`, not this one line.
            if (value.isNull() || value.isObject() || (value.isArray() && (value.isEmpty() || value.get(0).isContainer()))) {
                continue;
            }
            String label = Format.label(field.getKey()).toLowerCase(Locale.ROOT);
            if (value.isBoolean()) {
                parts.add((value.booleanValue() ? "" : "not ") + label);
            } else if (value.isArray()) {
                List<String> items = new ArrayList<>();
                for (JsonNode item : value) {
                    items.add(item.isContainer() ? item.toString() : ctx.format().value(item, false));
                }
                parts.add(label + " " + String.join(" ", items));
            } else if (value.isObject()) {
                parts.add(label + " " + value);
            } else {
                parts.add(label + " " + ctx.format().value(value, false));
            }
        }
        return parts.isEmpty() ? null : String.join(", ", parts);
    }

    private static String leftover(JsonNode forecast) {
        Double p10 = number(forecast, "leftoverP10");
        Double p50 = number(forecast, "leftoverP50");
        Double p90 = number(forecast, "leftoverP90");
        if (p10 == null && p50 == null && p90 == null) {
            return null;
        }
        return Format.percent(p10) + " / " + Format.percent(p50) + " / " + Format.percent(p90);
    }

    /** "ok", "cold start" or "stale", with a note when the plan's protected hours block spending. */
    private static String forecastStatus(JsonNode forecast) {
        String status = text(forecast, "status");
        String words = status == null ? "-" : Format.word(status).replace('_', ' ');
        return forecast.path("inProtectedHours").asBoolean(false) ? words + ", protected hours" : words;
    }

    /** POST /api/usage/samples. */
    static void sample(CliContext ctx, CliArgs args) {
        ObjectNode request = ApiClient.newObject();
        request.put("windowId", args.positional(0));
        double usedPercent = CliArgs.number(args.positional(1), "usedPercent");
        if (usedPercent < 0 || usedPercent > 100) {
            throw CliException.usage("usedPercent must be between 0 and 100, got " + args.positional(1));
        }
        request.put("usedPercent", usedPercent);
        if (args.option("resets-at") != null) {
            request.put("resetsAt", ctx.format().parseTime(args.option("resets-at"), "--resets-at").toString());
        }
        if (args.option("note") != null) {
            request.put("note", args.option("note"));
        }
        String body = ctx.api().post("/api/usage/samples", request);
        if (ctx.printedRaw(args, body)) {
            return;
        }
        JsonNode sample = ApiClient.parse(body);
        Instant resetsAt = Format.instant(sample.get("resetsAt"));
        ctx.out().println("Recorded " + text(sample, "windowId") + " at " + Format.percent(number(sample, "usedPercent"))
                + " used" + (resetsAt == null ? "." : ", resets " + ctx.format().timeWithDistance(resetsAt) + "."));
    }

    /** GET /api/events, newest last. The backend sends its last 100; the newest {@code --limit} are shown. */
    static void events(CliContext ctx, CliArgs args) {
        Integer asked = args.intOption("limit");
        int limit = asked == null ? DEFAULT_EVENTS : asked;
        if (limit < 1) {
            throw CliException.usage("--limit must be at least 1");
        }
        String body = ctx.api().get("/api/events?limit=" + limit);
        if (ctx.printedRaw(args, body)) {
            return;
        }
        List<JsonNode> events = new ArrayList<>();
        for (JsonNode event : ApiClient.parse(body)) {
            events.add(event);
        }
        events.sort(java.util.Comparator.comparing(event -> {
            Instant at = Format.instant(event.get("at"));
            return at == null ? Instant.EPOCH : at;
        }));
        if (events.isEmpty()) {
            ctx.out().println("No events yet.");
            return;
        }
        TextTable table = new TextTable("TIME", "TYPE", "MESSAGE");
        for (JsonNode event : events.subList(Math.max(0, events.size() - limit), events.size())) {
            table.row(ctx.format().time(Format.instant(event.get("at"))), text(event, "type"), oneLine(text(event, "message")));
        }
        ctx.print(table.render());
    }

    /** GET /api/collectors. */
    static void collectors(CliContext ctx, CliArgs args) {
        String body = ctx.api().get("/api/collectors");
        if (ctx.printedRaw(args, body)) {
            return;
        }
        TextTable table = new TextTable("COLLECTOR", "SOURCE", "STATE", "LAST GOOD", "BROKEN SINCE", "FAILED", "LAST ERROR");
        for (JsonNode source : ApiClient.parse(body)) {
            Instant lastGood = Format.instant(source.get("lastGoodAt"));
            Instant brokenSince = Format.instant(source.get("brokenSince"));
            int failed = source.path("failedAttempts").asInt(0);
            table.row(
                    text(source, "collector"),
                    text(source, "source"),
                    Format.word(text(source, "state")),
                    lastGood == null ? null : ctx.format().ago(lastGood),
                    brokenSince == null ? null : ctx.format().time(brokenSince),
                    failed == 0 ? null : String.valueOf(failed),
                    oneLine(text(source, "lastError")));
        }
        if (table.isEmpty()) {
            ctx.out().println("No collector has reported yet. The first tick runs a few seconds after the backend starts.");
        } else {
            ctx.print(table.render());
        }
    }

    static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asString();
    }

    static Double number(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || !value.isNumber() ? null : value.doubleValue();
    }

    private static String oneLine(String text) {
        return text == null ? null : text.strip().replaceAll("\\s+", " ");
    }
}
