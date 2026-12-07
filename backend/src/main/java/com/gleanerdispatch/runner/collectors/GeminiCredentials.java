package com.gleanerdispatch.runner.collectors;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.regex.Pattern;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * Finds the access token that Gemini CLI saved when you signed in with Google: the file
 * {@code ~/.gemini/oauth_creds.json}, which holds
 * {@code {"access_token": "...", "expiry_date": 1765000000000, "refresh_token": "...", ...}}.
 *
 * <p>Only the access token, its expiry and a fingerprint of the sign-in are read. The token is
 * read fresh on every use and never stored, logged or put in an error message. We do not refresh
 * an expired token (that would mean borrowing Gemini CLI's own OAuth client); Gemini CLI
 * refreshes it when it runs.
 */
public class GeminiCredentials {

    /**
     * What an OAuth bearer token may look like (RFC 6750 {@code b64token}). Anything else, such as
     * a value with a line break, could not be sent in a header and is refused before any request.
     */
    private static final Pattern BEARER_TOKEN = Pattern.compile("[A-Za-z0-9\\-._~+/]+=*");

    /**
     * The token and when it stops working ({@code expiresAt} is null if the file did not say).
     *
     * @param signInId a one-way fingerprint of the sign-in (of the refresh token, which stays the
     *                 same while Gemini CLI refreshes the access token and changes when you sign in
     *                 again; of the access token if the file has no refresh token). It tells two
     *                 sign-ins apart without keeping any secret.
     */
    public record Token(String accessToken, Instant expiresAt, String signInId) {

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
        if (!BEARER_TOKEN.matcher(accessToken).matches()) {
            // A fixed message: no part of the value may reach the event log.
            throw new SourceException("Gemini CLI credentials hold an access_token that is not a valid bearer token."
                    + " Sign in with Google in Gemini CLI again.");
        }
        String refreshToken = root.path("refresh_token").asString("");
        String signInId = fingerprint(refreshToken.isBlank() ? accessToken : refreshToken);
        return new Token(accessToken, CollectorJson.instant(root.get("expiry_date")), signInId);
    }

    private static String fingerprint(String secret) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java has SHA-256", e);
        }
    }
}
