package com.gleanerdispatch.runner.executors;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.gleanerdispatch.backlog.Delivery;
import com.gleanerdispatch.backlog.ExecutorType;
import com.gleanerdispatch.backlog.TaskKind;
import com.gleanerdispatch.runner.HostOs;
import com.gleanerdispatch.runner.ProcessTree;
import com.gleanerdispatch.runner.Programs;
import com.gleanerdispatch.runner.RunContext;
import com.gleanerdispatch.runner.RunJob;
import com.gleanerdispatch.runner.RunResult;
import com.gleanerdispatch.runner.RunStoppedException;
import com.gleanerdispatch.runner.RunnerProperties;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Runs a task with the Claude Code CLI in headless mode ({@code claude -p}), signed in with
 * the owner's subscription. docs/runner.md explains the whole thing; this is the short version.
 *
 * <p><b>Code tasks</b> (delivery branch, commit or pull_request):
 * <ol>
 * <li>Make a fresh git worktree of the task's repository in {@code <data-dir>/worktrees/run-<id>},
 * on a new branch cut from the base branch. The owner's own checkout is never touched: the
 * only commands run there are a fetch and {@code git worktree add/remove}.</li>
 * <li>Run {@code claude -p} in that folder, the prompt on its standard input, with an
 * allowlist of tools and a turn limit. Everything it prints goes to the transcript.</li>
 * <li>Commit whatever the agent left uncommitted. No commits at all means the run failed.</li>
 * <li>Deliver: leave the branch (branch, commit), or push it and open a <i>draft</i> pull
 * request with {@code gh} (pull_request). Nothing is ever pushed to the base branch.</li>
 * <li>Remove the worktree folder (the branch stays). After a failure the folder is kept so
 * the owner can look at it, and the run's message says where it is.</li>
 * </ol>
 *
 * <p><b>Chat tasks</b> (delivery file): run in an empty scratch folder with read-only tools,
 * and write the final answer to {@code <data-dir>/outbox/<task-id>-run-<id>.md}.
 *
 * <p>The agent's process gets a short list of environment variables (PATH, HOME and what
 * Claude Code needs to find its sign-in) instead of the daemon's whole environment, and the
 * flag that switches all permission checks off is refused even if someone configures it.
 */
@Component
public class ClaudeCodeExecutor implements AgentExecutor {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final List<String> OUTPUT_FORMATS = List.of("stream-json", "json");
    /** Arguments and values that switch permission checks off. Never passed, whatever the settings say. */
    private static final List<String> FORBIDDEN = List.of("--dangerously-skip-permissions",
            "--allow-dangerously-skip-permissions", "bypasspermissions");
    private static final int OUTPUT_IN_TRANSCRIPT = 4000;

    private final RunnerProperties properties;
    private final RunnerProperties.ClaudeCode claude;
    private final Map<String, String> daemonEnvironment;

    @Autowired
    public ClaudeCodeExecutor(RunnerProperties properties) {
        this(properties, System.getenv());
    }

    /** For tests: {@code daemonEnvironment} stands in for the daemon's own environment variables. */
    ClaudeCodeExecutor(RunnerProperties properties, Map<String, String> daemonEnvironment) {
        this.properties = properties;
        this.claude = properties.claudeCode();
        this.daemonEnvironment = HostOs.current().environment(daemonEnvironment);
        if (!OUTPUT_FORMATS.contains(claude.outputFormat())) {
            throw new IllegalStateException("gleaner.runner.claude-code.output-format must be one of "
                    + OUTPUT_FORMATS + ", got '" + claude.outputFormat() + "'");
        }
        // Fail at startup, not at 3 AM: build both command lines once so a forbidden flag is caught now.
        command(null, false);
        command(null, true);
    }

    @Override
    public ExecutorType type() {
        return ExecutorType.CLAUDE_CODE;
    }

    @Override
    public RunResult execute(RunJob job, RunContext context) throws Exception {
        if (job.delivery() == Delivery.CLOUD_AGENT) {
            return RunResult.failed("Delivery 'cloud_agent' is not supported yet: the Claude Code executor only runs on this computer.");
        }
        if (job.kind() == TaskKind.ASSET) {
            return RunResult.failed("Asset tasks are not supported yet.");
        }
        try (Transcript transcript = Transcript.open(job.paths().transcript())) {
            transcript.event("run", details(
                    "run", job.runId(), "task", job.taskId(), "executor", job.executorId(),
                    "delivery", job.delivery().name().toLowerCase(Locale.ROOT), "prompt", job.prompt()));
            try {
                RunResult result = job.delivery() == Delivery.FILE
                        ? runChatTask(job, context, transcript)
                        : runCodeTask(job, context, transcript);
                transcript.event("finished", details(
                        "status", result.status().name().toLowerCase(Locale.ROOT), "message", result.message()));
                return result;
            } catch (RunStoppedException | InterruptedException e) {
                transcript.event("stopped", details("reason", String.valueOf(context.stopReason())));
                throw e;
            }
        }
    }

