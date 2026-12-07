package com.gleanerdispatch.runner.executors;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.gleanerdispatch.backlog.ExecutorType;
import com.gleanerdispatch.runner.RunnerProperties;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Runs a task with the Codex CLI in headless mode ({@code codex exec}), signed in with the
 * owner's subscription. The flow of a run (worktree, commit, delivery, outbox) is in
 * {@link CliAgentExecutor}; this class holds what is particular to Codex: its command line and
 * how to read how it went.
 *
 * <p>Codex confines the agent with a sandbox instead of a list of allowed tools. A code task
 * runs with {@code workspace-write}: it can write inside its worktree and nowhere else. A chat
 * task runs with {@code read-only}. Neither is ever asked for approval, because nobody is
 * there to answer; what the sandbox does not allow simply fails. The flags that switch the
 * sandbox or the approvals off are refused even if someone configures them.
 *
 * <p>The final answer is read from a file Codex is told to write it to
 * ({@code --output-last-message}), outside the folder the agent works in.
 */
@Component
public class CodexExecutor extends CliAgentExecutor {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** Arguments and values that switch the sandbox or the approvals off. Never passed, whatever the settings say. */
    private static final List<String> FORBIDDEN = List.of("dangerously-bypass", "danger-full-access", "--yolo");

    private final RunnerProperties.Codex codex;

    @Autowired
    public CodexExecutor(RunnerProperties properties) {
        this(properties, System.getenv());
    }

    /** For tests: {@code daemonEnvironment} stands in for the daemon's own environment variables. */
    CodexExecutor(RunnerProperties properties, Map<String, String> daemonEnvironment) {
        super(properties, daemonEnvironment);
        this.codex = properties.codex();
        // Fail at startup, not at 3 AM: build both command lines once so a forbidden flag is caught now.
        Path anyFile = Path.of("answer.md");
        command(null, false, anyFile);
        command(null, true, anyFile);
    }

    @Override
    public ExecutorType type() {
        return ExecutorType.CODEX;
    }

    @Override
    protected String agentName() {
        return "Codex";
    }

    @Override
    protected String commandSetting() {
        return "gleaner.runner.codex.command";
    }

    @Override
    protected List<String> envPassthrough() {
        return codex.envPassthrough();
    }

    @Override
    protected AgentSession openSession(String model, boolean chat) throws IOException {
        return new Session(model, chat);
    }

    /**
     * The exact command line, without the prompt ({@code codex exec} reads it from standard
     * input when none is given as an argument). A code task runs:
     *
     * <pre>
     * codex exec --json --color never --sandbox workspace-write -c approval_policy=never
     *   [--model &lt;model&gt;] --output-last-message &lt;file&gt; [extra args]
     * </pre>
     *
     * and a chat task:
     *
     * <pre>
     * codex exec --json --color never --sandbox read-only -c approval_policy=never
     *   --skip-git-repo-check [--model &lt;model&gt;] --output-last-message &lt;file&gt; [extra args]
     * </pre>
     *
     * {@code --skip-git-repo-check} is there because a chat task's scratch folder is not a
     * git repository, and Codex refuses to start outside one without it.
     *
     * @param model      the executor's model, or null for Codex's default
     * @param chat       true for chat tasks (read-only sandbox), false for code tasks
     * @param answerFile where Codex writes its final message
     */
    public List<String> command(String model, boolean chat, Path answerFile) {
        List<String> command = new ArrayList<>(codex.command());
        command.addAll(List.of("exec", "--json", "--color", "never",
                "--sandbox", chat ? "read-only" : "workspace-write",
                "-c", "approval_policy=never"));
        if (chat) {
            command.add("--skip-git-repo-check");
        }
        if (model != null && !model.isBlank()) {
            command.addAll(List.of("--model", model));
        }
        command.addAll(List.of("--output-last-message", answerFile.toString()));
        command.addAll(codex.extraArgs());
        for (String argument : command) {
            String lower = argument.toLowerCase(Locale.ROOT);
            if (FORBIDDEN.stream().anyMatch(lower::contains)) {
                throw new IllegalStateException("gleaner.runner.codex must not use '" + argument
                        + "': agents never run with the sandbox or the approvals switched off.");
            }
        }
        return command;
    }

    /**
     * One {@code codex exec} process. Whether it worked is told by its exit code, the answer
     * is in the file it was asked to write, and the reason for a failure is taken from the
     * {@code error} and {@code turn.failed} events of its JSON output when there are any.
     */
    private final class Session implements AgentSession {

        private final Path answerFile;
        private final List<String> command;
        private final AtomicReference<String> lastError = new AtomicReference<>();

        Session(String model, boolean chat) throws IOException {
            // Not in the agent's folder: there it would end up in the commit, and a read-only task has no business writing.
            this.answerFile = Files.createTempFile("gleaner-codex-answer-", ".md");
            this.command = CodexExecutor.this.command(model, chat, answerFile);
        }

        @Override
        public List<String> command() {
            return command;
        }

        @Override
        public void onOutput(String line) {
            if (!line.startsWith("{") || !(line.contains("\"error\"") || line.contains("\"turn.failed\""))) {
                return;
            }
            try {
                JsonNode node = MAPPER.readTree(line);
                String message = switch (node.path("type").asString("")) {
                    case "error" -> node.path("message").asString("");
                    case "turn.failed" -> node.path("error").path("message").asString("");
                    default -> "";
                };
                if (!message.isBlank()) {
                    lastError.set(message);
                }
            } catch (JacksonException e) {
                // not an event we can read
            }
        }

        @Override
        public AgentOutcome outcome(int exitCode, String lastErrors) {
            if (exitCode != 0) {
                String reported = lastError.get();
                String detail = reported != null ? reported : lastErrors.isBlank() ? "it printed no error" : lastErrors;
                return AgentOutcome.failed(exitCode,
                        "Codex exited with code %d: %s.".formatted(exitCode, AgentOutcome.shorten(detail)));
            }
            return AgentOutcome.finished(exitCode, answer(), "", "");
        }

        private String answer() {
            try {
                return Files.exists(answerFile) ? Files.readString(answerFile, StandardCharsets.UTF_8) : "";
            } catch (IOException e) {
                return "";
            }
        }

        @Override
        public void close() {
            try {
                Files.deleteIfExists(answerFile);
            } catch (IOException e) {
                // a small file left in the temporary folder
            }
        }
    }
}
