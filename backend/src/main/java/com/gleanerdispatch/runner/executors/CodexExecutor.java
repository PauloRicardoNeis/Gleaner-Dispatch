package com.gleanerdispatch.runner.executors;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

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
 * is started with {@code --sandbox workspace-write}, which asks Codex to let the agent's
 * commands write in the folder it works in, the worktree. A chat task is started with
 * {@code --sandbox read-only}. Neither is ever asked for approval, because nobody is there to
 * answer. The runner only asks for the sandbox; enforcing it is Codex's part, and what exactly
 * each mode allows on each operating system has not been verified (see docs/runner.md).
 *
 * <p>The settings cannot change any of that: arguments that set, widen or switch off the
 * sandbox or the approvals, or that move the agent to another folder, are refused at startup
 * ({@link CodexArguments}).
 *
 * <p>The final answer is read from a file Codex is told to write it to
 * ({@code --output-last-message}), outside the folder the agent works in.
 */
@Component
public class CodexExecutor extends CliAgentExecutor {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * Narrows {@code workspace-write} to the folder the agent works in, for asset tasks. By
     * itself that mode also lets commands write in the system's temporary folders and in any
     * extra folder the owner's {@code ~/.codex/config.toml} lists under
     * {@code sandbox_workspace_write.writable_roots}; what is written there would neither be
     * delivered nor cleaned up. These overrides take all of that away. The settings cannot put
     * any of it back: {@link CodexArguments} refuses every override of a {@code sandbox...} key.
     *
     * <p>The three key names are found inside the program file of Codex CLI 0.174.0, next to
     * each other, and are in Codex's configuration reference; no run has shown them at work.
     */
    static final List<String> ASSET_SANDBOX = List.of(
            "-c", "sandbox_workspace_write.writable_roots=[]",
            "-c", "sandbox_workspace_write.exclude_tmpdir_env_var=true",
            "-c", "sandbox_workspace_write.exclude_slash_tmp=true");

    private final RunnerProperties.Codex codex;

    @Autowired
    public CodexExecutor(RunnerProperties properties) {
        this(properties, System.getenv());
    }

    /** For tests: {@code daemonEnvironment} stands in for the daemon's own environment variables. */
    CodexExecutor(RunnerProperties properties, Map<String, String> daemonEnvironment) {
        super(properties, daemonEnvironment);
        this.codex = properties.codex();
        checkSettings();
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
    protected String settingsBlock() {
        return "gleaner.runner.codex";
    }

    @Override
    protected List<String> ownEnvPassthrough() {
        return codex.envPassthrough();
    }

    @Override
    protected List<String> commandFromSettings(AgentMode mode) {
        return command(null, mode, Path.of("answer.md"));
    }

    @Override
    protected String forbiddenArgument(List<String> arguments) {
        return CodexArguments.firstForbidden(arguments);
    }

    @Override
    protected String forbiddenBecause() {
        return "the runner sets the sandbox, the approvals and the working folder itself, and they cannot be changed or switched off";
    }

    @Override
    protected AgentSession openSession(String model, AgentMode mode) throws IOException {
        return new Session(model, mode);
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
     * An asset task is started like a chat task but with {@code --sandbox workspace-write} and
     * {@link #ASSET_SANDBOX}: its commands may write in the folder it works in, an empty scratch
     * folder, and nowhere else.
     *
     * {@code --skip-git-repo-check} is there because a chat or asset task's scratch folder is
     * not a git repository, and Codex refuses to start outside one without it.
     *
     * @param model      the executor's model, or null for Codex's default
     * @param mode       what the run is for
     * @param answerFile where Codex writes its final message
     */
    public List<String> command(String model, AgentMode mode, Path answerFile) {
        // Only what the settings add is checked; the sandbox flags below are the runner's own.
        refuseForbidden(Stream.concat(codex.command().stream().skip(1), codex.extraArgs().stream()).toList());
        List<String> command = new ArrayList<>(codex.command());
        command.addAll(List.of("exec", "--json", "--color", "never",
                "--sandbox", mode == AgentMode.CHAT ? "read-only" : "workspace-write",
                "-c", "approval_policy=never"));
        if (mode == AgentMode.ASSET) {
            command.addAll(ASSET_SANDBOX);
        }
        if (mode != AgentMode.CODE) {
            command.add("--skip-git-repo-check");
        }
        if (model != null && !model.isBlank()) {
            command.addAll(List.of("--model", model));
        }
        command.addAll(List.of("--output-last-message", answerFile.toString()));
        command.addAll(codex.extraArgs());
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

        Session(String model, AgentMode mode) throws IOException {
            // Not in the agent's folder: there it would end up in the commit, and a read-only task has no business writing.
            this.answerFile = Files.createTempFile("gleaner-codex-answer-", ".md");
            try {
                this.command = CodexExecutor.this.command(model, mode, answerFile);
            } catch (RuntimeException e) {
                close(); // no session comes of this, so nobody else would remove the file
                throw e;
            }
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