    // ---------------------------------------------------------------- code tasks

    private RunResult runCodeTask(RunJob job, RunContext context, Transcript transcript) throws Exception {
        if (job.repo() == null || job.repo().isBlank()) {
            return RunResult.failed("The task has no workspace.repo, so there is nowhere to work.");
        }
        Path repo = expandHome(job.repo()).toAbsolutePath().normalize();
        String base = job.baseBranch();
        String branch = job.branch();
        Path worktree = job.paths().worktree();
        if (branch == null || branch.isBlank() || branch.equals(base)) {
            // The one rule that must hold no matter what the caller sends: never work on the base branch.
            return RunResult.failed("Refusing to run: the run's branch must be a new branch, not the base branch '" + base + "'.");
        }
        if (!Files.isDirectory(repo)) {
            return RunResult.failed("The repository folder " + repo + " does not exist.");
        }
        if (Files.exists(worktree)) {
            return RunResult.failed("The worktree folder " + worktree + " already exists; remove it and try again.");
        }

        List<String> notes = new ArrayList<>();
        String startPoint;
        boolean hasOrigin;
        try {
            if (!git(context, transcript, repo, "rev-parse", "--git-dir").ok()) {
                return RunResult.failed(repo + " is not a git repository.");
            }
            hasOrigin = git(context, transcript, repo, "remote").text().lines().anyMatch("origin"::equals);
            if (hasOrigin && !git(context, transcript, repo, "fetch", "origin").ok()) {
                notes.add("Could not fetch from origin, so the work started from the local copy.");
            }
            startPoint = startPoint(job, context, transcript, repo, hasOrigin);
            if (startPoint == null) {
                return RunResult.failed("Base branch '" + base + "' was not found in " + repo + ".");
            }
            Files.createDirectories(worktree.getParent());
            mustGit(context, transcript, repo, "worktree", "add", "--no-track", "-b", branch, worktree.toString(), startPoint);
        } catch (StepFailed e) {
            return RunResult.failed(e.getMessage());
        }

        // From here on a worktree and a branch exist. On failure both are kept and the message says where.
        String kept = " The worktree is kept at %s (branch %s) for inspection.".formatted(worktree, branch);
        try {
            String baseCommit = mustGit(context, transcript, worktree, "rev-parse", "HEAD").text();
            AgentOutcome agent;
            try {
                agent = runAgent(job, context, transcript, worktree, false);
            } catch (AgentNotStarted e) {
                // The agent never ran, so there is nothing to inspect: tidy the worktree and branch away.
                git(context, transcript, repo, "worktree", "remove", "--force", worktree.toString());
                git(context, transcript, repo, "branch", "-D", branch);
                return RunResult.failed(e.getMessage());
            }
            if (!agent.ok()) {
                return RunResult.failed(agent.failure() + kept, branch, agent.exitCode());
            }

            String currentBranch = mustGit(context, transcript, worktree, "rev-parse", "--abbrev-ref", "HEAD").text();
            if (!branch.equals(currentBranch)) {
                return RunResult.failed("The agent left the worktree on '%s' instead of '%s'; nothing was delivered.%s"
                        .formatted(currentBranch, branch, kept), branch, agent.exitCode());
            }
            if (!mustGit(context, transcript, worktree, "status", "--porcelain").text().isEmpty()) {
                commitLeftovers(job, context, transcript, worktree);
            }
            int commits = Integer.parseInt(
                    mustGit(context, transcript, worktree, "rev-list", "--count", baseCommit + "..HEAD").text());
            if (commits == 0) {
                // Nothing to look at, so the empty worktree and branch are tidied away.
                git(context, transcript, repo, "worktree", "remove", "--force", worktree.toString());
                git(context, transcript, repo, "branch", "-D", branch);
                return RunResult.failed("The agent made no changes, so there is nothing to deliver." + agent.denialNote(),
                        null, agent.exitCode());
            }

            String link = branch;
            String summary = "Claude Code finished%s. %d commit(s) on branch %s, cut from %s."
                    .formatted(agent.turnsNote(), commits, branch, startPoint);
            if (job.delivery() == Delivery.PULL_REQUEST) {
                String pullRequest = openDraftPullRequest(job, context, transcript, worktree, hasOrigin, notes);
                if (pullRequest != null) {
                    link = pullRequest;
                    summary += " Draft pull request: " + pullRequest;
                }
            }
            if (!git(context, transcript, repo, "worktree", "remove", "--force", worktree.toString()).ok()) {
                notes.add("The worktree folder " + worktree + " could not be removed.");
            }
            return RunResult.succeeded(join(summary + agent.denialNote(), notes), link, branch, agent.exitCode());
        } catch (StepFailed | IOException e) {
            return RunResult.failed(e.getMessage() + kept, branch, null);
        }
    }

