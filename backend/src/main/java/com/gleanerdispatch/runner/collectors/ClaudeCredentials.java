package com.gleanerdispatch.runner.collectors;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * Finds the access token that Claude Code saved when you signed in. On Linux and Windows it
 * is in {@code ~/.claude/.credentials.json}; on macOS it is in the Keychain, which we read
 * by running {@code security find-generic-password -s "Claude Code-credentials" -w}. Both
 * hold the same JSON: {@code {"claudeAiOauth": {"accessToken": "...", "expiresAt": 1764500000000}}}.
 *
 * <p>The token is read fresh on every use and never stored, logged or put in an error message.
 * We do not refresh an expired token: Claude Code does that itself the next time it runs.
 */
public class ClaudeCredentials {

    /** The token and when it stops working ({@code expiresAt} is null if the file did not say). */
    public record Token(String accessToken, Instant expiresAt) {

        /** Keeps the token out of logs if this record is ever printed. */
        @Override
        public String toString() {
            return "Token[accessToken=<hidden>, expiresAt=" + expiresAt + "]";
        }
    }

    private final Path file;
    private final List<String> keychainCommand;

    /**
     * @param file            the credentials file; tried first
     * @param keychainCommand a command that prints the same JSON, tried when the file is
     *                        missing; an empty list means "no keychain on this system"
     */
    public ClaudeCredentials(Path file, List<String> keychainCommand) {
        this.file = file;
        this.keychainCommand = List.copyOf(keychainCommand);
    }

    /** The macOS Keychain lookup, or an empty list on other systems. */
    public static List<String> defaultKeychainCommand(String service) {
        boolean mac = System.getProperty("os.name", "").toLowerCase().contains("mac");
        if (!mac || service == null || service.isBlank()) {
            return List.of();
        }
        return List.of("security", "find-generic-password", "-s", service, "-w");
    }

    /** True when a Claude Code sign-in exists on this computer. */
    public boolean present() {
        return Files.isRegularFile(file) || keychainJson() != null;
    }

    public Token read() throws SourceException, IOException {
        String json;
        if (Files.isRegularFile(file)) {
            json = Files.readString(file);
        } else {
            json = keychainJson();
            if (json == null) {
                throw new SourceException("No Claude Code sign-in found (looked for " + file + "). Sign in with Claude Code.");
            }
        }
        return parse(json);
    }

    static Token parse(String json) throws SourceException {
        JsonNode oauth;
        try {
            oauth = CollectorJson.MAPPER.readTree(json).path("claudeAiOauth");
        } catch (JacksonException e) {
            // Deliberately not passing on Jackson's message: it can quote part of the input, which holds the token.
            throw new SourceException("Claude Code credentials are not valid JSON.");
        }
        String accessToken = oauth.path("accessToken").asString("");
        if (accessToken.isBlank()) {
            throw new SourceException("Claude Code credentials have no claudeAiOauth.accessToken. Sign in with Claude Code.");
        }
        return new Token(accessToken, CollectorJson.instant(oauth.get("expiresAt")));
    }

    /** Runs the keychain command and returns what it printed, or null if there is no entry (or no keychain). */
    private String keychainJson() {
        if (keychainCommand.isEmpty()) {
            return null;
        }
        Process process = null;
        try {
            process = new ProcessBuilder(keychainCommand)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            process.getOutputStream().close();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            if (!process.waitFor(10, TimeUnit.SECONDS) || process.exitValue() != 0 || output.isEmpty()) {
                return null;
            }
            return output;
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            if (process != null) {
                process.destroyForcibly();
            }
        }
    }
}
