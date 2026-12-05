package com.gleanerdispatch.runner.collectors;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

import com.gleanerdispatch.usage.SampleSource;

/**
 * Claude's best source: {@code GET <base-url>/api/oauth/usage} with the Claude Code sign-in
 * token. This is the endpoint behind Claude Code's own {@code /usage} screen. It is not a
 * documented public API, so expect it to change without notice.
 */
public class ClaudeOauthUsageSource implements UsageSource {

    /** Sent as the {@code anthropic-beta} header; every open-source tracker sends this value. */
    static final String BETA_HEADER = "oauth-2025-04-20";

    private final URI usageUri;
    private final ClaudeCredentials credentials;
    private final String userAgent;
    private final Duration timeout;
    private final Clock clock;
    private final HttpClient http;

    public ClaudeOauthUsageSource(String baseUrl, ClaudeCredentials credentials, String userAgent, Duration timeout,
            Clock clock) {
        this.usageUri = URI.create(baseUrl.replaceAll("/+$", "") + "/api/oauth/usage");
        this.credentials = credentials;
        this.userAgent = userAgent;
        this.timeout = timeout;
        this.clock = clock;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    @Override
    public String name() {
        return "oauth-usage";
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
        ClaudeCredentials.Token token = credentials.read();
        if (token.expiresAt() != null && !token.expiresAt().isAfter(clock.instant())) {
            throw new SourceException("Claude Code sign-in token expired at " + token.expiresAt()
                    + ". Open Claude Code once so it refreshes the token.");
        }
        HttpRequest request = HttpRequest.newBuilder(usageUri)
                .timeout(timeout)
                .header("Authorization", "Bearer " + token.accessToken())
                .header("anthropic-beta", BETA_HEADER)
                .header("Accept", "application/json")
                .header("User-Agent", userAgent)
                .GET()
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 401) {
            throw new SourceException("Claude usage endpoint rejected the sign-in token (HTTP 401)."
                    + " Open Claude Code once so it refreshes the token.");
        }
        if (response.statusCode() != 200) {
            throw new SourceException("Claude usage endpoint answered HTTP " + response.statusCode() + ": "
                    + shorten(response.body()));
        }
        return ClaudeUsageParser.parse(response.body());
    }

    private static String shorten(String body) {
        String oneLine = body == null ? "" : body.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= 200 ? oneLine : oneLine.substring(0, 200) + "...";
    }
}