    /**
     * Where the new branch starts. For a pull request that is {@code origin/<base>} when it
     * exists, so the request contains only the agent's commits. Otherwise the local base
     * branch, which may hold work the owner has not pushed yet.
     */
    private String startPoint(RunJob job, RunContext context, Transcript transcript, Path repo, boolean hasOrigin)
            throws Exception {
        String base = job.baseBranch();
        boolean local = git(context, transcript, repo, "rev-parse", "--verify", "--quiet",
                "refs/heads/" + base + "^{commit}").ok();
        boolean remote = hasOrigin && git(context, transcript, repo, "rev-parse", "--verify", "--quiet",
                "refs/remotes/origin/" + base + "^{commit}").ok();
        if (remote && (job.delivery() == Delivery.PULL_REQUEST || !local)) {
            return "origin/" + base;
        }
        return local ? base : null;
    }

    /** Commits what the agent changed but did not commit itself. */
    private void commitLeftovers(RunJob job, RunContext context, Transcript transcript, Path worktree) throws Exception {
        mustGit(context, transcript, worktree, "add", "-A");
        List<String> commit = new ArrayList<>();
        if (!git(context, transcript, worktree, "config", "user.email").ok()) {
            // No git identity on this computer; a commit would fail without one.
            commit.addAll(List.of("-c", "user.name=Gleaner Dispatch", "-c", "user.email=gleaner-dispatch@localhost"));
        }
        // Signing may ask for a passphrase, and nobody is there to type it. This is a review branch.
        commit.addAll(List.of("-c", "commit.gpgsign=false", "commit", "-m", "Gleaner: " + job.taskTitle(), "-m",
                "Task %s, run %d, done by Claude Code through Gleaner Dispatch.\nThe agent left these changes uncommitted; the runner committed them."
                        .formatted(job.taskId(), job.runId())));
        mustGit(context, transcript, worktree, commit.toArray(String[]::new));
    }

    /**
     * Pushes the run's branch (only that branch) and opens a draft pull request. When a step
     * cannot be done the work stays on the branch and a note says what is missing.
     *
     * @return the pull request's URL, or null when none was opened
     */
    private String openDraftPullRequest(RunJob job, RunContext context, Transcript transcript, Path worktree,
            boolean hasOrigin, List<String> notes) throws Exception {
        String branch = job.branch();
        if (!hasOrigin) {
            notes.add("The repository has no 'origin' remote, so no pull request was opened; the work is on the local branch.");
            return null;
        }
        ToolOutput push = git(context, transcript, worktree, "push", "origin",
                "refs/heads/" + branch + ":refs/heads/" + branch);
        if (!push.ok()) {
            notes.add("Pushing to origin failed (" + push.lastLine() + "), so no pull request was opened; the work is on the local branch.");
            return null;
        }
        ToolOutput pullRequest;
        try {
            List<String> command = new ArrayList<>(properties.ghCommand());
            command.addAll(List.of("pr", "create", "--draft", "--base", job.baseBranch(), "--head", branch,
                    "--title", job.taskTitle(), "--body", pullRequestBody(job)));
            pullRequest = tool(context, transcript, worktree, command);
        } catch (IOException e) {
            notes.add("The branch was pushed to origin, but `%s` could not be started (%s), so no pull request was opened. Is GitHub's CLI installed? Open one from the branch by hand."
                    .formatted(properties.ghCommand().get(0), e.getMessage()));
            return null;
        }
        String url = pullRequest.text().lines().map(String::strip).filter(l -> l.startsWith("http")).reduce((a, b) -> b)
                .orElse(null);
        if (!pullRequest.ok() || url == null) {
            notes.add("The branch was pushed to origin, but `gh pr create` failed (" + pullRequest.lastLine()
                    + "). Open the pull request by hand.");
            return null;
        }
        return url;
    }

