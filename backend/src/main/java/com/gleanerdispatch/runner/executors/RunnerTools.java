package com.gleanerdispatch.runner.executors;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import com.gleanerdispatch.runner.ProcessTree;
import com.gleanerdispatch.runner.Programs;
import com.gleanerdispatch.runner.RunContext;
import com.gleanerdispatch.runner.RunnerProperties;

/**
 * The git and gh commands the runner runs itself during one run. These are the runner's own
 * steps, not the agent's, so they keep the daemon's environment (git needs the owner's SSH
 * agent or credential helper to fetch and push). Prompts are switched off: nobody is there to
 * answer. Every command and what it printed goes to the run's transcript.
 */
final class RunnerTools {

    private static final int OUTPUT_IN_TRANSCRIPT = 4000;

    private final RunnerProperties properties;
    private final String searchPath;
    private final RunContext context;
    private final Transcript transcript;

    /**
     * @param searchPath the daemon's {@code PATH}, where the programs are looked up
     */
    RunnerTools(RunnerProperties properties, String searchPath, RunContext context, Transcript transcript) {
        this.properties = properties;
        this.searchPath = searchPath;
        this.context = context;
        this.transcript = transcript;
    }

    /** What a git or gh command printed (standard output and error together) and how it ended. */
    record Output(int exitCode, String text) {

        boolean ok() {
            return exitCode == 0;
        }

        String lastLine() {
            return text.lines().map(String::strip).filter(l -> !l.isEmpty()).reduce((a, b) -> b).orElse("exit code " + exitCode);
        }
    }

    /** A git or gh step that had to work and did not. The message is written for the owner. */
    static final class StepFailed extends Exception {

        StepFailed(String message) {
            super(message);
        }
    }

    /** Runs git in {@code folder}. A git command that fails is the caller's to judge; see {@link #mustGit}. */
    Output git(Path folder, String... arguments) throws Exception {
        List<String> command = new ArrayList<>(properties.gitCommand());
        command.addAll(Arrays.asList(arguments));
        try {
            return run(folder, command);
        } catch (IOException e) {
            throw new StepFailed("Could not run '%s' (%s). Is git installed?".formatted(properties.gitCommand().get(0), e.getMessage()));
        }
    }

    /** Runs git in {@code folder} and throws {@link StepFailed} when it does not end with exit code 0. */
    Output mustGit(Path folder, String... arguments) throws Exception {
        Output output = git(folder, arguments);
        if (!output.ok()) {
            String step = Stream.of(arguments).filter(a -> !a.startsWith("-") && !a.contains("=")).limit(2)
                    .reduce((a, b) -> a + " " + b).orElse("");
            throw new StepFailed("`git %s` failed: %s.".formatted(step, output.lastLine()));
        }
        return output;
    }

    /**
     * Runs GitHub's CLI in {@code folder}.
     *
     * @throws IOException when gh cannot be started, for example because it is not installed
     */
    Output gh(Path folder, String... arguments) throws Exception {
        List<String> command = new ArrayList<>(properties.ghCommand());
        command.addAll(Arrays.asList(arguments));
        return run(folder, command);
    }

    /**
     * Runs one command and waits for it, up to {@code tool-timeout}.
     *
     * @throws IOException when the program cannot be started
     */
    private Output run(Path folder, List<String> command) throws Exception {
        Path captured = Files.createTempFile("gleaner-tool-", ".log");
        try {
            ProcessBuilder builder = new ProcessBuilder(Programs.launchable(command, searchPath))
                    .directory(folder.toFile()).redirectErrorStream(true).redirectOutput(captured.toFile());
            builder.environment().put("GIT_TERMINAL_PROMPT", "0");
            builder.environment().put("GH_PROMPT_DISABLED", "1");
            Process process = context.start(builder);
            process.getOutputStream().close();
            boolean ended;
            try {
                ended = process.waitFor(properties.toolTimeout().toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                ProcessTree.kill(process, properties.killGrace());
                throw e;
            }
            if (!ended) {
                ProcessTree.kill(process, properties.killGrace());
                transcript.event("tool", Transcript.details("command", command, "folder", folder.toString(), "timed_out", true));
                throw new StepFailed("`%s` did not finish within %d s.".formatted(
                        String.join(" ", command.subList(0, Math.min(3, command.size()))), properties.toolTimeout().toSeconds()));
            }
            String text = new String(Files.readAllBytes(captured), StandardCharsets.UTF_8).strip();
            transcript.event("tool", Transcript.details("command", command, "folder", folder.toString(), "exit", process.exitValue(),
                    "output", text.length() > OUTPUT_IN_TRANSCRIPT ? text.substring(0, OUTPUT_IN_TRANSCRIPT) + "…" : text));
            context.checkNotStopped();
            return new Output(process.exitValue(), text);
        } finally {
            Files.deleteIfExists(captured);
        }
    }
}
