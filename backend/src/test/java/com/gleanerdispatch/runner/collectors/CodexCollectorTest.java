package com.gleanerdispatch.runner.collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.JsonNode;

import com.gleanerdispatch.usage.SampleSource;

/**
 * The Codex sources: the parser against fixture files, the app-server conversation over
 * in-memory streams and against a small shell script that plays the part of {@code codex},
 * and the session-log fallback against a fixture log. The real Codex CLI is never started.
 */
class CodexCollectorTest {

    private static final Instant NOW = Instant.parse("2026-11-30T04:00:00Z");
    private static final Instant FIVE_HOUR_RESET = Instant.parse("2026-11-30T05:00:00Z");
    private static final Instant SEVEN_DAY_RESET = Instant.parse("2026-12-04T12:00:00Z");

    @TempDir
    Path temp;

    // ---- parser ----

    @Test
    void parsesTheAppServerResult() throws Exception {
        JsonNode result = CollectorJson.MAPPER.readTree(ClaudeCollectorTest.fixture("codex-rate-limits-result.json"));

        List<WindowReading> readings = CodexRateLimitsParser.fromAppServer(result);

        assertThat(readings).containsExactly(
                new WindowReading("five_hour", 300, 25, FIVE_HOUR_RESET, null),
                new WindowReading("seven_day", 10080, 40, SEVEN_DAY_RESET, null));
    }

    @Test
    void windowsAreNamedByDurationNotBySlot() throws Exception {
        // A plan with only a weekly window reports it as "primary"; an unknown duration keeps its length only.
        JsonNode result = CollectorJson.MAPPER.readTree("""
                {"rateLimits": {"primary": {"usedPercent": 5, "windowDurationMins": 10080, "resetsAt": 1796385600000},
                                "secondary": {"usedPercent": 1.5, "windowDurationMins": 43200, "resetsAt": null}}}
                """);

        List<WindowReading> readings = CodexRateLimitsParser.fromAppServer(result);

        assertThat(readings).containsExactly(
                new WindowReading("seven_day", 10080, 5, SEVEN_DAY_RESET, null), // milliseconds are understood too
                new WindowReading(null, 43200, 1.5, null, null));
        assertThat(CodexRateLimitsParser.fromAppServer(CollectorJson.MAPPER.readTree("{\"rateLimits\": null}"))).isEmpty();
    }

    // ---- app-server conversation ----

    @Test
    void conversationSendsHandshakeThenReadsRateLimits() throws Exception {
        String serverLines = """
                starting up, this line is not JSON
                {"method":"some/notification","params":{}}
                {"id":1,"result":{"userAgent":"codex-fake/0.0"}}
                {"method":"account/rateLimits/updated","params":{"rateLimits":{}}}
                {"id":2,"result":{"rateLimits":{"primary":{"usedPercent":25,"windowDurationMins":300,"resetsAt":1796014800},"secondary":null}}}
                """;
        StringWriter sent = new StringWriter();

        JsonNode result = CodexAppServerClient.exchange(sent, new BufferedReader(new StringReader(serverLines)));

        assertThat(CodexRateLimitsParser.fromAppServer(result))
                .containsExactly(new WindowReading("five_hour", 300, 25, FIVE_HOUR_RESET, null));
        List<String> lines = sent.toString().lines().toList();
        assertThat(lines).hasSize(3);
        JsonNode initialize = CollectorJson.MAPPER.readTree(lines.get(0));
        assertThat(initialize.path("id").asInt()).isEqualTo(1);
        assertThat(initialize.path("method").asString()).isEqualTo("initialize");
        assertThat(initialize.path("params").path("clientInfo").path("name").asString()).isEqualTo("gleaner-dispatch");
        assertThat(initialize.has("jsonrpc")).isFalse();
        assertThat(lines.get(1)).isEqualTo("{\"method\":\"initialized\",\"params\":{}}");
        assertThat(lines.get(2)).isEqualTo("{\"id\":2,\"method\":\"account/rateLimits/read\",\"params\":{}}");
    }