    private static String pullRequestBody(RunJob job) {
        return """
                Draft opened by Gleaner Dispatch: this work was done by Claude Code from leftover quota. \
                Review it before merging; nothing merges by itself.

                Task `%s`, run %d.

                Prompt:

                %s
                """.formatted(job.taskId(), job.runId(), job.prompt().strip().indent(4).stripTrailing());
    }

    // ---------------------------------------------------------------- chat tasks

    private RunResult runChatTask(RunJob job, RunContext context, Transcript transcript) throws Exception {
        Path scratch = job.paths().scratch();
        Path outboxFile = job.paths().outboxFile();
        Files.createDirectories(scratch);
        try {
            AgentOutcome agent = runAgent(job, context, transcript, scratch, true);
            if (!agent.ok()) {
                return RunResult.failed(agent.failure(), null, agent.exitCode());
            }
            String answer = agent.answer();
            if (answer.isBlank()) {
                return RunResult.failed("Claude Code gave no final answer." + agent.denialNote(), null, agent.exitCode());
            }
            Files.createDirectories(outboxFile.getParent());
            Files.writeString(outboxFile, answer.strip() + "\n", StandardCharsets.UTF_8);
            return RunResult.succeeded("Claude Code finished%s. The answer is in %s.%s"
                    .formatted(agent.turnsNote(), outboxFile, agent.denialNote()), outboxFile.toString(), null, agent.exitCode());
        } finally {
            deleteRecursively(scratch);
        }
    }

    // ---------------------------------------------------------------- the agent's process

    /**
     * The exact command line, without the prompt (which goes to standard input). With the
     * default settings a code task runs:
     *
     * <pre>
     * claude -p --output-format stream-json --verbose --permission-mode acceptEdits
     *   --allowedTools "Read,Edit,Write,Glob,Grep,Bash(git status *),Bash(git diff *),Bash(git log *),Bash(git add *),Bash(git commit *)"
     *   --max-turns 40 [--model &lt;model&gt;] [extra args]
     * </pre>
     *
     * and a chat task:
     *
     * <pre>
     * claude -p --output-format stream-json --verbose --permission-mode dontAsk
     *   --tools "Read,Glob,Grep,WebSearch,WebFetch" --allowedTools "WebSearch,WebFetch"
     *   --max-turns 40 [--model &lt;model&gt;] [extra args]
     * </pre>
     *
     * Every element is one argument handed straight to the operating system; no shell is
     * involved, so nothing in the settings or the task can be read as shell syntax
     * ({@link Programs} keeps that true on Windows).
     *
     * @param model the executor's model, or null for Claude Code's default
     * @param chat  true for chat tasks (read-only tools), false for code tasks
     */
    public List<String> command(String model, boolean chat) {
        List<String> command = new ArrayList<>(claude.command());
        command.addAll(List.of("-p", "--output-format", claude.outputFormat()));
        if (claude.outputFormat().equals("stream-json")) {
            command.add("--verbose"); // Claude Code requires it for stream-json in print mode
        }
        command.addAll(List.of("--permission-mode", chat ? claude.chatPermissionMode() : claude.permissionMode()));
        if (chat && !claude.chatTools().isEmpty()) {
            command.addAll(List.of("--tools", String.join(",", claude.chatTools())));
        }
        List<String> allowed = chat ? claude.chatAllowedTools() : claude.allowedTools();
        if (!allowed.isEmpty()) {
            command.addAll(List.of("--allowedTools", String.join(",", allowed)));
        }
        if (claude.maxTurns() > 0) {
            command.addAll(List.of("--max-turns", String.valueOf(claude.maxTurns())));
        }
        if (model != null && !model.isBlank()) {
            command.addAll(List.of("--model", model));
        }
        command.addAll(claude.extraArgs());
        for (String argument : command) {
            String lower = argument.toLowerCase(Locale.ROOT);
            if (FORBIDDEN.stream().anyMatch(lower::contains)) {
                throw new IllegalStateException("gleaner.runner.claude-code must not use '" + argument
                        + "': agents never run with permission checks switched off.");
            }
        }
        return command;
    }

