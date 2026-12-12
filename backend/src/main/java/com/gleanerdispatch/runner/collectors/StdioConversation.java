package com.gleanerdispatch.runner.collectors;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.gleanerdispatch.runner.ProcessTree;

/**
 * Starts a CLI as a child process, holds one short conversation with it over its stdin and
 * stdout, and always stops it again: when the conversation ends, fails or runs past its deadline.
 * The clients that ask a provider's own CLI for usage ({@link CodexAppServerClient},
 * {@link ClaudeControlClient}) each bring the conversation; this class owns the process.
 */
final class StdioConversation {

    /** What is said to the process; plain streams, so tests can run it without one. */
    @FunctionalInterface
    interface Exchange<T> {
        T run(Writer toProcess, BufferedReader fromProcess) throws Exception;
    }

    private StdioConversation() {
    }

    /**
     * @param builder  the process to start; its stdin and stdout are used, stderr as the builder says
     * @param timeout  for the whole conversation, including process start-up
     * @param who      names the process in the timeout message, e.g. {@code codex app-server}
     */
    static <T> T run(ProcessBuilder builder, Duration timeout, String who, Exchange<T> exchange) throws Exception {
        Process process = builder.start();
        // The exchange blocks while reading, so it runs on its own thread and we wait with a deadline.
        ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "stdio-" + who);
            thread.setDaemon(true);
            return thread;
        });
        try {
            Future<T> answer = worker.submit(() -> exchange.run(
                    new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8)),
                    new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))));
            return answer.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new SourceException(who + " did not answer within " + timeout.toSeconds() + " s.");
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

    /** Asks the process and its children to stop, then kills whatever is still alive after two seconds. */
    private static void stop(Process process) {
        // A CLI is often a small launcher script that starts the real program, so stop the children too.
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
