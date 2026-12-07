package com.gleanerdispatch.runner.collectors;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

import com.gleanerdispatch.usage.SampleSource;

/**
 * Gemini's source: the quota call Gemini CLI itself makes, {@code POST
 * <base-url>/v1internal:retrieveUserQuota} with the Gemini CLI sign-in token and the Code Assist
 * project. It is Google's internal Code Assist API, not a documented public one, so expect it to
 * change without notice. It only reads; nothing is sent to a model and no quota is spent.
 *
 * <p>The project comes from the {@code project} setting, else {@code GOOGLE_CLOUD_PROJECT} or
 * {@code GOOGLE_CLOUD_PROJECT_ID} (as in Gemini CLI), else from {@code loadCodeAssist}, which
 * names the project Google set up for the account (free tier included). It is asked once and
 * kept until the app restarts.
 */
public class GeminiQuotaSource implements UsageSource {

    /** What Gemini CLI sends as its client metadata. */
    static final Map<String, String> CLIENT_METADATA = Map.of(
            "ideType", "IDE_UNSPECIFIED", "platform", "PLATFORM_UNSPECIFIED", "pluginType", "GEMINI");

    private final String baseUrl;
    private final GeminiCredentials credentials;
    private final String configuredProject;
    private final Function<String, String> environment;
    private final String userAgent;
    private final Duration timeout;
    private final Clock clock;
    private final HttpClient http;
    private volatile String project;

    public GeminiQuotaSource(String baseUrl, GeminiCredentials credentials, String project,
            Function<String, String> environment, String userAgent, Duration timeout, Clock clock) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.credentials = credentials;
        this.configuredProject = project == null ? "" : project.trim();
        this.environment = environment;
        this.userAgent = userAgent;
        this.timeout = timeout;
        this.clock = clock;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    @Override
    public String name() {
        return "code-assist-quota";
    }

    @Override
    public SampleSource sampleSource() {
        return SampleSource.OAUTH_USAGE;
    }

    @Override
    public boolean available() {
        return credentials.present();
    }

    @Override
    public List<WindowReading> read() throws Exception {
        GeminiCredentials.Token token = credentials.read();
        if (token.expiresAt() != null && !token.expiresAt().isAfter(clock.instant())) {
            throw new SourceException("Gemini CLI sign-in token expired at " + token.expiresAt()
                    + ". Open Gemini CLI once so it refreshes the token.");
        }
        String body = CollectorJson.MAPPER.writeValueAsString(Map.of("project", project(token)));
        return GeminiQuotaParser.parse(post("retrieveUserQuota", body, token));
    }

    private String project(GeminiCredentials.Token token) throws Exception {
        if (project != null) {
            return project;
        }
        String chosen = firstNonBlank(configuredProject, environment.apply("GOOGLE_CLOUD_PROJECT"),
                environment.apply("GOOGLE_CLOUD_PROJECT_ID"));
        if (chosen == null) {
            String body = CollectorJson.MAPPER.writeValueAsString(Map.of("metadata", CLIENT_METADATA));
            JsonNode answer;
            try {
                answer = CollectorJson.MAPPER.readTree(post("loadCodeAssist", body, token));
            } catch (JacksonException e) {
                throw new SourceException("Gemini loadCodeAssist response is not valid JSON.");
            }
            chosen = firstNonBlank(answer.path("cloudaicompanionProject").asString(""));
            if (chosen == null) {
                throw new SourceException("Gemini did not name a Code Assist project for this account."
                        + " Set gleaner.collectors.gemini.project (or GOOGLE_CLOUD_PROJECT) to your project id.");
            }
        }
        project = chosen;
        return chosen;
    }

    private String post(String method, String json, GeminiCredentials.Token token) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/v1internal:" + method))
                .timeout(timeout)
                .header("Authorization", "Bearer " + token.accessToken())
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("User-Agent", userAgent)
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 401) {
            throw new SourceException("Gemini " + method + " rejected the sign-in token (HTTP 401)."
                    + " Open Gemini CLI once so it refreshes the token.");
        }
        if (response.statusCode() != 200) {
            throw new SourceException("Gemini " + method + " answered HTTP " + response.statusCode() + ": "
                    + shorten(response.body()));
        }
        return response.body();
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return null;
    }

    private static String shorten(String body) {
        String oneLine = body == null ? "" : body.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= 200 ? oneLine : oneLine.substring(0, 200) + "...";
    }
}
