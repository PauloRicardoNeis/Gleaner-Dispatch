package com.gleanerdispatch.runner.executors;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import com.gleanerdispatch.runner.ProcessTree;
import com.gleanerdispatch.runner.RunContext;

/**
 * Runs one agent process from start to exit: writes the prompt to its standard input, copies
 * every line it prints to the transcript, and remembers the last lines of its error output
 * for the run's message. It knows nothing about any particular agent.
 *
 * <p>When the process ends by itself, whatever it started and left running is stopped before
 * {@link #run} returns: the caller goes on to read the folder the agent worked in, and nothing
 * should still be writing there. See {@link ProcessTree.Offspring} for how far that reaches.
 */
final class AgentProcess {

    private static final int ERROR_LINES_KEPT = 5;
    /** How often the processes the agent has started are noted while it runs. */
    private static final long LOOK_EVERY_MILLIS = 500;

    private AgentProcess() {
    }

    /**
     * How the process ended.
     *
     * @param lastErrors the last few lines of its error output, joined with {@code " | "}
     */
    record Exit(int code, String lastErrors) {
    }

    /**
     * Starts the process through {@code context}, so the runner can stop it, and waits for it.
     *
     * @param onOutput  gets every line of standard output, after it was written to the transcript
     * @param killGrace how long the process gets to stop when this thread is interrupted
     * @throws IOException when the program cannot be started
     */
    static Exit run(ProcessBuilder builder, String prompt, RunContext context, Transcript transcript,
            Consumer<String> onOutput, Duration killGrace) throws IOException, InterruptedException {
        Process process = context.start(builder);
        Deque<String> lastErrors = new ArrayDeque<>();
        Thread output = pump(process.getInputStream(), line -> {
            transcript.agentOutput(line);
            onOutput.accept(line);
        });
        Thread errors = pump(process.getErrorStream(), line -> {
            transcript.agentError(line);
            synchronized (lastErrors) {
                lastErrors.addLast(line);
                if (lastErrors.size() > ERROR_LINES_KEPT) {
                    lastErrors.removeFirst();
                }
            }
        });
        try (OutputStream stdin = process.getOutputStream()) {
            stdin.write(prompt.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            // The process ended (or was killed) before it read the whole prompt; its exit code tells the rest.
        }
        ProcessTree.Offspring offspring = new ProcessTree.Offspring(process);
        int exitCode;
        try {
            while (!process.waitFor(LOOK_EVERY_MILLIS, TimeUnit.MILLISECONDS)) {
                offspring.look();
            }
            exitCode = process.exitValue();
            int leftovers = offspring.killLeftovers(killGrace);
            if (leftovers > 0) {
                transcript.event("leftover_processes_stopped", Transcript.details("count", leftovers));
            }
            // The streams end when the process does; the limit only guards against a stray grandchild holding them open.
            output.join(5000);
            errors.join(5000);
        } catch (InterruptedException e) {
            ProcessTree.kill(process, killGrace);
            throw e;
        }
        synchronized (lastErrors) {
            return new Exit(exitCode, String.join(" | ", lastErrors));
        }
    }

    private static Thread pump(InputStream stream, Consumer<String> sink) {
        Thread thread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    sink.accept(line);
                }
            } catch (IOException e) {
                // the process was killed; whatever arrived before is already in the transcript
            }
        }, "agent-output");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }
}
