package com.gleanerdispatch.cli;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpServer;

/**
 * A stand-in for the backend in command-line tests: a real HTTP server on a free local port
 * that answers with canned JSON and remembers every request it got. Anything without a canned
 * answer gets the same plain 404 that Spring sends for a path no controller handles.
 */
final class FakeBackend implements AutoCloseable {

    /** "Now" in every command-line test. */
    static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");
    /** One hour ahead of UTC in November, so a test can tell local time from UTC. */
    static final ZoneId ZONE = ZoneId.of("Europe/Paris");

    /** One request the server received. {@code target} is the path with its query string. */
    record Request(String method, String target, String contentType, String body) {
    }

    /** What one run of the command line printed and returned. */
    record Result(int exitCode, String out, String err) {
    }

    private record Answer(int status, String body) {
    }

    private final HttpServer server;
    private final Map<String, Answer> answers = new ConcurrentHashMap<>();
    private final List<Request> requests = new CopyOnWriteArrayList<>();

    FakeBackend() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", exchange -> {
            String method = exchange.getRequestMethod();
            String target = exchange.getRequestURI().toString();
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(new Request(method, target, exchange.getRequestHeaders().getFirst("Content-Type"), body));
            Answer answer = answers.get(method + " " + exchange.getRequestURI().getPath());
            if (answer == null) {
                answer = new Answer(404, "{\"timestamp\":\"2026-11-30T12:00:00Z\",\"status\":404,\"error\":\"Not Found\",\"path\":\""
                        + exchange.getRequestURI().getPath() + "\"}");
            }
            byte[] bytes = answer.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            if (bytes.length == 0) {
                exchange.sendResponseHeaders(answer.status(), -1);
            } else {
                exchange.sendResponseHeaders(answer.status(), bytes.length);
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        server.start();
    }

    /** Cans an answer. {@code route} is the method and the path without query, such as {@code "GET /api/tasks"}. */
    FakeBackend on(String route, int status, String body) {
        answers.put(route, new Answer(status, body));
        return this;
    }

    FakeBackend on(String route, String body) {
        return on(route, 200, body);
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    List<Request> requests() {
        return new ArrayList<>(requests);
    }

    /** The only request received; fails when there were none or several. */
    Request onlyRequest() {
        if (requests.size() != 1) {
            throw new AssertionError("Expected exactly one request, got " + requests);
        }
        return requests.get(0);
    }

    /** Runs the command line against this server, with the clock fixed at {@link #NOW} and local time in {@link #ZONE}. */
    Result run(String... args) {
        return runAt(url(), args);
    }

    /** Runs the command line with the given backend address in {@code GLEANER_URL}. */
    static Result runAt(String url, String... args) {
        return runWith(Map.of("GLEANER_URL", url), args);
    }

    static Result runWith(Map<String, String> env, String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exitCode = GleanerCli.run(args, env, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), Clock.fixed(NOW, ZoneOffset.UTC), ZONE);
        return new Result(exitCode, printed(out), printed(err));
    }

    /**
     * What was printed, with every line ending as {@code \n}. The command line ends its lines the
     * way the system does ({@code \r\n} on Windows), and the tests should read the same everywhere.
     */
    private static String printed(ByteArrayOutputStream stream) {
        return stream.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
