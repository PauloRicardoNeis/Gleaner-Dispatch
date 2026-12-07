package com.gleanerdispatch.runner.collectors;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.gleanerdispatch.runner.ProcessTree;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Talks to {@code codex app-server}, the interface Codex's own editor plug-ins use. We start
 * it as a child process and exchange one JSON object per line over its stdin and stdout
 * (JSON-RPC 2.0, but Codex leaves out the {@code "jsonrpc":"2.0"} field):
 *
 * <pre>
 * we send:   {"id":1,"method":"initialize","params":{"clientInfo":{"name":"gleaner-dispatch",...}}}
 * it sends:  {"id":1,"result":{...}}
 * we send:   {"method":"initialized","params":{}}
 * we send:   {"id":2,"method":"account/rateLimits/read","params":{}}
 * it sends:  {"id":2,"result":{"rateLimits":{"primary":{...},"secondary":{...}}}}
 * </pre>
 *
 * The server may also send lines we did not ask for (notifications); those are skipped.
 * One call starts one process and always stops it again, also on timeout.
 */
public class CodexAppServerClient {

    private static final int INITIALIZE_ID = 1;
    private static final int RATE_LIMITS_ID = 2;

    private final List<String> command;
    private final Path codexHome;
    private final Duration timeout;

    /**
     * @param command   the program and its arguments, e.g. {@code [/usr/local/bin/codex, app-server]}
     * @param codexHome passed to the process as {@code CODEX_HOME}; null leaves Codex's default
     * @param timeout   for the whole exchange, including process start-up
     */
    public CodexAppServerClient(List<String> command, Path codexHome, Duration timeout) {
        this.command = List.copyOf(command);
        this.codexHome = codexHome;
        this.timeout = timeout;
    }

    /** Starts the app-server, asks for the rate limits, stops it, and returns the {@code result} object. */
    public JsonNode readRateLimits() throws Exception {
        ProcessBuilder builder = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD);
        if (codexHome != null) {
            builder.environment().put("CODEX_HOME", codexHome.toString());
        }
        Process process = builder.start();
        // The exchange blocks while reading, so it runs on its own thread and we wait with a deadline.
        ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "codex-app-server");
            thread.setDaemon(true);
            return thread;
        });
        try {
            Future<JsonNode> answer = worker.submit(() -> exchange(
                    new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8)),
                    new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))));
            return answer.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new SourceException("codex app-server did not answer within " + timeout.toSeconds() + " s.");
        } catch (ExecutionException e) {
            // Unwrap so the caller sees the real reason, not "ExecutionException".
            if (e.getCause() instanceof Exception cause) {
                throw cause;
            }
            throw e;
        } finally {
            stop(process);
            worker.shutdownNow();
        }
    }

    /**
     * The conversation itself, on plain streams so tests can run it without a process.
     *
     * @return the {@code result} of {@code account/rateLimits/read}
     */
    static JsonNode exchange(Writer toServer, BufferedReader fromServer) throws IOException, SourceException {
        ObjectNode initialize = request(INITIALIZE_ID, "initialize");
        ObjectNode clientInfo = ((ObjectNode) initialize.get("params")).putObject("clientInfo");
        clientInfo.put("name", "gleaner-dispatch");
        clientInfo.put("title", "Gleaner Dispatch");
        clientInfo.put("version", "0.1.0");
        send(toServer, initialize);
        awaitResult(fromServer, INITIALIZE_ID, "initialize");

        ObjectNode initialized = CollectorJson.MAPPER.createObjectNode();
        initialized.put("method", "initialized");
        initialized.putObject("params");
        send(toServer, initialized);

        send(toServer, request(RATE_LIMITS_ID, "account/rateLimits/read"));
        return awaitResult(fromServer, RATE_LIMITS_ID, "account/rateLimits/read");
    }

    private static ObjectNode request(int id, String method) {
        ObjectNode request = CollectorJson.MAPPER.createObjectNode();
        request.put("id", id);
        request.put("method", method);
        request.putObject("params");
        return request;
    }

    private static void send(Writer toServer, JsonNode message) throws IOException {
        toServer.write(CollectorJson.MAPPER.writeValueAsString(message));
        toServer.write('\n');
        toServer.flush();
    }

    /** Reads lines until the response with our id arrives; skips notifications and anything that is not JSON. */
    private static JsonNode awaitResult(BufferedReader fromServer, int id, String method) throws IOException, SourceException {
        String line;
        while ((line = fromServer.readLine()) != null) {
            JsonNode message;
            try {
                message = CollectorJson.MAPPER.readTree(line);
            } catch (JacksonException e) {
                continue;
            }
            if (!message.path("id").isNumber() || message.path("id").asInt() != id || message.has("method")) {
                continue;
            }
            if (message.has("error")) {
                String detail = message.path("error").path("message").asString("unknown error");
                throw new SourceException("codex app-server refused " + method + ": " + detail);
            }
            return message.path("result");
        }
        throw new SourceException("codex app-server closed the connection before answering " + method + ".");
    }

    /** Asks the process and its children to stop, then kills whatever is still alive after two seconds. */
    private static void stop(Process process) {
        // `codex` is often a small launcher script that starts the real program, so stop the children too.
        List<ProcessHandle> children = ProcessTree.descendants(process.toHandle());
        try {
            process.getOutputStream().close();
        } catch (IOException ignored) {
            // the process is already gone
        }
        children.forEach(ProcessHandle::destroy);
        process.destroy();
        try {
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
        }
        children.stream().filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly);
    }
}
