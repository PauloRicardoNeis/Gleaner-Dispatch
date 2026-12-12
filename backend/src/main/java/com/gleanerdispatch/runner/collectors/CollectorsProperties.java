package com.gleanerdispatch.runner.collectors;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The {@code gleaner.collectors} block of application.yaml. Each value can be overridden
 * there or with an environment variable (e.g. {@code GLEANER_COLLECTORS_CODEX_BINARY}).
 * The defaults below are the same as in application.yaml, which also explains each one.
 */
@ConfigurationProperties("gleaner.collectors")
public record CollectorsProperties(@DefaultValue Claude claude, @DefaultValue Codex codex, @DefaultValue Gemini gemini) {

    /**
     * @param enabled         false switches the Claude collector off completely
     * @param cliEnabled      false removes the first source (asking the {@code claude} CLI for its usage)
     * @param binary          {@code claude} to search the PATH, or a full path
     * @param cliArgs         arguments that start {@code claude} for the get_usage conversation
     * @param baseUrl         where the usage endpoint lives; tests point this at a fake server
     * @param credentialsFile Claude Code's sign-in file; a leading {@code ~} means your home folder
     * @param keychainService macOS Keychain entry that holds the same JSON; empty to never ask the Keychain
     * @param userAgent       sent as the User-Agent header
     * @param timeout         for one HTTP call, or one whole CLI conversation
     * @param statuslineEnabled false removes the second source (rate limits from Claude Code's status line)
     *                          and the endpoint the status line posts to
     * @param statuslineMaxAge  status line readings whose numbers last changed longer ago than this are not used
     */
    public record Claude(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("true") boolean cliEnabled,
            @DefaultValue("claude") String binary,
            @DefaultValue({ "-p", "--safe-mode", "--no-session-persistence", "--strict-mcp-config",
                    "--input-format", "stream-json", "--output-format", "stream-json", "--verbose" }) List<String> cliArgs,
            @DefaultValue("https://api.anthropic.com") String baseUrl,
            @DefaultValue("~/.claude/.credentials.json") String credentialsFile,
            @DefaultValue("Claude Code-credentials") String keychainService,
            @DefaultValue("gleaner-dispatch") String userAgent,
            @DefaultValue("PT20S") Duration timeout,
            @DefaultValue("true") boolean statuslineEnabled,
            @DefaultValue("PT30M") Duration statuslineMaxAge) {
    }

    /**
     * @param enabled       false switches the Codex collector off completely
     * @param binary        {@code codex} to search the PATH, or a full path
     * @param appServerArgs arguments that start the app-server on stdin/stdout
     * @param home          Codex's folder (sign-in and session logs)
     * @param timeout       for one whole app-server call
     * @param logsEnabled   false removes the session-log fallback
     * @param logsMaxAge    log readings older than this are ignored
     */
    public record Codex(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("codex") String binary,
            @DefaultValue("app-server") List<String> appServerArgs,
            @DefaultValue("~/.codex") String home,
            @DefaultValue("PT20S") Duration timeout,
            @DefaultValue("true") boolean logsEnabled,
            @DefaultValue("PT30M") Duration logsMaxAge) {
    }

    public record Gemini(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("https://cloudcode-pa.googleapis.com") String baseUrl,
            @DefaultValue("~/.gemini/oauth_creds.json") String credentialsFile,
            @DefaultValue("") String project,
            @DefaultValue("gleaner-dispatch") String userAgent,
            @DefaultValue("PT20S") Duration timeout) {
    }
}