    @Test
    void conversationReportsServerErrorsAndEarlyExit() {
        String refuses = """
                {"id":1,"result":{}}
                {"id":2,"error":{"code":-32600,"message":"codex account authentication required to read rate limits"}}
                """;
        assertThatThrownBy(() -> CodexAppServerClient.exchange(new StringWriter(), new BufferedReader(new StringReader(refuses))))
                .isInstanceOf(SourceException.class)
                .hasMessageContaining("account/rateLimits/read")
                .hasMessageContaining("authentication required");

        assertThatThrownBy(() -> CodexAppServerClient.exchange(new StringWriter(), new BufferedReader(new StringReader(""))))
                .isInstanceOf(SourceException.class)
                .hasMessageContaining("closed the connection before answering initialize");
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void talksToAFakeCodexProcess() throws Exception {
        Path codexHome = Files.createDirectory(temp.resolve("codex-home"));
        Path fake = script("fake-codex", """
                #!/bin/sh
                # Plays `codex app-server`: answers the two requests, and notes that it was started correctly.
                echo "$1 $CODEX_HOME" > "$(dirname "$0")/started-with"
                while IFS= read -r line; do
                  case "$line" in
                    *'"initialize"'*) echo '{"id":1,"result":{"userAgent":"fake"}}' ;;
                    *'account/rateLimits/read'*) echo '{"id":2,"result":{"rateLimits":{"primary":{"usedPercent":25,"windowDurationMins":300,"resetsAt":1796014800},"secondary":{"usedPercent":40,"windowDurationMins":10080,"resetsAt":1796385600}}}}' ;;
                  esac
                done
                """);
        CodexAppServerSource source = new CodexAppServerSource(fake.toString(), List.of("app-server"), codexHome,
                Duration.ofSeconds(10));

        assertThat(source.available()).isTrue();
        List<WindowReading> readings = source.read();

        assertThat(source.sampleSource()).isEqualTo(SampleSource.CLI);
        assertThat(readings).extracting(WindowReading::kind).containsExactly("five_hour", "seven_day");
        assertThat(readings).extracting(WindowReading::usedPercent).containsExactly(25.0, 40.0);
        assertThat(Files.readString(temp.resolve("started-with")).trim()).isEqualTo("app-server " + codexHome);
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void aSilentProcessIsStoppedAfterTheTimeout() throws Exception {
        Path fake = script("silent-codex", """
                #!/bin/sh
                echo $$ > "$(dirname "$0")/pid"
                exec sleep 60
                """);
        CodexAppServerClient client = new CodexAppServerClient(List.of(fake.toString()), null, Duration.ofMillis(1500));

        long started = System.nanoTime();
        assertThatThrownBy(client::readRateLimits).isInstanceOf(SourceException.class)
                .hasMessageContaining("did not answer within");

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(10));
        long pid = Long.parseLong(Files.readString(temp.resolve("pid")).trim());
        assertThat(ProcessHandle.of(pid).filter(ProcessHandle::isAlive)).isEmpty();
    }

    @Test
    void aMissingBinaryMeansNotAvailable() {
        CodexAppServerSource byPath = new CodexAppServerSource(temp.resolve("no-such-codex").toString(),
                List.of("app-server"), temp, Duration.ofSeconds(1));

        assertThat(byPath.available()).isFalse();
        assertThat(CodexAppServerSource.findBinary("codex", temp.toString())).isEmpty();
        assertThat(CodexAppServerSource.findBinary("codex", null)).isEmpty();
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void findsTheBinaryOnThePath() throws Exception {
        Path fake = script("codex", "#!/bin/sh\n");
        String path = temp.resolve("elsewhere") + java.io.File.pathSeparator + temp;

        assertThat(CodexAppServerSource.findBinary("codex", path)).contains(fake);
    }

    // ---- session logs ----

    @Test
    void readsTheNewestRateLimitsFromSessionLogs() throws Exception {
        Path home = codexHomeWithLog(NOW.minusSeconds(120));
        CodexSessionLogSource source = new CodexSessionLogSource(home, Duration.ofMinutes(30), Clock.fixed(NOW, ZoneOffset.UTC));
        Instant eventTime = Instant.parse("2026-11-30T03:50:42.053Z");

        assertThat(source.available()).isTrue();
        assertThat(source.sampleSource()).isEqualTo(SampleSource.LOGS);
        // The 03:50 event wins: later lines have no limits, belong to another limit id, or are cut off.
        assertThat(source.read()).containsExactly(
                new WindowReading("five_hour", 300, 12.5, FIVE_HOUR_RESET, eventTime),
                new WindowReading("seven_day", 10080, 40.0, SEVEN_DAY_RESET, eventTime));
    }

    @Test
    void oldLogReadingsAreNotTrusted() throws Exception {
        // The newest event is from 03:50; at 04:30 it is 39 minutes old, over the 30-minute limit.
        Instant later = Instant.parse("2026-11-30T04:30:00Z");
        Path home = codexHomeWithLog(later.minusSeconds(60));
        Clock clock = Clock.fixed(later, ZoneOffset.UTC);

        assertThat(new CodexSessionLogSource(home, Duration.ofMinutes(30), clock).read()).isEmpty();
        assertThat(new CodexSessionLogSource(home, Duration.ofMinutes(60), clock).read()).hasSize(2);
    }

    @Test
    void aWindowThatHasResetSinceIsLeftOut() throws Exception {
        // 05:10 is after the five-hour reset at 05:00, so only the weekly reading is still true.
        Instant afterReset = Instant.parse("2026-11-30T05:10:00Z");
        Path home = codexHomeWithLog(afterReset.minusSeconds(60));
        CodexSessionLogSource source = new CodexSessionLogSource(home, Duration.ofHours(2),
                Clock.fixed(afterReset, ZoneOffset.UTC));

        assertThat(source.read()).extracting(WindowReading::kind).containsExactly("seven_day");
    }

    @Test
    void noSessionsFolderMeansNotAvailable() {
        assertThat(new CodexSessionLogSource(temp.resolve("nowhere"), Duration.ofMinutes(30), Clock.systemUTC()).available())
                .isFalse();
    }

    @Test
    void olderLogFormatWithSecondsUntilReset() throws Exception {
        JsonNode limits = CollectorJson.MAPPER.readTree("""
                {"primary": {"used_percent": 3.0, "window_minutes": 300, "resets_in_seconds": 600}}
                """);

        assertThat(CodexRateLimitsParser.fromSessionLog(limits, NOW))
                .containsExactly(new WindowReading("five_hour", 300, 3.0, NOW.plusSeconds(600), NOW));
    }

    /** Copies the fixture log to where Codex would write it and sets when it was last changed. */
    private Path codexHomeWithLog(Instant lastModified) throws IOException {
        Path home = temp.resolve("codex-home");
        Path day = Files.createDirectories(home.resolve("sessions/2026/11/30"));
        Path log = day.resolve("rollout-2026-11-30T03-40-00-0199-test.jsonl");
        Files.writeString(log, ClaudeCollectorTest.fixture("codex-rollout.jsonl"));
        Files.setLastModifiedTime(log, FileTime.from(lastModified));
        return home;
    }

    private Path script(String name, String content) throws IOException {
        Path file = temp.resolve(name);
        Files.writeString(file, content);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        return file;
    }
}
