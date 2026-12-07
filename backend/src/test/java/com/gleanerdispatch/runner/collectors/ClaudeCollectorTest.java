package com.gleanerdispatch.runner.collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;

import com.gleanerdispatch.runner.fake.FakeKeychain;
import com.gleanerdispatch.runner.fake.JavaProgram;
import com.gleanerdispatch.usage.SampleSource;

/** The Claude source, against a fixture file and a fake usage endpoint on localhost. No real sign-in is used. */
class ClaudeCollectorTest {

    private static final Instant NOW = Instant.parse("2026-11-30T04:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String FAKE_TOKEN = "fake-token-for-tests";

    @TempDir
    Path temp;

    private HttpServer server;
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicReference<Headers> lastHeaders = new AtomicReference<>();
    private volatile int responseStatus = 200;
    private volatile String responseBody;

    @BeforeEach
    void startFakeEndpoint() throws IOException {
        responseBody = fixture("claude-usage.json");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/oauth/usage", exchange -> {
            requests.incrementAndGet();
            lastHeaders.set(exchange.getRequestHeaders());
            byte[] body = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(responseStatus, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopFakeEndpoint() {
        server.stop(0);
    }

    @Test
    void parsesEveryWindowInTheFixture() throws Exception {
        List<WindowReading> readings = ClaudeUsageParser.parse(fixture("claude-usage.json"));

        assertThat(readings).extracting(WindowReading::kind)
                .containsExactly("five_hour", "seven_day", "seven_day_opus", "seven_day_sonnet");
        assertThat(readings.get(0).usedPercent()).isEqualTo(42.0);
        assertThat(readings.get(0).resetsAt()).isEqualTo(Instant.parse("2026-11-30T05:00:00.123456Z"));
        assertThat(readings.get(0).takenAt()).isNull();
        assertThat(readings.get(2).resetsAt()).isNull();
        assertThat(readings.get(3).usedPercent()).isEqualTo(7.0);
    }

    @Test
    void responseWithoutWindowsIsAFailure() {
        assertThatThrownBy(() -> ClaudeUsageParser.parse("{\"five_hour\": null}"))
                .isInstanceOf(SourceException.class).hasMessageContaining("no usage windows");
        assertThatThrownBy(() -> ClaudeUsageParser.parse("<html>"))
                .isInstanceOf(SourceException.class).hasMessageContaining("not valid JSON");
    }

    @Test
    void callsTheEndpointWithTheSignInToken() throws Exception {
        ClaudeOauthUsageSource source = source(credentialsFile(NOW.plusSeconds(3600)));

        assertThat(source.available()).isTrue();
        List<WindowReading> readings = source.read();

        assertThat(readings).hasSize(4);
        assertThat(source.sampleSource()).isEqualTo(SampleSource.OAUTH_USAGE);
        assertThat(lastHeaders.get().getFirst("Authorization")).isEqualTo("Bearer " + FAKE_TOKEN);
        assertThat(lastHeaders.get().getFirst("anthropic-beta")).isEqualTo("oauth-2025-04-20");
        assertThat(lastHeaders.get().getFirst("User-Agent")).isEqualTo("gleaner-test");
    }

    @Test
    void expiredTokenFailsWithoutCallingTheEndpoint() throws Exception {
        ClaudeOauthUsageSource source = source(credentialsFile(NOW.minusSeconds(60)));

        assertThatThrownBy(source::read)
                .isInstanceOf(SourceException.class)
                .hasMessageContaining("expired")
                .hasMessageContaining("Open Claude Code once")
                .hasMessageNotContaining(FAKE_TOKEN);
        assertThat(requests).hasValue(0);
    }

    @Test
    void rejectedTokenAndServerErrorsGiveClearMessages() throws Exception {
        ClaudeOauthUsageSource source = source(credentialsFile(NOW.plusSeconds(3600)));

        responseStatus = 401;
        responseBody = "{\"error\":{\"type\":\"authentication_error\"}}";
        assertThatThrownBy(source::read).isInstanceOf(SourceException.class)
                .hasMessageContaining("HTTP 401").hasMessageContaining("Open Claude Code once");

        responseStatus = 429;
        responseBody = "{\"error\":{\"type\":\"rate_limit_error\"}}";
        assertThatThrownBy(source::read).isInstanceOf(SourceException.class)
                .hasMessageContaining("HTTP 429").hasMessageContaining("rate_limit_error")
                .hasMessageNotContaining(FAKE_TOKEN);
    }

    @Test
    void noSignInMeansNotAvailable() {
        ClaudeOauthUsageSource source = source(temp.resolve("missing.json"));

        assertThat(source.available()).isFalse();
    }

    @Test
    void brokenCredentialsFileNeverLeaksItsContent() throws Exception {
        Path file = temp.resolve("broken.json");
        Files.writeString(file, "{\"claudeAiOauth\": {\"accessToken\": \"" + FAKE_TOKEN + "\", ");

        assertThatThrownBy(source(file)::read).isInstanceOf(SourceException.class)
                .hasMessageContaining("not valid JSON").hasMessageNotContaining(FAKE_TOKEN);
        assertThat(new ClaudeCredentials.Token(FAKE_TOKEN, NOW).toString()).doesNotContain(FAKE_TOKEN);
    }

    /** Stands in for the macOS Keychain: any command that prints the credentials JSON. */
    @Test
    void readsTheTokenFromAKeychainCommandWhenThereIsNoFile() throws Exception {
        Path json = credentialsFile(NOW.plusSeconds(3600));
        ClaudeCredentials viaCommand = new ClaudeCredentials(temp.resolve("missing.json"),
                JavaProgram.command(FakeKeychain.class, json.toString()));
        ClaudeCredentials commandFails = new ClaudeCredentials(temp.resolve("missing.json"),
                JavaProgram.command(FakeKeychain.class));

        assertThat(viaCommand.present()).isTrue();
        assertThat(viaCommand.read().accessToken()).isEqualTo(FAKE_TOKEN);
        assertThat(viaCommand.read().expiresAt()).isEqualTo(NOW.plusSeconds(3600));
        assertThat(commandFails.present()).isFalse();
    }

    private ClaudeOauthUsageSource source(Path credentialsFile) {
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        return new ClaudeOauthUsageSource(baseUrl, new ClaudeCredentials(credentialsFile, List.of()), "gleaner-test",
                Duration.ofSeconds(5), CLOCK);
    }

    /** Same shape as ~/.claude/.credentials.json; expiresAt is in milliseconds. */
    private Path credentialsFile(Instant expiresAt) throws IOException {
        Path file = temp.resolve(".credentials.json");
        Files.writeString(file, """
                {"claudeAiOauth": {"accessToken": "%s", "refreshToken": "fake-refresh", "expiresAt": %d,
                 "scopes": ["user:inference", "user:profile"], "subscriptionType": "max"}}
                """.formatted(FAKE_TOKEN, expiresAt.toEpochMilli()));
        return file;
    }

    static String fixture(String name) throws IOException {
        try (var in = ClaudeCollectorTest.class.getResourceAsStream("/collectors/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
