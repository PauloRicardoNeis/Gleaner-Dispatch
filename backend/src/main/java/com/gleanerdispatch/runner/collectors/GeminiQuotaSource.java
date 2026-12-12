package com.gleanerdispatch.runner.collectors;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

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
 * names the project Google set up for the account (free tier included). A project found that
 * way is kept for the sign-in it was found with: it is looked up again when Gemini CLI is signed
 * in to again (perhaps with another account), and after the quota call answers 403 or 404.
 *
 * <p>Error messages end up in the log, the event table and {@code GET /api/collectors}, so they
 * carry the call and the HTTP status only, never text from the answer (a server could echo the
 * request, token included). Redirects are not followed, so the token only goes to the base URL.
 */
public class GeminiQuotaSource implements UsageSource {

    /** What Gemini CLI sends as its client metadata. */
    static final Map<String, String> CLIENT_METADATA = Map.of(
            "ideType", "IDE_UNSPECIFIED", "platform", "PLATFORM_UNSPECIFIED", "pluginType", "GEMINI");

    /** Google's error codes ({@code error.status}) look like {@code PERMISSION_DENIED}; anything else is not shown. */
    private static final Pattern ERROR_CODE = Pattern.compile("[A-Z][A-Z_]{0,63}");

    /** A project found through {@code loadCodeAssist}, and the sign-in it was found with. */
    private record DiscoveredProject(String signInId, String id) {
    }

    /** A call answered with an HTTP status other than 200. */
    static final class HttpStatusException extends SourceException {
        private final int status;

        HttpStatusException(int status, String message) {
            super(message);
            this.status = status;
        }

        int status() {
            return status;
        }
    }

    private final String baseUrl;
    private final GeminiCredentials credentials;
    private final String configuredProject;
    private final Function<String, String> environment;
    private final String userAgent;
    private final Duration timeout;
    private final Clock clock;
    private final HttpClient http;
    private volatile DiscoveredProject discovered;

    public GeminiQuotaSource(String baseUrl, GeminiCredentials credentials, String project,
            Function<String, String> environment, String userAgent, Duration timeout, Clock clock) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.credentials = credentials;
        this.configuredProject = project == null ? "" : project.trim();
        this.environment = environment;
        this.userAgent = userAgent;
        this.timeout = timeout;
        this.clock = clock;
        this.http = HttpClient.newBuilder()
                .connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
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
        String fixedProject = fixedProject();
        String project = fixedProject != null ? fixedProject : discoveredProject(token);
        String body = CollectorJson.MAPPER.writeValueAsString(Map.of("project", project));
        try {
            return GeminiQuotaParser.parse(post("retrieveUserQuota", body, token));
        } catch (HttpStatusException e) {
            if (fixedProject == null && (e.status() == 403 || e.status() == 404)) {
                // The project may belong to another account or be gone: ask Google again next time.
                discovered = null;
            }
            throw e;
        }
    }

    /** The project from the settings or the environment, or null to ask Google. */
    private String fixedProject() {
        return firstNonBlank(configuredProject, environment.apply("GOOGLE_CLOUD_PROJECT"),
                environment.apply("GOOGLE_CLOUD_PROJECT_ID"));
    }

    /** The project Google set up for this sign-in, asked once per sign-in. */
    private String discoveredProject(GeminiCredentials.Token token) throws Exception {
        DiscoveredProject known = discovered;
        if (known != null && known.signInId().equals(token.signInId())) {
            return known.id();
        }
        String body = CollectorJson.MAPPER.writeValueAsString(Map.of("metadata", CLIENT_METADATA));
        JsonNode answer;
        try {
            answer = CollectorJson.MAPPER.readTree(post("loadCodeAssist", body, token));
        } catch (JacksonException e) {
            throw new SourceException("Gemini loadCodeAssist response is not valid JSON.");
        }
        String id = firstNonBlank(answer.path("cloudaicompanionProject").asString(""));
        if (id == null) {
            List<String> refusals = ineligibleReasons(answer);
            throw new SourceException("Gemini did not name a Code Assist project for this account"
                    + (refusals.isEmpty() ? "." : "; Google says it is not eligible (" + String.join(", ", refusals) + ").")
                    + " If you have a Code Assist project, set gleaner.collectors.gemini.project (or GOOGLE_CLOUD_PROJECT)"
                    + " to its id; otherwise there is no Gemini CLI quota to read.");
        }
        discovered = new DiscoveredProject(token.signInId(), id);
        return id;
    }

    private String post(String method, String json, GeminiCredentials.Token token) throws Exception {
        HttpResponse<String> response = http.send(request(method, json, token), HttpResponse.BodyHandlers.ofString());
        int status = response.statusCode();
        if (status == 401) {
            throw new HttpStatusException(status, "Gemini " + method + " rejected the sign-in token (HTTP 401)."
                    + " Open Gemini CLI once so it refreshes the token.");
        }
        if (status != 200) {
            String code = errorCode(response.body());
            throw new HttpStatusException(status, "Gemini " + method + " answered HTTP " + status
                    + (code != null ? " (" + code + ")" : "") + ".");
        }
        return response.body();
    }

    private HttpRequest request(String method, String json, GeminiCredentials.Token token) throws SourceException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + "/v1internal:" + method))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("User-Agent", userAgent)
                .POST(HttpRequest.BodyPublishers.ofString(json));
        try {
            builder.header("Authorization", "Bearer " + token.accessToken());
        } catch (IllegalArgumentException e) {
            // Java's message quotes the header value, i.e. the token: replace it with a fixed one.
            throw new SourceException("Gemini CLI sign-in token cannot be sent in a header."
                    + " Sign in with Google in Gemini CLI again.");
        }
        return builder.build();
    }

    /**
     * The {@code error.status} code of a Google error answer, such as {@code PERMISSION_DENIED}, or
     * null. Only a value that looks like such a code is returned; free text never is.
     */
    static String errorCode(String body) {
        try {
            String code = CollectorJson.MAPPER.readTree(body == null ? "" : body).path("error").path("status").asString("");
            return ERROR_CODE.matcher(code).matches() ? code : null;
        } catch (JacksonException e) {
            return null;
        }
    }

    /**
     * The {@code reasonCode} of each tier {@code loadCodeAssist} lists under {@code ineligibleTiers},
     * such as {@code UNSUPPORTED_CLIENT}. As with {@link #errorCode}, only values that look like
     * such a code are returned; the free-text {@code reasonMessage} never is.
     */
    static List<String> ineligibleReasons(JsonNode loadCodeAssist) {
        List<String> reasons = new ArrayList<>();
        for (JsonNode tier : loadCodeAssist.path("ineligibleTiers")) {
            String code = tier.path("reasonCode").asString("");
            if (ERROR_CODE.matcher(code).matches() && !reasons.contains(code)) {
                reasons.add(code);
            }
        }
        return reasons;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return null;
    }
}