    private AgentOutcome runAgent(RunJob job, RunContext context, Transcript transcript, Path folder, boolean chat)
            throws IOException, InterruptedException {
        List<String> command = command(job.model(), chat);
        ProcessBuilder builder = new ProcessBuilder().directory(folder.toFile());
        Map<String, String> environment = builder.environment();
        environment.clear();
        for (String name : claude.envPassthrough()) {
            String value = daemonEnvironment.get(name);
            if (value != null) {
                environment.put(name, value);
            }
        }
        transcript.event("agent_start", details("command", command, "folder", folder.toString(),
                "environment", List.copyOf(environment.keySet())));

        Process process;
        try {
            process = context.start(builder.command(Programs.launchable(command, daemonEnvironment.get("PATH"))));
        } catch (IOException e) {
            throw new AgentNotStarted("Could not start '%s' (%s). Is Claude Code installed? Set gleaner.runner.claude-code.command to its full path."
                    .formatted(claude.command().get(0), e.getMessage()));
        }
        AtomicReference<JsonNode> result = new AtomicReference<>();
        Deque<String> lastErrors = new ArrayDeque<>();
        Thread output = pump(process.getInputStream(), line -> {
            transcript.agentOutput(line);
            JsonNode node = resultLine(line);
            if (node != null) {
                result.set(node);
            }
        });
        Thread errors = pump(process.getErrorStream(), line -> {
            transcript.agentError(line);
            synchronized (lastErrors) {
                lastErrors.addLast(line);
                if (lastErrors.size() > 5) {
                    lastErrors.removeFirst();
                }
            }
        });
        try (OutputStream stdin = process.getOutputStream()) {
            stdin.write(job.prompt().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            // The process ended (or was killed) before it read the whole prompt; its exit code tells the rest.
        }
        int exitCode;
        try {
            exitCode = process.waitFor();
            // The streams end when the process does; the limit only guards against a stray grandchild holding them open.
            output.join(5000);
            errors.join(5000);
        } catch (InterruptedException e) {
            ProcessTree.kill(process, properties.killGrace());
            throw e;
        }
        transcript.event("agent_exit", details("exit", exitCode));
        context.checkNotStopped();
        synchronized (lastErrors) {
            return new AgentOutcome(exitCode, result.get(), String.join(" | ", lastErrors), claude.maxTurns());
        }
    }

    /** Claude Code ends its output with one {@code {"type":"result",...}} object; returns it, or null for any other line. */
    private static JsonNode resultLine(String line) {
        if (!line.startsWith("{") || !line.contains("\"result\"")) {
            return null;
        }
        try {
            JsonNode node = MAPPER.readTree(line);
            return "result".equals(node.path("type").asString("")) ? node : null;
        } catch (JacksonException e) {
            return null;
        }
    }

    /** The {@code claude} program could not be started at all, for example because it is not installed. */
    private static final class AgentNotStarted extends IOException {

        AgentNotStarted(String message) {
            super(message);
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

    /**
     * How the agent's process ended.
     *
     * @param result the final {@code result} object Claude Code printed, or null when there was none
     */
    private record AgentOutcome(int exitCode, JsonNode result, String lastErrors, int maxTurns) {

        boolean ok() {
            return exitCode == 0 && result != null && !result.path("is_error").asBoolean(false);
        }

        String answer() {
            return result == null ? "" : result.path("result").asString("");
        }

        String turnsNote() {
            int turns = result == null ? 0 : result.path("num_turns").asInt(0);
            return turns > 0 ? " in " + turns + " turn(s)" : "";
        }

        /** Tool calls the permission rules refused; worth knowing when tuning the allowed-tools list. */
        String denialNote() {
            int denials = result == null ? 0 : result.path("permission_denials").size();
            return denials > 0
                    ? " %d tool call(s) were refused by the permission rules (see the transcript).".formatted(denials)
                    : "";
        }

        String failure() {
            if (result == null) {
                String detail = lastErrors.isBlank() ? "it printed no result" : shorten(lastErrors);
                return exitCode == 0
                        ? "Claude Code ended without a result (" + detail + ")."
                        : "Claude Code exited with code %d: %s.".formatted(exitCode, detail);
            }
            String subtype = result.path("subtype").asString("");
            String detail = answer().isBlank() ? subtype : shorten(answer());
            if (subtype.contains("max_turns")) {
                detail = "it reached the limit of %d turns (gleaner.runner.claude-code.max-turns)".formatted(maxTurns);
            }
            return exitCode == 0
                    ? "Claude Code reported an error: %s.".formatted(detail)
                    : "Claude Code exited with code %d: %s.".formatted(exitCode, detail);
        }

        private static String shorten(String text) {
            // One line without a final full stop, because the caller's sentence adds its own.
            String oneLine = text.strip().replaceAll("\\s+", " ").replaceAll("\\.+$", "");
            return oneLine.length() > 300 ? oneLine.substring(0, 300) + "…" : oneLine;
        }
    }

    // ---------------------------------------------------------------- git and gh, run by the runner itself

    /** What a git or gh command printed (standard output and error together) and how it ended. */
    private record ToolOutput(int exitCode, String text) {

        boolean ok() {
            return exitCode == 0;
        }

        String lastLine() {
            return text.lines().map(String::strip).filter(l -> !l.isEmpty()).reduce((a, b) -> b).orElse("exit code " + exitCode);
        }
    }

    /** A git or gh step that had to work and did not. The message is written for the owner. */
    private static final class StepFailed extends Exception {

        StepFailed(String message) {
            super(message);
        }
    }

    private ToolOutput git(RunContext context, Transcript transcript, Path folder, String... arguments) throws Exception {
        List<String> command = new ArrayList<>(properties.gitCommand());
        command.addAll(Arrays.asList(arguments));
        try {
            return tool(context, transcript, folder, command);
        } catch (IOException e) {
            throw new StepFailed("Could not run '%s' (%s). Is git installed?".formatted(properties.gitCommand().get(0), e.getMessage()));
        }
    }

    private ToolOutput mustGit(RunContext context, Transcript transcript, Path folder, String... arguments) throws Exception {
        ToolOutput output = git(context, transcript, folder, arguments);
        if (!output.ok()) {
            String step = Stream.of(arguments).filter(a -> !a.startsWith("-") && !a.contains("=")).limit(2)
                    .reduce((a, b) -> a + " " + b).orElse("");
            throw new StepFailed("`git %s` failed: %s.".formatted(step, output.lastLine()));
        }
        return output;
    }

    /**
     * Runs one git or gh command and waits for it. These are the runner's own steps, not the
     * agent's, so they keep the daemon's environment (git needs the owner's SSH agent or
     * credential helper to fetch and push). Prompts are switched off: nobody is there to answer.
     *
     * @throws IOException when the program cannot be started, for example because it is not installed
     */
    private ToolOutput tool(RunContext context, Transcript transcript, Path folder, List<String> command) throws Exception {
        Path captured = Files.createTempFile("gleaner-tool-", ".log");
        try {
            ProcessBuilder builder = new ProcessBuilder(Programs.launchable(command, daemonEnvironment.get("PATH")))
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
                transcript.event("tool", details("command", command, "folder", folder.toString(), "timed_out", true));
                throw new StepFailed("`%s` did not finish within %d s.".formatted(
                        String.join(" ", command.subList(0, Math.min(3, command.size()))), properties.toolTimeout().toSeconds()));
            }
            String text = new String(Files.readAllBytes(captured), StandardCharsets.UTF_8).strip();
            transcript.event("tool", details("command", command, "folder", folder.toString(), "exit", process.exitValue(),
                    "output", text.length() > OUTPUT_IN_TRANSCRIPT ? text.substring(0, OUTPUT_IN_TRANSCRIPT) + "…" : text));
            context.checkNotStopped();
            return new ToolOutput(process.exitValue(), text);
        } finally {
            Files.deleteIfExists(captured);
        }
    }

    // ---------------------------------------------------------------- small helpers

    /** Turns {@code ~/x} into {@code /home/you/x}; Java does not do this by itself. */
    private static Path expandHome(String path) {
        if (path.equals("~") || path.startsWith("~/") || path.startsWith("~\\")) {
            return Path.of(System.getProperty("user.home"), path.substring(1));
        }
        return Path.of(path);
    }

    private static void deleteRecursively(Path folder) {
        if (!Files.exists(folder)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(folder)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    // left behind; it is an empty scratch folder at worst
                }
            });
        } catch (IOException e) {
            // same
        }
    }

    private static String join(String summary, List<String> notes) {
        return notes.isEmpty() ? summary : summary + " " + String.join(" ", notes);
    }

    /** Builds an ordered map from alternating names and values, for transcript lines. */
    private static Map<String, Object> details(Object... namesAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            map.put((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        return map;
    }
}
