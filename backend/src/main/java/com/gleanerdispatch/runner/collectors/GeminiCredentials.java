package com.gleanerdispatch.runner.collectors;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * Finds the access token that Gemini CLI saved when you signed in with Google: the file
 * {@code ~/.gemini/oauth_creds.json}, which holds
 * {@code {"access_token": "...", "expiry_date": 1765000000000, "refresh_token": "...", ...}}.
 *
 * <p>Only the access token and its expiry are read. The token is read fresh on every use and
 * never stored, logged or put in an error message. We do not refresh an expired token (that
 * would mean borrowing Gemini CLI's own OAuth client); Gemini CLI refreshes it when it runs.
 */
public class GeminiCredentials {

    /** The token and when it stops working ({@code expiresAt} is null if the file did not say). */
    public record Token(String accessToken, Instant expiresAt) {

        /** Keeps the token out of logs if this record is ever printed. */
        @Override
        public String toString() {
            return "Token[accessToken=<hidden>, expiresAt=" + expiresAt + "]";
        }
    }

    private final Path file;

    public GeminiCredentials(Path file) {
        this.file = file;
    }

    /** True when Gemini CLI has a Google sign-in on this computer. */
    public boolean present() {
        return Files.isRegularFile(file);
    }

    public Token read() throws SourceException, IOException {
        if (!Files.isRegularFile(file)) {
            throw new SourceException("No Gemini CLI sign-in found (looked for " + file + "). Sign in with Google in Gemini CLI.");
        }
        return parse(Files.readString(file));
    }

    static Token parse(String json) throws SourceException {
        JsonNode root;
        try {
            root = CollectorJson.MAPPER.readTree(json);
        } catch (JacksonException e) {
            // Deliberately not passing on Jackson's message: it can quote part of the input, which holds the token.
            throw new SourceException("Gemini CLI credentials are not valid JSON.");
        }
        String accessToken = root.path("access_token").asString("");
        if (accessToken.isBlank()) {
            throw new SourceException("Gemini CLI credentials have no access_token. Sign in with Google in Gemini CLI.");
        }
        return new Token(accessToken, CollectorJson.instant(root.get("expiry_date")));
    }
}
