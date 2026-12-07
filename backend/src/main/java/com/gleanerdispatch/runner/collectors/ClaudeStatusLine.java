package com.gleanerdispatch.runner.collectors;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
 * <h2>How old a reading is</h2>
 *
 * <p>The object says nothing about when its rate limits were measured. They come from the
 * session's last API response, but Claude Code also redraws the status line without one (a new
 * session or a resumed one, a permission or vim mode change, a reset time passing), and an idle
 * session posts the same old numbers each time. So a post is not proof that its numbers are new.
 * What is known: when a session's numbers differ from what that session posted before, an API
 * response came in between, and Claude Code redraws within a second of an answer. A reading is
 * therefore dated by when its session's numbers last changed, not by when it was posted; a post
 * that repeats a session's numbers keeps the earlier time. Sessions are told apart by
 * {@code session_id}, held in memory only. Limit: the first post of a session since the backend
 * started is dated on arrival, even if that session has been idle for a while.
 *
 * <p>Only {@code rate_limits} and {@code session_id} are read. The rest of the object (folder,
 * model, cost) is neither kept nor logged.
 */
@Component
public class ClaudeStatusLine {

    /** Sessions remembered for dating readings; older ones are forgotten first. */
    static final int REMEMBERED_SESSIONS = 32;

    /**
     * Readings with the same numbers, all dated {@code takenAt}: when these numbers were first
     * posted by their session.
     */
    public record Snapshot(Instant takenAt, List<WindowReading> readings) {
    }

    private final Clock clock;
    /** Session id to the last snapshot that session posted. Guarded by {@code this}. */
    private final Map<String, Snapshot> sessions = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Snapshot> eldest) {
            return size() > REMEMBERED_SESSIONS;
        }
    };
    private final AtomicReference<Snapshot> latest = new AtomicReference<>();

    public ClaudeStatusLine(Clock clock) {
        this.clock = clock;
    }

    /**
     * Keeps the rate limits of one status line object. An object without rate limits (an API key
     * user, or before the session's first answer) changes nothing. Returns the readings of this
     * post, dated as explained in the class comment.
     */
    public synchronized List<WindowReading> accept(JsonNode statusLine) {
        // Read the time inside the lock, so posts are dated in the order they are handled.
        Instant now = clock.instant();
        List<WindowReading> posted = parse(statusLine, now);
        if (posted.isEmpty()) {
            return posted;
        }
        String session = sessionId(statusLine);
        Snapshot previous = sessions.get(session);
        Instant takenAt = previous != null && sameNumbers(previous.readings(), posted) ? previous.takenAt() : now;
        Snapshot snapshot = new Snapshot(takenAt, posted.stream()
                .map(r -> new WindowReading(r.kind(), r.lengthMinutes(), r.usedPercent(), r.resetsAt(), takenAt))
                .toList());
        sessions.put(session, snapshot);
        // Another session's newer numbers win over this one's older ones; equal times mean the
        // same numbers, and the later post is kept (it may have dropped a window that reset).
        latest.accumulateAndGet(snapshot,
                (current, candidate) -> current != null && candidate.takenAt().isBefore(current.takenAt())
                        ? current : candidate);
        return snapshot.readings();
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
     * passed are left out, as Claude Code itself drops them, and so are entries whose reset time
     * is there but is not a time. The readings are dated {@code now}.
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
            JsonNode resetsAtNode = window.get("resets_at");
            Instant resetsAt = CollectorJson.instant(resetsAtNode);
            boolean resetGiven = resetsAtNode != null && !resetsAtNode.isNull();
            if (resetGiven && resetsAt == null) {
                continue;
            }
            if (resetsAt != null && !resetsAt.isAfter(now)) {
                continue;
            }
            readings.add(new WindowReading(entry.getKey(), null, Math.min(percent, 100), resetsAt, now));
        }
        return List.copyOf(readings);
    }

    /** The session the object came from; objects without one count as one unnamed session. */
    private static String sessionId(JsonNode statusLine) {
        JsonNode id = statusLine.get("session_id");
        return id != null && id.isString() ? id.asString() : "";
    }

    /** True when every posted window was in the previous post with the same numbers (a window that reset may be gone). */
    private static boolean sameNumbers(List<WindowReading> previous, List<WindowReading> posted) {
        return posted.stream().allMatch(reading -> previous.stream().anyMatch(before ->
                before.kind().equals(reading.kind())
                        && before.usedPercent() == reading.usedPercent()
                        && Objects.equals(before.resetsAt(), reading.resetsAt())));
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
