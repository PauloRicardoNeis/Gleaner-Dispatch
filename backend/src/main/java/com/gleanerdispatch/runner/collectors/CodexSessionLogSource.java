package com.gleanerdispatch.runner.collectors;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

import com.gleanerdispatch.usage.SampleSource;

/**
 * Codex's fallback source: the session log files Codex writes while you use it, at
 * {@code ~/.codex/sessions/YYYY/MM/DD/rollout-*.jsonl}. Each line is one JSON event; after
 * every model answer Codex writes a {@code token_count} event that carries the rate limits
 * the server reported:
 *
 * <pre>
 * {"timestamp":"2026-11-30T03:50:42.053Z","type":"event_msg",
 *  "payload":{"type":"token_count","info":{...},
 *             "rate_limits":{"primary":{"used_percent":25.0,"window_minutes":300,"resets_at":1764500000},
 *                            "secondary":{...}}}}
 * </pre>
 *
 * We take the newest such event. It only says what was true when Codex last ran, so it is
 * ignored when older than {@code maxAge}, and a window that has reset since is left out.
 */
public class CodexSessionLogSource implements UsageSource {

    private final Path sessionsDir;
    private final Duration maxAge;
    private final Clock clock;

    public CodexSessionLogSource(Path codexHome, Duration maxAge, Clock clock) {
        this.sessionsDir = codexHome.resolve("sessions");
        this.maxAge = maxAge;
        this.clock = clock;
    }

    @Override
    public String name() {
        return "session-logs";
    }

    @Override
    public SampleSource sampleSource() {
        return SampleSource.LOGS;
    }

    @Override
    public boolean available() {
        return Files.isDirectory(sessionsDir);
    }

    @Override
    public List<WindowReading> read() throws IOException {
        Instant now = clock.instant();
        Instant cutoff = now.minus(maxAge);

        JsonNode newestLimits = null;
        Instant newestAt = null;
        for (Path file : recentlyChangedLogs(cutoff)) {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(Files.newInputStream(file), StandardCharsets.UTF_8))) {
                Instant fileTime = Files.getLastModifiedTime(file).toInstant();
                String line;
                while ((line = reader.readLine()) != null) {
                    // Cheap text check first: session logs are large and almost no line is a rate-limit event.
                    if (!line.contains("\"rate_limits\"") || !line.contains("token_count")) {
                        continue;
                    }
                    JsonNode event;
                    try {
                        event = CollectorJson.MAPPER.readTree(line);
                    } catch (JacksonException e) {
                        continue; // a half-written last line
                    }
                    JsonNode payload = event.path("payload");
                    JsonNode limits = payload.path("rate_limits");
                    if (!"token_count".equals(payload.path("type").asString("")) || !limits.isObject()
                            || !isAccountLimit(limits)) {
                        continue;
                    }
                    Instant at = CollectorJson.instant(event.get("timestamp"));
                    if (at == null) {
                        at = fileTime;
                    }
                    if (newestAt == null || !at.isBefore(newestAt)) {
                        newestAt = at;
                        newestLimits = limits;
                    }
                }
            }
        }
        if (newestLimits == null || newestAt.isBefore(cutoff)) {
            return List.of();
        }
        List<WindowReading> readings = new ArrayList<>();
        for (WindowReading reading : CodexRateLimitsParser.fromSessionLog(newestLimits, newestAt)) {
            boolean resetSince = reading.resetsAt() != null && !reading.resetsAt().isAfter(now);
            if (!resetSince) {
                readings.add(reading);
            }
        }
        return readings;
    }

    /** Model-specific limits carry their own {@code limit_id}; we only want the account-wide one. */
    private static boolean isAccountLimit(JsonNode limits) {
        JsonNode id = limits.path("limit_id");
        return id.isMissingNode() || id.isNull() || "codex".equals(id.asString(""));
    }

    /** Log files changed since the cutoff. Older files cannot hold a recent enough event, so they are not opened. */
    private List<Path> recentlyChangedLogs(Instant cutoff) throws IOException {
        try (Stream<Path> files = Files.walk(sessionsDir)) {
            List<Path> result = new ArrayList<>();
            for (Path file : (Iterable<Path>) files::iterator) {
                if (file.getFileName().toString().endsWith(".jsonl") && Files.isRegularFile(file)
                        && !Files.getLastModifiedTime(file).toInstant().isBefore(cutoff)) {
                    result.add(file);
                }
            }
            return result;
        }
    }
}
