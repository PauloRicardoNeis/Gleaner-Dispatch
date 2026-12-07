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
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpServer;

import com.gleanerdispatch.usage.SampleSource;

/**
 * The Gemini source, against fixture files in the shape of Gemini CLI's own types and a fake
 * Code Assist endpoint on localhost. No real sign-in or Google account is used.
 */
class GeminiCollectorTest {

    private static final Instant NOW = Instant.parse("2026-11-30T04:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String FAKE_TOKEN = "fake-gemini-token-for-tests";

    /** One request the fake endpoint received. */
    record Call(String path, String authorization, String contentType, String body) {
    }

    @TempDir
    Path temp;

    private HttpServer server;
    private final List<Call> calls = new CopyOnWriteArrayList<>();
    private volatile int quotaStatus = 200;
    private volatile String quotaBody;
    private volatile String loadBody;

    @BeforeEach
    void startFakeEndpoint() throws IOException {
        quotaBody = ClaudeCollectorTest.fixture("gemini-quota.json");
        loadBody = ClaudeCollectorTest.fixture("gemini-load-code-assist.json");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1internal:", exchange -> {
            String path = exchange.getRequestURI().getPath();
            calls.add(new Call(path, exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("Content-Type"),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            boolean quota = path.endsWith(":retrieveUserQuota");
            byte[] body = (quota ? quotaBody : loadBody).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(quota ? quotaStatus : 200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopFakeEndpoint() {
        server.stop(0);
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private GeminiQuotaSource source(Path credentials, String project, Map<String, String> environment) {
        return new GeminiQuotaSource(baseUrl(), new GeminiCredentials(credentials), project, environment::get,
                "gleaner-dispatch", Duration.ofSeconds(5), CLOCK);
    }

    private Path credentials(long expiryMillis) throws IOException {
        Path file = temp.resolve("oauth_creds.json");
        Files.writeString(file, """
                {"access_token": "%s", "refresh_token": "never-used", "scope": "openid",
                 "token_type": "Bearer", "id_token": "x.y.z", "expiry_date": %d}""".formatted(FAKE_TOKEN, expiryMillis));
        return file;
    }

    @Test
    void eachModelBecomesAReadingAndTheTightestOneIsTheDailyWindow() throws Exception {
        List<WindowReading> readings = GeminiQuotaParser.parse(ClaudeCollectorTest.fixture("gemini-quota.json"));

        Instant reset = Instant.parse("2026-12-01T00:00:00Z");
        assertThat(readings).extracting(WindowReading::kind)
                .containsExactly("gemini-2.5-pro", "gemini-2.5-flash", "daily");
        // gemini-2.5-pro has two buckets (requests 82% left, tokens 60% left): the more used one counts.
        assertThat(readings.get(0).usedPercent()).isCloseTo(40.0, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(readings.get(1).usedPercent()).isCloseTo(3.0, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(readings.get(2)).isEqualTo(new WindowReading("daily", 1440, readings.get(0).usedPercent(), reset, null));
        assertThat(readings).allSatisfy(r -> assertThat(r.resetsAt()).isEqualTo(reset));
    }

    @Test
    void oddValuesAreKeptInRangeAndAnAnswerWithoutBucketsIsAnError() throws Exception {
        List<WindowReading> readings = GeminiQuotaParser.parse("""
                {"buckets": [{"modelId": "a", "remainingFraction": 1.5}, {"modelId": "b", "remainingFraction": -0.2},
                             {"modelId": "", "remainingFraction": 0.1}, {"remainingFraction": 0.1}]}""");
        assertThat(readings).extracting(WindowReading::kind, WindowReading::usedPercent)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("a", 0.0), org.assertj.core.groups.Tuple.tuple("b", 100.0),
                        org.assertj.core.groups.Tuple.tuple("daily", 100.0));

        assertThatThrownBy(() -> GeminiQuotaParser.parse("{\"buckets\": []}")).isInstanceOf(SourceException.class)
                .hasMessageContaining("no quota buckets");
        assertThatThrownBy(() -> GeminiQuotaParser.parse("<html>")).isInstanceOf(SourceException.class);
    }

    @Test
    void asksForTheProjectOnceThenForTheQuota() throws Exception {
        GeminiQuotaSource source = source(credentials(NOW.plus(Duration.ofHours(1)).toEpochMilli()), "", Map.of());
        assertThat(source.name()).isEqualTo("code-assist-quota");
        assertThat(source.sampleSource()).isEqualTo(SampleSource.OAUTH_USAGE);
        assertThat(source.available()).isTrue();

        assertThat(source.read()).extracting(WindowReading::kind).contains("daily");
        assertThat(source.read()).isNotEmpty();

        assertThat(calls).extracting(Call::path).containsExactly(
                "/v1internal:loadCodeAssist", "/v1internal:retrieveUserQuota", "/v1internal:retrieveUserQuota");
        assertThat(calls).allSatisfy(call -> {
            assertThat(call.authorization()).isEqualTo("Bearer " + FAKE_TOKEN);
            assertThat(call.contentType()).isEqualTo("application/json");
        });
        assertThat(CollectorJson.MAPPER.readTree(calls.get(0).body()).path("metadata").path("pluginType").asString())
                .isEqualTo("GEMINI");
        assertThat(CollectorJson.MAPPER.readTree(calls.get(1).body()).path("project").asString())
                .isEqualTo("managed-project-1234");
    }

    @Test
    void aProjectFromTheSettingsOrTheEnvironmentNeedsNoLookup() throws Exception {
        Path file = credentials(NOW.plus(Duration.ofHours(1)).toEpochMilli());

        source(file, "my-project", Map.of("GOOGLE_CLOUD_PROJECT", "env-project")).read();
        source(file, "", Map.of("GOOGLE_CLOUD_PROJECT_ID", "env-project-id")).read();

        assertThat(calls).extracting(Call::path).containsOnly("/v1internal:retrieveUserQuota");
        assertThat(calls).extracting(call -> CollectorJson.MAPPER.readTree(call.body()).path("project").asString())
                .containsExactly("my-project", "env-project-id");
    }

    @Test
    void anAccountWithoutAProjectSaysWhatToSet() throws Exception {
        loadBody = "{\"currentTier\": {\"id\": \"standard-tier\"}}";
        GeminiQuotaSource source = source(credentials(NOW.plus(Duration.ofHours(1)).toEpochMilli()), "", Map.of());

        assertThatThrownBy(source::read).isInstanceOf(SourceException.class)
                .hasMessageContaining("gleaner.collectors.gemini.project");
    }

    @Test
    void anExpiredOrRejectedTokenSaysToOpenGeminiCliAndNeverShowsTheToken() throws Exception {
        GeminiQuotaSource expired = source(credentials(NOW.minusSeconds(1).toEpochMilli()), "p", Map.of());
        assertThatThrownBy(expired::read).isInstanceOf(SourceException.class)
                .hasMessageContaining("Open Gemini CLI once").hasMessageNotContaining(FAKE_TOKEN);
        assertThat(calls).isEmpty();

        quotaStatus = 401;
        GeminiQuotaSource rejected = source(credentials(NOW.plus(Duration.ofHours(1)).toEpochMilli()), "p", Map.of());
        assertThatThrownBy(rejected::read).isInstanceOf(SourceException.class)
                .hasMessageContaining("HTTP 401").hasMessageNotContaining(FAKE_TOKEN);

        quotaStatus = 500;
        quotaBody = "internal error";
        assertThatThrownBy(rejected::read).isInstanceOf(SourceException.class)
                .hasMessageContaining("HTTP 500: internal error");
    }

    @Test
    void withoutASignInTheSourceIsAbsentAndBrokenCredentialsDoNotLeakTheirText() throws Exception {
        assertThat(source(temp.resolve("missing.json"), "", Map.of()).available()).isFalse();

        Path broken = temp.resolve("broken.json");
        Files.writeString(broken, "{\"access_token\": \"" + FAKE_TOKEN + "\", ");
        assertThatThrownBy(() -> new GeminiCredentials(broken).read()).isInstanceOf(SourceException.class)
                .hasMessageNotContaining(FAKE_TOKEN);
        Files.writeString(broken, "{\"refresh_token\": \"r\"}");
        assertThatThrownBy(() -> new GeminiCredentials(broken).read()).isInstanceOf(SourceException.class)
                .hasMessageContaining("no access_token");
        assertThat(GeminiCredentials.parse("{\"access_token\": \"" + FAKE_TOKEN + "\"}").toString())
                .doesNotContain(FAKE_TOKEN);
    }
}
