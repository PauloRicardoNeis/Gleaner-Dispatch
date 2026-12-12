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

import org.assertj.core.data.Offset;
import org.assertj.core.groups.Tuple;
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
    static final String FAKE_TOKEN = "fake-gemini-token-for-tests";
    private static final long IN_AN_HOUR = NOW.plus(Duration.ofHours(1)).toEpochMilli();

    /** One request the fake endpoint received. */
    record Call(String path, String authorization, String contentType, String body) {
    }

    @TempDir
    Path temp;

    private HttpServer server;
    private final List<Call> calls = new CopyOnWriteArrayList<>();
    private volatile int quotaStatus = 200;
    private volatile String quotaBody;
    private volatile String quotaLocation;
    private volatile String loadBody;

    @BeforeEach
    void startFakeEndpoint() throws IOException {
        quotaBody = ClaudeCollectorTest.fixture("gemini-quota.json");
        loadBody = ClaudeCollectorTest.fixture("gemini-load-code-assist.json");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            calls.add(new Call(path, exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("Content-Type"),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            boolean quota = path.endsWith(":retrieveUserQuota");
            if (quota && quotaLocation != null) {
                exchange.getResponseHeaders().add("Location", quotaLocation);
            }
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
        return credentials(expiryMillis, FAKE_TOKEN, "never-used");
    }

    /** Writes a sign-in file; the values are written as JSON strings, so escapes such as {@code \n} work. */
    private Path credentials(long expiryMillis, String accessToken, String refreshToken) throws IOException {
        Path file = temp.resolve("oauth_creds.json");
        Files.writeString(file, """
                {"access_token": "%s", "refresh_token": "%s", "scope": "openid",
                 "token_type": "Bearer", "id_token": "x.y.z", "expiry_date": %d}"""
                .formatted(accessToken, refreshToken, expiryMillis));
        return file;
    }

    @Test
    void eachModelBecomesAReadingAndTheTightestOneIsTheDailyWindow() throws Exception {
        List<WindowReading> readings = GeminiQuotaParser.parse(ClaudeCollectorTest.fixture("gemini-quota.json"));

        Instant reset = Instant.parse("2026-12-01T00:00:00Z");
        assertThat(readings).extracting(WindowReading::kind)
                .containsExactly("gemini-2.5-pro", "gemini-2.5-flash", "gemini-2.5-flash-lite", "daily");
        // gemini-2.5-pro has two buckets (requests 82% left, tokens 60% left): the more used one counts.
        assertThat(readings.get(0).usedPercent()).isCloseTo(40.0, Offset.offset(1e-9));
        assertThat(readings.get(1).usedPercent()).isCloseTo(3.0, Offset.offset(1e-9));
        // gemini-2.5-flash-lite has no fraction but "remainingAmount": "0": it is used up, and so is the day.
        assertThat(readings.get(2).usedPercent()).isEqualTo(100.0);
        assertThat(readings.get(3)).isEqualTo(new WindowReading("daily", 1440, 100.0, reset, null));
        assertThat(readings).allSatisfy(r -> assertThat(r.resetsAt()).isEqualTo(reset));
    }

    @Test
    void oddValuesAreKeptInRangeAndAnAnswerWithoutBucketsIsAnError() throws Exception {
        List<WindowReading> readings = GeminiQuotaParser.parse("""
                {"buckets": [{"modelId": "a", "remainingFraction": 1.5}, {"modelId": "b", "remainingFraction": -0.2},
                             {"modelId": "", "remainingFraction": 0.1}, {"remainingFraction": 0.1}]}""");
        assertThat(readings).extracting(WindowReading::kind, WindowReading::usedPercent)
                .containsExactly(Tuple.tuple("a", 0.0), Tuple.tuple("b", 100.0), Tuple.tuple("daily", 100.0));

        assertThatThrownBy(() -> GeminiQuotaParser.parse("{\"buckets\": []}")).isInstanceOf(SourceException.class)
                .hasMessageContaining("no quota buckets");
        assertThatThrownBy(() -> GeminiQuotaParser.parse("<html>")).isInstanceOf(SourceException.class);
    }

    @Test
    void aBucketWithoutAFractionCountsOnlyWhenItsAmountSaysItIsUsedUp() throws Exception {
        List<WindowReading> readings = GeminiQuotaParser.parse("""
                {"buckets": [{"modelId": "fine", "remainingFraction": 0.9},
                             {"modelId": "zero-text", "remainingAmount": "0"},
                             {"modelId": "zero-number", "remainingAmount": 0},
                             {"modelId": "some-left", "remainingAmount": "5"},
                             {"modelId": "nonsense", "remainingAmount": "lots"},
                             {"modelId": "nothing-said"}]}""");

        assertThat(readings).extracting(WindowReading::kind, WindowReading::usedPercent).containsExactly(
                Tuple.tuple("fine", 100.0 * (1.0 - 0.9)),
                Tuple.tuple("zero-text", 100.0), Tuple.tuple("zero-number", 100.0), Tuple.tuple("daily", 100.0));

        assertThatThrownBy(() -> GeminiQuotaParser.parse("{\"buckets\": [{\"modelId\": \"m\", \"remainingAmount\": \"5\"}]}"))
                .isInstanceOf(SourceException.class).hasMessageContaining("no quota buckets");
    }

    @Test
    void asksForTheProjectOnceThenForTheQuota() throws Exception {
        GeminiQuotaSource source = source(credentials(IN_AN_HOUR), "", Map.of());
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
    void theTokenIsReadFreshOnEveryCallAndARefreshDoesNotRepeatTheProjectLookup() throws Exception {
        Path file = credentials(IN_AN_HOUR, "first-access-token", "same-sign-in");
        GeminiQuotaSource source = source(file, "", Map.of());
        source.read();

        // Gemini CLI refreshed the access token; the refresh token (the sign-in) stayed the same.
        credentials(IN_AN_HOUR, "second-access-token", "same-sign-in");
        source.read();

        assertThat(calls).extracting(Call::path, Call::authorization).containsExactly(
                Tuple.tuple("/v1internal:loadCodeAssist", "Bearer first-access-token"),
                Tuple.tuple("/v1internal:retrieveUserQuota", "Bearer first-access-token"),
                Tuple.tuple("/v1internal:retrieveUserQuota", "Bearer second-access-token"));
    }

    @Test
    void signingInAgainLooksUpTheProjectOfTheNewSignIn() throws Exception {
        Path file = credentials(IN_AN_HOUR, "token-of-account-a", "sign-in-a");
        GeminiQuotaSource source = source(file, "", Map.of());
        source.read();

        loadBody = "{\"cloudaicompanionProject\": \"project-of-account-b\"}";
        credentials(IN_AN_HOUR, "token-of-account-b", "sign-in-b");
        source.read();

        assertThat(calls).extracting(Call::path).containsExactly("/v1internal:loadCodeAssist",
                "/v1internal:retrieveUserQuota", "/v1internal:loadCodeAssist", "/v1internal:retrieveUserQuota");
        assertThat(CollectorJson.MAPPER.readTree(calls.get(3).body()).path("project").asString())
                .isEqualTo("project-of-account-b");
    }

    @Test
    void aForbiddenOrMissingProjectIsLookedUpAgainOnTheNextTry() throws Exception {
        GeminiQuotaSource source = source(credentials(IN_AN_HOUR), "", Map.of());
        source.read();

        quotaStatus = 403;
        quotaBody = "{\"error\": {\"code\": 403, \"message\": \"no access\", \"status\": \"PERMISSION_DENIED\"}}";
        assertThatThrownBy(source::read).isInstanceOf(SourceException.class)
                .hasMessage("Gemini retrieveUserQuota answered HTTP 403 (PERMISSION_DENIED).");

        quotaStatus = 200;
        quotaBody = ClaudeCollectorTest.fixture("gemini-quota.json");
        loadBody = "{\"cloudaicompanionProject\": \"replacement-project\"}";
        source.read();

        assertThat(calls).extracting(Call::path).containsExactly("/v1internal:loadCodeAssist",
                "/v1internal:retrieveUserQuota", "/v1internal:retrieveUserQuota",
                "/v1internal:loadCodeAssist", "/v1internal:retrieveUserQuota");
        assertThat(CollectorJson.MAPPER.readTree(calls.get(4).body()).path("project").asString())
                .isEqualTo("replacement-project");
    }

    @Test
    void aProjectFromTheSettingsOrTheEnvironmentNeedsNoLookup() throws Exception {
        Path file = credentials(IN_AN_HOUR);

        source(file, "my-project", Map.of("GOOGLE_CLOUD_PROJECT", "env-project")).read();
        source(file, "", Map.of("GOOGLE_CLOUD_PROJECT_ID", "env-project-id")).read();
        quotaStatus = 404;
        assertThatThrownBy(source(file, "my-project", Map.of())::read).isInstanceOf(SourceException.class);

        assertThat(calls).extracting(Call::path).containsOnly("/v1internal:retrieveUserQuota");
        assertThat(calls).extracting(call -> CollectorJson.MAPPER.readTree(call.body()).path("project").asString())
                .containsExactly("my-project", "env-project-id", "my-project");
    }

    @Test
    void anAccountWithoutAProjectSaysWhatToSet() throws Exception {
        loadBody = "{\"currentTier\": {\"id\": \"standard-tier\"}}";
        GeminiQuotaSource source = source(credentials(IN_AN_HOUR), "", Map.of());

        assertThatThrownBy(source::read).isInstanceOf(SourceException.class)
                .hasMessageContaining("gleaner.collectors.gemini.project");
    }

    @Test
    void anIneligibleAccountNamesGooglesReasonCodeButNotItsText() throws Exception {
        // What Google answered a real personal account in December 2026, shortened.
        loadBody = """
                {"allowedTiers": [{"id": "standard-tier", "userDefinedCloudaicompanionProject": true}],
                 "ineligibleTiers": [{"reasonCode": "UNSUPPORTED_CLIENT", "tierId": "free-tier",
                   "reasonMessage": "This client is no longer supported. Visit https://example.invalid"},
                   {"reasonCode": "not a code", "tierId": "other"}]}""";
        GeminiQuotaSource source = source(credentials(IN_AN_HOUR), "", Map.of());

        assertThatThrownBy(source::read).isInstanceOf(SourceException.class)
                .hasMessageContaining("not eligible (UNSUPPORTED_CLIENT)")
                .hasMessageContaining("gleaner.collectors.gemini.project")
                .hasMessageNotContaining("example.invalid")
                .hasMessageNotContaining("not a code");
    }

    @Test
    void anExpiredOrRejectedTokenSaysToOpenGeminiCliAndNeverShowsTheToken() throws Exception {
        GeminiQuotaSource expired = source(credentials(NOW.minusSeconds(1).toEpochMilli()), "p", Map.of());
        assertThatThrownBy(expired::read).isInstanceOf(SourceException.class)
                .hasMessageContaining("Open Gemini CLI once").hasMessageNotContaining(FAKE_TOKEN);
        assertThat(calls).isEmpty();

        quotaStatus = 401;
        GeminiQuotaSource rejected = source(credentials(IN_AN_HOUR), "p", Map.of());
        assertThatThrownBy(rejected::read).isInstanceOf(SourceException.class)
                .hasMessageContaining("HTTP 401").hasMessageNotContaining(FAKE_TOKEN);
    }

    @Test
    void anErrorAnswerShowsTheStatusButNeverItsText() throws Exception {
        GeminiQuotaSource source = source(credentials(IN_AN_HOUR), "p", Map.of());

        quotaStatus = 500;
        quotaBody = "internal error";
        assertThatThrownBy(source::read).isInstanceOf(SourceException.class)
                .hasMessage("Gemini retrieveUserQuota answered HTTP 500.");

        // A server (or proxy) that echoes the request back: neither the body nor the error's message is shown.
        quotaStatus = 502;
        quotaBody = "{\"error\": {\"message\": \"Authorization: Bearer " + FAKE_TOKEN + "\", \"status\": \"Bearer "
                + FAKE_TOKEN + "\"}}";
        assertThatThrownBy(source::read).isInstanceOf(SourceException.class)
                .hasMessage("Gemini retrieveUserQuota answered HTTP 502.");
    }

    @Test
    void aTokenThatCannotBeAHeaderIsRefusedWithoutQuotingItOrCallingOut() throws Exception {
        Path file = credentials(IN_AN_HOUR, "first-half\\nsecond-half", "r");

        assertThatThrownBy(source(file, "p", Map.of())::read).isInstanceOf(SourceException.class)
                .hasMessageContaining("not a valid bearer token")
                .hasMessageNotContaining("first-half").hasMessageNotContaining("second-half");

        // Should such a token get past the file check, building the header fails with a fixed message too.
        GeminiCredentials unchecked = new GeminiCredentials(file) {
            @Override
            public Token read() {
                return new Token("first-half\nsecond-half", null, "id");
            }
        };
        GeminiQuotaSource source = new GeminiQuotaSource(baseUrl(), unchecked, "p", name -> null,
                "gleaner-dispatch", Duration.ofSeconds(5), CLOCK);
        assertThatThrownBy(source::read).isInstanceOf(SourceException.class)
                .hasMessageContaining("cannot be sent in a header")
                .hasMessageNotContaining("first-half").hasMessageNotContaining("second-half");
        assertThat(calls).isEmpty();
    }

    @Test
    void aRedirectIsNotFollowedSoTheTokenGoesNowhereElse() throws Exception {
        quotaStatus = 302;
        quotaBody = "";
        quotaLocation = baseUrl() + "/elsewhere";

        assertThatThrownBy(source(credentials(IN_AN_HOUR), "p", Map.of())::read).isInstanceOf(SourceException.class)
                .hasMessage("Gemini retrieveUserQuota answered HTTP 302.");
        assertThat(calls).extracting(Call::path).containsExactly("/v1internal:retrieveUserQuota");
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
        GeminiCredentials.Token token = GeminiCredentials.parse("{\"access_token\": \"" + FAKE_TOKEN + "\"}");
        assertThat(token.toString()).doesNotContain(FAKE_TOKEN);
        assertThat(token.signInId()).doesNotContain(FAKE_TOKEN).hasSize(64);
    }
}
