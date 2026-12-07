package com.gleanerdispatch.runner.collectors;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.stereotype.Component;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * The newest rate limits Claude Code reported to its status line.
 *
 * <p>Claude Code runs a status line command after each answer and passes it a JSON object on
 * standard input. For Pro and Max subscribers that object has {@code rate_limits}: for each window
 * ({@code five_hour}, {@code seven_day}) the percentage used and the reset time in Unix seconds.
 * This is documented ("Customize your status line", code.claude.com), unlike the OAuth usage
 * endpoint. When the status line command posts that JSON to
 * {@code POST /api/collectors/claude/statusline}, the backend keeps the rate limits here, and
 * {@link ClaudeStatusLineSource} offers them as the Claude collector's second source.
 *
 * <p>Only {@code rate_limits} is read. The rest of the object (folder, session, model, cost) is
 * neither kept nor logged.
 */
@Component
public class ClaudeStatusLine {

    /** The readings of one post and when it arrived. */
    public record Snapshot(Instant receivedAt, List<WindowReading> readings) {
    }

    private final Clock clock;
    private final AtomicReference<Snapshot> latest = new AtomicReference<>();

    public ClaudeStatusLine(Clock clock) {
        this.clock = clock;
    }

    /**
     * Keeps the rate limits of one status line object. An object without rate limits (an API key
     * user, or before the session's first answer) changes nothing. Returns what was kept.
     */
    public List<WindowReading> accept(JsonNode statusLine) {
        Instant now = clock.instant();
        List<WindowReading> readings = parse(statusLine, now);
        if (!readings.isEmpty()) {
            latest.set(new Snapshot(now, readings));
        }
        return readings;
    }

    /**
     * Like {@link #accept(JsonNode)}, for the text of a request body.
     *
     * @throws IllegalArgumentException when the text is not a JSON object
     */
    public List<WindowReading> acceptText(String json) {
        JsonNode node;
        try {
            node = CollectorJson.MAPPER.readTree(json);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("The status line data is not JSON");
        }
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("The status line data is not a JSON object");
        }
        return accept(node);
    }

    /** The newest kept snapshot, or null if nothing has been posted since the backend started. */
    public Snapshot latest() {
        return latest.get();
    }

    /**
     * Reads {@code rate_limits}: every entry with a {@code used_percentage} becomes a reading of
     * the window kind of the same name ({@code five_hour}, {@code seven_day}; anything newer is
     * kept too and matched against plans.yaml like any kind). Entries whose reset time has
     * passed are left out, as Claude Code itself drops them.
     */
    static List<WindowReading> parse(JsonNode statusLine, Instant now) {
        JsonNode limits = statusLine == null ? null : statusLine.get("rate_limits");
        if (limits == null || !limits.isObject()) {
            return List.of();
        }
        List<WindowReading> readings = new ArrayList<>();
        for (Map.Entry<String, JsonNode> entry : limits.properties()) {
            JsonNode window = entry.getValue();
            JsonNode used = window == null ? null : window.get("used_percentage");
            if (used == null || !used.isNumber()) {
                continue;
            }
            double percent = used.asDouble();
            if (!Double.isFinite(percent) || percent < 0) {
                continue;
            }
            Instant resetsAt = CollectorJson.instant(window.get("resets_at"));
            if (resetsAt != null && !resetsAt.isAfter(now)) {
                continue;
            }
            readings.add(new WindowReading(entry.getKey(), null, Math.min(percent, 100), resetsAt, now));
        }
        return List.copyOf(readings);
    }

    /** A short line for the status bar: {@code Gleaner · 5h 23% · 7d 41%}. */
    public static String line(List<WindowReading> readings) {
        StringBuilder line = new StringBuilder("Gleaner");
        for (WindowReading reading : readings) {
            String label = switch (reading.kind()) {
                case "five_hour" -> "5h";
                case "seven_day" -> "7d";
                default -> reading.kind().replace('_', ' ');
            };
            line.append(" · ").append(label).append(' ').append(Math.round(reading.usedPercent())).append('%');
        }
        return line.toString();
    }
}
