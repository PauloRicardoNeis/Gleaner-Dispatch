package com.gleanerdispatch.runner.executors;

import static com.gleanerdispatch.runner.executors.Transcript.details;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import com.gleanerdispatch.backlog.Delivery;
import com.gleanerdispatch.backlog.TaskKind;
import com.gleanerdispatch.runner.HostOs;
import com.gleanerdispatch.runner.Programs;
import com.gleanerdispatch.runner.RunContext;
import com.gleanerdispatch.runner.RunJob;
import com.gleanerdispatch.runner.RunResult;
import com.gleanerdispatch.runner.RunStoppedException;
import com.gleanerdispatch.runner.RunnerProperties;
import com.gleanerdispatch.runner.executors.RunnerTools.StepFailed;

/**
 * Everything about running a task with a headless CLI agent on this computer that does not
 * depend on which agent it is. docs/runner.md explains the whole thing; this is the short version.
 *
 * <p><b>Code tasks</b> (delivery branch, commit or pull_request):
 * <ol>
 * <li>Make a fresh git worktree of the task's repository in {@code <data-dir>/worktrees/run-<id>},
 * on a new branch cut from the base branch. The owner's own checkout is never touched: the
 * only commands run there are a fetch and {@code git worktree add/remove}.</li>
 * <li>Run the agent in that folder, the prompt on its standard input. Everything it prints
 * goes to the transcript.</li>
 * <li>Commit whatever the agent left uncommitted. No commits at all means the run failed.</li>
 * <li>Deliver: leave the branch (branch, commit), or push it and open a <i>draft</i> pull
 * request with {@code gh} (pull_request). Nothing is ever pushed to the base branch.</li>
 * <li>Remove the worktree folder (the branch stays). After a failure the folder is kept so
 * the owner can look at it, and the run's message says where it is.</li>
 * </ol>
 *
 * <p><b>Chat tasks</b> (delivery file): run the agent in an empty scratch folder, and write
 * its final answer to {@code <data-dir>/outbox/<task-id>-run-<id>.md}.
 *
 * <p>The agent's process gets a short list of environment variables instead of the daemon's
 * whole environment. What the settings put on its command line is checked against the agent's
 * rule of forbidden arguments, once at startup and again for every run.
 *
 * <p>A subclass supplies only what is particular to its agent: its name, the settings it is
 * started from, that rule, and an {@link AgentSession} that holds the command line and reads
 * the agent's output. Keeping a code task inside its worktree and a chat task read-only is the
 * job of that command line.
 */
abstract class CliAgentExecutor implements AgentExecutor {

    private final RunnerProperties properties;
    private final Map<String, String> daemonEnvironment;

    /**
     * @param daemonEnvironment the daemon's own environment variables, which the agent gets a chosen few of
     */
    protected CliAgentExecutor(RunnerProperties properties, Map<String, String> daemonEnvironment) {
        this.properties = properties;
        this.daemonEnvironment = HostOs.current().environment(daemonEnvironment);
    }

    /** The agent's name as the owner knows it, for messages: "Claude Code". */
    protected abstract String agentName();

    /** The agent's block of settings, for messages: "gleaner.runner.claude-code". */
    protected abstract String settingsBlock();

    /**
     * The environment variables this agent needs besides the ones every agent gets
     * ({@code gleaner.runner.env-passthrough}), such as where it keeps its sign-in.
     */
    protected abstract List<String> ownEnvPassthrough();

    /**
     * The agent's own rule about what the settings must never put on its command line.
     *
     * @param arguments arguments that come from the settings
     * @return the first argument that is not allowed, as it should be quoted to the owner; null when all are fine
     */
    protected abstract String forbiddenArgument(List<String> arguments);

    /** Why {@link #forbiddenArgument} refuses what it refuses, as the end of a sentence: "agents never run with ...". */
    protected abstract String forbiddenBecause();

    /**
     * The command line of a task without a model, as the settings make it. Only built, never
     * run: see {@link #checkSettings}.
     */
    protected abstract List<String> commandFromSettings(AgentMode mode);

    /**
     * Prepares one start of the agent.
     *
     * @param model the executor's model, or null for the agent's default
     * @param mode  what the run is for: a chat task must not be able to change anything, an asset task
     *              may write only in its own folder
     */
    protected abstract AgentSession openSession(String model, AgentMode mode) throws IOException;

