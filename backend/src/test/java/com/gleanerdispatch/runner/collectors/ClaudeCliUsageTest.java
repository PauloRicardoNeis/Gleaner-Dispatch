package com.gleanerdispatch.runner.collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.BufferedReader;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.JsonNode;

import com.gleanerdispatch.runner.fake.FakeClaudeUsage;
import com.gleanerdispatch.runner.fake.JavaProgram;
import com.gleanerdispatch.usage.SampleSource;

/**
 * The Claude CLI source: the get_usage conversation over in-memory streams, and the whole source
 * against a small Java program that plays the part of {@code claude}. The real CLI is never started.
 */
class ClaudeCliUsageTest {

    private static final Instant FIVE_HOUR_RESET = Instant.parse("2026-11-30T05:00:00Z");
    private static final Instant SEVEN_DAY_RESET = Instant.parse("2026-12-04T12:00:00Z");

    @TempDir
    Path temp;

    // ---- conversation ----

    @Test
    void conversationSendsOneRequestAndSkipsEverythingElse() throws Exception {
        String claudeLines = """
                not JSON at all
                {"type":"system","subtype":"hook_started","hook_name":"SessionStart"}
                {"type":"control_response","response":{"subtype":"success","request_id":"someone-else","response":{}}}
                {"type":"control_response","response":{"subtype":"success","request_id":"gleaner-usage",
                """.strip() + """
                "response":{"rate_limits_available":true,"rate_limits":{"five_hour":{"utilization":6,"resets_at":"2026-11-30T05:00:00+00:00"}}}}}
                """;
        StringWriter sent = new StringWriter();

        JsonNode usage = ClaudeControlClient.exchange(sent, new BufferedReader(new StringReader(claudeLines)));

        assertThat(ClaudeUsageParser.parse(usage.path("rate_limits")))
                .containsExactly(new WindowReading("five_hour", null, 6, FIVE_HOUR_RESET, null));
        List<String> lines = sent.toString().lines().toList();
        assertThat(lines).containsExactly("{\"type\":\"control_request\",\"request_id\":\"gleaner-usage\","
                + "\"request\":{\"subtype\":\"get_usage\",\"skip_behaviors\":true}}");
    }

    @Test
    void conversationReportsRefusalsAndEarlyExit() {
        String refuses = """
                {"type":"control_response","response":{"subtype":"error","request_id":"gleaner-usage","error":"get_usage is not supported in this context"}}
                """;
        assertThatThrownBy(() -> ClaudeControlClient.exchange(new StringWriter(), new BufferedReader(new StringReader(refuses))))
                .isInstanceOf(SourceException.class)
                .hasMessageContaining("refused get_usage")
                .hasMessageContaining("not supported in this context");

        assertThatThrownBy(() -> ClaudeControlClient.exchange(new StringWriter(), new BufferedReader(new StringReader(""))))
                .isInstanceOf(SourceException.class)
                .hasMessageContaining("closed the connection before answering get_usage");
    }

    // ---- the source, against a fake claude ----

    @Test
    void readsThePlanWindowsFromAFakeClaudeProcess() throws Exception {
        List<String> fake = JavaProgram.command(FakeClaudeUsage.class, temp.toString(), "plan");
        List<String> claudeArgs = List.of("-p", "--input-format", "stream-json");
        ClaudeCliUsageSource source = new ClaudeCliUsageSource(fake.get(0),
                concat(fake.subList(1, fake.size()), claudeArgs), Duration.ofSeconds(10));

        assertThat(source.available()).isTrue();
        List<WindowReading> readings = source.read();

        assertThat(source.name()).isEqualTo("cli-usage");
        assertThat(source.sampleSource()).isEqualTo(SampleSource.CLI);
        // The null window, extra_usage (money) and the limits array are not windows.
        assertThat(readings).containsExactly(
                new WindowReading("five_hour", null, 6, FIVE_HOUR_RESET, null),
                new WindowReading("seven_day", null, 16, SEVEN_DAY_RESET, null));
        assertThat(Files.readString(temp.resolve("started-with")).trim()).isEqualTo("-p --input-format stream-json");
    }

    @Test
    void anApiKeySignInHasNoPlanToRead() throws Exception {
        List<String> fake = JavaProgram.command(FakeClaudeUsage.class, temp.toString(), "api-key");
        ClaudeCliUsageSource source = new ClaudeCliUsageSource(fake.get(0), fake.subList(1, fake.size()),
                Duration.ofSeconds(10));

        assertThatThrownBy(source::read).isInstanceOf(SourceException.class)
                .hasMessageContaining("not an API key");
    }

    @Test
    void aMissingBinaryMeansNotAvailable() {
        ClaudeCliUsageSource source = new ClaudeCliUsageSource(temp.resolve("no-such-claude").toString(), List.of("-p"),
                Duration.ofSeconds(1));

        assertThat(source.available()).isFalse();
    }

    private static List<String> concat(List<String> a, List<String> b) {
        return java.util.stream.Stream.concat(a.stream(), b.stream()).toList();
    }
}
