package com.gleanerdispatch.cli;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The one place that talks HTTP to the backend. Every call returns the response body, or
 * throws a {@link CliException} whose message is ready to print: the backend is not running,
 * the backend said no (the {@code detail} of its JSON error), or the backend is too old to
 * know the endpoint.
 */
final class ApiClient {

    /** Thread-safe and reusable. Jackson is the JSON library Spring Boot ships with. */
    static final ObjectMapper MAPPER = new ObjectMapper();

    private final String baseUrl;
    private final HttpClient http;

    ApiClient(String baseUrl) {
        String trimmed = baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        this.baseUrl = trimmed;
        // The backend is on this computer: no proxy, and plain HTTP/1.1 is all it needs.
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .proxy(HttpClient.Builder.NO_PROXY)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    String baseUrl() {
        return baseUrl;
    }

    static ObjectNode newObject() {
        return MAPPER.createObjectNode();
    }

    /** Makes one piece of a path or query safe to put in a URL: {@code my task} becomes {@code my%20task}. */
    static String encode(String piece) {
        return URLEncoder.encode(piece, StandardCharsets.UTF_8).replace("+", "%20");
    }

    String get(String path) {
        return send("GET", path, null);
    }

    /** POST with a JSON body, or with no body at all when {@code body} is null. */
    String post(String path, JsonNode body) {
        return send("POST", path, body);
    }

    String patch(String path, JsonNode body) {
        return send("PATCH", path, body);
    }

    /** Parses a response body. An empty body gives null. */
    static JsonNode parse(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readTree(body);
        } catch (JacksonException e) {
            throw CliException.failed("The backend sent an answer that is not JSON: " + shorten(body));
        }
    }

    private String send(String method, String path, JsonNode body) {
        URI uri;
        try {
            uri = URI.create(baseUrl + path);
            if (uri.getHost() == null) {
                throw new IllegalArgumentException("no host");
            }
        } catch (IllegalArgumentException e) {
            throw CliException.usage("Not a usable address: " + baseUrl + " (expected something like http://127.0.0.1:8080)");
        }
        HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(60))
                .header("Accept", "application/json")
                // The event log records who paused or resumed (see api.Client).
                .header("X-Gleaner-Client", "cli");
        if (body == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            request.header("Content-Type", "application/json");
            request.method(method, HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
        }
        HttpResponse<String> response;
        try {
            response = http.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException | UnresolvedAddressException e) {
            if (isNotRunning(e)) {
                throw CliException.failed("Gleaner Dispatch is not running at " + baseUrl
                        + ". Start it with: cd backend && ./gradlew bootRun");
            }
            throw CliException.failed("Could not talk to Gleaner Dispatch at " + baseUrl + ": " + describe(e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw CliException.failed("Interrupted while waiting for Gleaner Dispatch at " + baseUrl);
        }
        if (response.statusCode() >= 400) {
            throw error(method, path, response);
        }
        return response.body();
    }

    private static boolean isNotRunning(Throwable error) {
        for (Throwable e = error; e != null; e = e.getCause()) {
            if (e instanceof ConnectException || e instanceof HttpConnectTimeoutException
                    || e instanceof UnresolvedAddressException) {
                return true;
            }
        }
        return false;
    }

    private static String describe(Throwable e) {
        return e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
    }

    /**
     * Turns an error response into one line. The backend's own errors are JSON problem details
     * with a {@code detail}. A 404 or 405 without a detail of ours means the endpoint itself
     * does not exist, which happens when this command is newer than the running backend.
     */
    private static CliException error(String method, String path, HttpResponse<String> response) {
        int status = response.statusCode();
        String body = response.body() == null ? "" : response.body();
        String detail = null;
        String reason = null;
        try {
            JsonNode json = body.isBlank() ? null : MAPPER.readTree(body);
            if (json != null && json.isObject()) {
                detail = text(json, "detail");
                reason = text(json, "error");
            }
        } catch (JacksonException notJson) {
            detail = null;
        }
        if ((status == 404 || status == 405) && (detail == null || isSpringRoutingMessage(detail))) {
            int query = path.indexOf('?');
            return CliException.missingFeature("This backend version does not have that feature yet ("
                    + method + " " + (query < 0 ? path : path.substring(0, query)) + ").");
        }
        if (detail != null) {
            return CliException.failed(detail);
        }
        if (reason != null) {
            // Spring's plain error answer, for example when a request field fails validation: it names no field.
            return CliException.failed("The backend refused the request: HTTP " + status + " " + reason + ".");
        }
        return CliException.failed("The backend answered HTTP " + status + (body.isBlank() ? "" : ": " + shorten(body)));
    }

    /** The detail Spring itself writes when no controller handles the path or the method. */
    private static boolean isSpringRoutingMessage(String detail) {
        return detail.startsWith("No static resource") || detail.startsWith("No endpoint")
                || (detail.startsWith("Method '") && detail.contains("not supported"));
    }

    private static String text(JsonNode json, String field) {
        JsonNode value = json.get(field);
        return value != null && value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }

    private static String shorten(String body) {
        String oneLine = body.strip().replaceAll("\\s+", " ");
        return oneLine.length() > 200 ? oneLine.substring(0, 200) + "..." : oneLine;
    }
}