    /**
     * Fail at startup, not at 3 AM: builds the command line of every kind of task once, so a setting that {@link #refuseForbidden} does not allow stops the app from
     * starting. A subclass calls this at the end of its constructor.
     */
    protected final void checkSettings() {
        for (AgentMode mode : AgentMode.values()) {
            commandFromSettings(mode);
        }
    }

    /**
     * Applies the agent's {@link #forbiddenArgument} rule. Every command line a subclass
     * builds passes the arguments that came from the settings through here.
     *
     * @throws IllegalStateException when one of them is not allowed
     */
    protected final void refuseForbidden(List<String> arguments) {
        String forbidden = forbiddenArgument(arguments);
        if (forbidden != null) {
            throw new IllegalStateException("%s must not use '%s': %s.".formatted(settingsBlock(), forbidden, forbiddenBecause()));
        }
    }

    @Override
    public RunResult execute(RunJob job, RunContext context) throws Exception {
        if (job.delivery() == Delivery.CLOUD_AGENT) {
            return RunResult.failed("Delivery 'cloud_agent' is not supported yet: the %s executor only runs on this computer."
                    .formatted(agentName()));
        }
        try (Transcript transcript = Transcript.open(job.paths().transcript())) {
            transcript.event("run", details(
                    "run", job.runId(), "task", job.taskId(), "executor", job.executorId(),
                    "delivery", job.delivery().name().toLowerCase(Locale.ROOT), "prompt", job.prompt()));
            RunnerTools tools = new RunnerTools(properties, daemonEnvironment.get("PATH"), context, transcript);
            try {
                RunResult result;
                if (job.kind() == TaskKind.ASSET) {
                    result = runAssetTask(job, context, transcript);
                } else if (job.delivery() == Delivery.FILE) {
                    result = runChatTask(job, context, transcript);
                } else {
                    result = runCodeTask(job, context, transcript, tools);
                }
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

    private RunResult runCodeTask(RunJob job, RunContext context, Transcript transcript, RunnerTools tools) throws Exception {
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
            if (!tools.git(repo, "rev-parse", "--git-dir").ok()) {
                return RunResult.failed(repo + " is not a git repository.");
            }
            hasOrigin = tools.git(repo, "remote").text().lines().anyMatch("origin"::equals);
            if (hasOrigin && !tools.git(repo, "fetch", "origin").ok()) {
                notes.add("Could not fetch from origin, so the work started from the local copy.");
            }
            startPoint = startPoint(job, tools, repo, hasOrigin);
            if (startPoint == null) {
                return RunResult.failed("Base branch '" + base + "' was not found in " + repo + ".");
            }
            Files.createDirectories(worktree.getParent());
            tools.mustGit(repo, "worktree", "add", "--no-track", "-b", branch, worktree.toString(), startPoint);
        } catch (StepFailed e) {
            return RunResult.failed(e.getMessage());
        }

        // From here on a worktree and a branch exist. On failure both are kept and the message says where.
        String kept = " The worktree is kept at %s (branch %s) for inspection.".formatted(worktree, branch);
        try {
            String baseCommit = tools.mustGit(worktree, "rev-parse", "HEAD").text();
            AgentOutcome agent;
            try {
                agent = runAgent(job, context, transcript, worktree, AgentMode.CODE);
            } catch (AgentNotStarted e) {
                // The agent never ran, so there is nothing to inspect: tidy the worktree and branch away.
                tools.git(repo, "worktree", "remove", "--force", worktree.toString());
                tools.git(repo, "branch", "-D", branch);
                return RunResult.failed(e.getMessage());
            }
            if (!agent.ok()) {
                return RunResult.failed(agent.failure() + kept, branch, agent.exitCode());
            }

            String currentBranch = tools.mustGit(worktree, "rev-parse", "--abbrev-ref", "HEAD").text();
            if (!branch.equals(currentBranch)) {
                return RunResult.failed("The agent left the worktree on '%s' instead of '%s'; nothing was delivered.%s"
                        .formatted(currentBranch, branch, kept), branch, agent.exitCode());
            }
            if (!tools.mustGit(worktree, "status", "--porcelain").text().isEmpty()) {
                commitLeftovers(job, tools, worktree);
            }
            int commits = Integer.parseInt(tools.mustGit(worktree, "rev-list", "--count", baseCommit + "..HEAD").text());
            if (commits == 0) {
                // Nothing to look at, so the empty worktree and branch are tidied away.
                tools.git(repo, "worktree", "remove", "--force", worktree.toString());
                tools.git(repo, "branch", "-D", branch);
                return RunResult.failed("The agent made no changes, so there is nothing to deliver." + agent.warning(),
                        null, agent.exitCode());
            }

            String link = branch;
            String summary = "%s finished%s. %d commit(s) on branch %s, cut from %s."
                    .formatted(agentName(), agent.effort(), commits, branch, startPoint);
            if (job.delivery() == Delivery.PULL_REQUEST) {
                String pullRequest = openDraftPullRequest(job, tools, worktree, hasOrigin, notes);
                if (pullRequest != null) {
                    link = pullRequest;
                    summary += " Draft pull request: " + pullRequest;
                }
            }
            if (!tools.git(repo, "worktree", "remove", "--force", worktree.toString()).ok()) {
                notes.add("The worktree folder " + worktree + " could not be removed.");
            }
            return RunResult.succeeded(join(summary + agent.warning(), notes), link, branch, agent.exitCode());
        } catch (StepFailed | IOException e) {
            return RunResult.failed(e.getMessage() + kept, branch, null);
        }
    }

    /**
     * Where the new branch starts. For a pull request that is {@code origin/<base>} when it
     * exists, so the request contains only the agent's commits. Otherwise the local base
     * branch, which may hold work the owner has not pushed yet.
     */
    private static String startPoint(RunJob job, RunnerTools tools, Path repo, boolean hasOrigin) throws Exception {
        String base = job.baseBranch();
        boolean local = tools.git(repo, "rev-parse", "--verify", "--quiet", "refs/heads/" + base + "^{commit}").ok();
        boolean remote = hasOrigin
                && tools.git(repo, "rev-parse", "--verify", "--quiet", "refs/remotes/origin/" + base + "^{commit}").ok();
        if (remote && (job.delivery() == Delivery.PULL_REQUEST || !local)) {
            return "origin/" + base;
        }
        return local ? base : null;
    }

    /** Commits what the agent changed but did not commit itself. */
    private void commitLeftovers(RunJob job, RunnerTools tools, Path worktree) throws Exception {
        tools.mustGit(worktree, "add", "-A");
        List<String> commit = new ArrayList<>();
        if (!tools.git(worktree, "config", "user.email").ok()) {
            // No git identity on this computer; a commit would fail without one.
            commit.addAll(List.of("-c", "user.name=Gleaner Dispatch", "-c", "user.email=gleaner-dispatch@localhost"));
        }
        // Signing may ask for a passphrase, and nobody is there to type it. This is a review branch.
        commit.addAll(List.of("-c", "commit.gpgsign=false", "commit", "-m", "Gleaner: " + job.taskTitle(), "-m",
                "Task %s, run %d, done by %s through Gleaner Dispatch.\nThe agent left these changes uncommitted; the runner committed them."
                        .formatted(job.taskId(), job.runId(), agentName())));
        tools.mustGit(worktree, commit.toArray(String[]::new));
    }

    /**
     * Pushes the run's branch (only that branch) and opens a draft pull request. When a step
     * cannot be done the work stays on the branch and a note says what is missing.
     *
     * @return the pull request's URL, or null when none was opened
     */
    private String openDraftPullRequest(RunJob job, RunnerTools tools, Path worktree, boolean hasOrigin, List<String> notes)
            throws Exception {
        String branch = job.branch();
        if (!hasOrigin) {
            notes.add("The repository has no 'origin' remote, so no pull request was opened; the work is on the local branch.");
            return null;
        }
        RunnerTools.Output push = tools.git(worktree, "push", "origin", "refs/heads/" + branch + ":refs/heads/" + branch);
        if (!push.ok()) {
            notes.add("Pushing to origin failed (" + push.lastLine() + "), so no pull request was opened; the work is on the local branch.");
            return null;
        }
        RunnerTools.Output pullRequest;
        try {
            pullRequest = tools.gh(worktree, "pr", "create", "--draft", "--base", job.baseBranch(), "--head", branch,
                    "--title", job.taskTitle(), "--body", pullRequestBody(job));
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

    private String pullRequestBody(RunJob job) {
        return """
                Draft opened by Gleaner Dispatch: this work was done by %s from leftover quota. \
                Review it before merging; nothing merges by itself.

                Task `%s`, run %d.

                Prompt:

                %s
                """.formatted(agentName(), job.taskId(), job.runId(), job.prompt().strip().indent(4).stripTrailing());
    }

    // ---------------------------------------------------------------- chat tasks

    private RunResult runChatTask(RunJob job, RunContext context, Transcript transcript) throws Exception {
        Path scratch = job.paths().scratch();
        Path outboxFile = job.paths().outboxFile();
        Files.createDirectories(scratch);
        try {
            AgentOutcome agent;
            try {
                agent = runAgent(job, context, transcript, scratch, AgentMode.CHAT);
            } catch (AgentNotStarted e) {
                return RunResult.failed(e.getMessage());
            }
            if (!agent.ok()) {
                return RunResult.failed(agent.failure(), null, agent.exitCode());
            }
            String answer = agent.answer();
            if (answer.isBlank()) {
                return RunResult.failed(agentName() + " gave no final answer." + agent.warning(), null, agent.exitCode());
            }
            Files.createDirectories(outboxFile.getParent());
            Files.writeString(outboxFile, answer.strip() + "\n", StandardCharsets.UTF_8);
            return RunResult.succeeded("%s finished%s. The answer is in %s.%s"
                    .formatted(agentName(), agent.effort(), outboxFile, agent.warning()), outboxFile.toString(), null,
                    agent.exitCode());
        } finally {
            deleteRecursively(scratch);
        }
    }

    // ---------------------------------------------------------------- asset tasks

    /** An asset run that leaves more than this many files, or more bytes than this, is not delivered. */
    static final int ASSET_MAX_FILES = 200;
    static final long ASSET_MAX_BYTES = 500L * 1024 * 1024;

    /**
     * Runs the agent in an empty scratch folder where it may write, then moves the files it left
     * there to {@code outbox/<task>-run-<id>/}. Its final message, if any, goes next to that
     * folder as {@code <task>-run-<id>.md}. Links are never followed or delivered: one could point
     * at a file anywhere on this computer. When the files cannot be delivered, the scratch folder
     * is kept so nothing the agent made is lost.
     */
    private RunResult runAssetTask(RunJob job, RunContext context, Transcript transcript) throws Exception {
        Path scratch = job.paths().scratch();
        Path note = job.paths().outboxFile();
        Path folder = assetFolder(note);
        if (Files.exists(scratch) && !isEmptyFolder(scratch)) {
            return RunResult.failed("The scratch folder " + scratch + " is not empty; remove it and try again.");
        }
        Files.createDirectories(scratch);
        boolean keepScratch = false;
        try {
            AgentOutcome agent;
            try {
                agent = runAgent(job, context, transcript, scratch, AgentMode.ASSET);
            } catch (AgentNotStarted e) {
                return RunResult.failed(e.getMessage());
            }
            if (!agent.ok()) {
                keepScratch = !isEmptyFolder(scratch);
                return RunResult.failed(agent.failure() + (keepScratch ? " What it made is kept in " + scratch + "." : ""),
                        null, agent.exitCode());
            }
            AssetFiles found = AssetFiles.list(scratch);
            if (found.files().isEmpty()) {
                return RunResult.failed(agentName() + " made no files, so there is nothing to deliver."
                        + found.skippedNote() + agent.warning(), null, agent.exitCode());
            }
            if (found.files().size() > ASSET_MAX_FILES || found.bytes() > ASSET_MAX_BYTES) {
                keepScratch = true;
                return RunResult.failed("%s made %d file(s), %d bytes in all, more than an asset run may deliver (%d files, %d bytes). They are kept in %s."
                        .formatted(agentName(), found.files().size(), found.bytes(), ASSET_MAX_FILES, ASSET_MAX_BYTES, scratch),
                        null, agent.exitCode());
            }
            if (Files.exists(folder)) {
                keepScratch = true;
                return RunResult.failed("The outbox folder " + folder + " already exists; the files are kept in " + scratch + ".",
                        null, agent.exitCode());
            }
            Files.createDirectories(folder.getParent());
            Path staging = Files.createTempDirectory(folder.getParent(), ".incoming-");
            try {
                for (Path file : found.files()) {
                    Path target = staging.resolve(scratch.relativize(file).toString());
                    Files.createDirectories(target.getParent());
                    Files.copy(file, target, java.nio.file.LinkOption.NOFOLLOW_LINKS);
                }
                // The folder appears whole or not at all.
                Files.move(staging, folder, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                deleteRecursively(staging);
                keepScratch = true;
                throw e;
            }
            String answer = agent.answer() == null ? "" : agent.answer().strip();
            if (!answer.isEmpty()) {
                Files.writeString(note, answer + "\n", StandardCharsets.UTF_8);
            }
            transcript.event("delivered", details("folder", folder.toString(), "files",
                    found.files().stream().map(f -> scratch.relativize(f).toString().replace('\\', '/')).toList()));
            return RunResult.succeeded("%s finished%s. %d file(s) in %s.%s%s".formatted(agentName(), agent.effort(),
                    found.files().size(), folder, found.skippedNote(), agent.warning()), folder.toString(), null,
                    agent.exitCode());
        } finally {
            if (!keepScratch) {
                deleteRecursively(scratch);
            }
        }
    }

    /** {@code outbox/<task>-run-<id>.md} becomes {@code outbox/<task>-run-<id>}. */
    static Path assetFolder(Path outboxFile) {
        String name = outboxFile.getFileName().toString();
        return outboxFile.resolveSibling(name.endsWith(".md") ? name.substring(0, name.length() - 3) : name + "-files");
    }

    private static boolean isEmptyFolder(Path folder) throws IOException {
        try (Stream<Path> entries = Files.list(folder)) {
            return entries.findAny().isEmpty();
        }
    }

    /**
     * The regular files an asset run left, in a stable order, and what was left out: links
     * (never followed) and anything else that is not a plain file.
     */
    record AssetFiles(List<Path> files, long bytes, List<String> skipped) {

        static AssetFiles list(Path folder) throws IOException {
            List<Path> files = new ArrayList<>();
            List<String> skipped = new ArrayList<>();
            long bytes = 0;
            try (Stream<Path> walk = Files.walk(folder)) { // does not follow links
                for (Path path : walk.sorted().toList()) {
                    if (path.equals(folder) || Files.isDirectory(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                        continue;
                    }
                    if (Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                        files.add(path);
                        bytes += Files.size(path);
                    } else {
                        skipped.add(folder.relativize(path).toString().replace('\\', '/'));
                    }
                }
            }
            return new AssetFiles(List.copyOf(files), bytes, List.copyOf(skipped));
        }

        String skippedNote() {
            return skipped.isEmpty() ? "" : " Left out (links and other special files are never delivered): "
                    + String.join(", ", skipped) + ".";
        }
    }

    // ---------------------------------------------------------------- the agent's process

    /**
     * Runs the agent once in {@code folder} and waits for it. Every element of the command is
     * one argument handed straight to the operating system; no shell is involved, so nothing in
     * the settings or the task can be read as shell syntax ({@link Programs} keeps that true on
     * Windows).
     *
     * @throws AgentNotStarted when anything goes wrong before the agent's process runs
     */
    private AgentOutcome runAgent(RunJob job, RunContext context, Transcript transcript, Path folder, AgentMode mode)
            throws AgentNotStarted, InterruptedException {
        AgentSession opened;
        try {
            opened = openSession(job.model(), mode);
        } catch (IOException | IllegalStateException e) {
            throw new AgentNotStarted("Could not prepare the %s run: %s".formatted(agentName(), e.getMessage()));
        }
        try (AgentSession session = opened) {
            List<String> command = session.command();
            ProcessBuilder builder = new ProcessBuilder().directory(folder.toFile());
            Map<String, String> environment = builder.environment();
            environment.clear();
            for (String name : Stream.concat(properties.envPassthrough().stream(), ownEnvPassthrough().stream()).toList()) {
                String value = daemonEnvironment.get(name);
                if (value != null) {
                    environment.put(name, value);
                }
            }
            transcript.event("agent_start", details("command", command, "folder", folder.toString(),
                    "environment", List.copyOf(environment.keySet())));

            AgentProcess.Exit exit;
            try {
                builder.command(Programs.launchable(command, daemonEnvironment.get("PATH")));
                exit = AgentProcess.run(builder, job.prompt(), context, transcript, session::onOutput, properties.killGrace());
            } catch (IOException e) {
                throw new AgentNotStarted("Could not start '%s' (%s). Is %s installed? Set %s.command to its full path."
                        .formatted(command.get(0), e.getMessage(), agentName(), settingsBlock()));
            }
            transcript.event("agent_exit", details("exit", exit.code()));
            context.checkNotStopped();
            return session.outcome(exit.code(), exit.lastErrors());
        }
    }

    /** The agent's process never ran, for example because the program is not installed. There is nothing to inspect. */
    private static final class AgentNotStarted extends IOException {

        AgentNotStarted(String message) {
            super(message);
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
}
