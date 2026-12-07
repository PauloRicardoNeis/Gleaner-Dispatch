package com.gleanerdispatch.runner.executors;

import static com.gleanerdispatch.runner.RunnerFixtures.git;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.gleanerdispatch.backlog.Delivery;
import com.gleanerdispatch.backlog.ExecutorType;
import com.gleanerdispatch.backlog.TaskKind;
import com.gleanerdispatch.runner.RunContext;
import com.gleanerdispatch.runner.RunJob;
import com.gleanerdispatch.runner.RunPaths;
import com.gleanerdispatch.runner.RunResult;
import com.gleanerdispatch.runner.RunStatus;
import com.gleanerdispatch.runner.RunnerFixtures;
import com.gleanerdispatch.runner.RunnerProperties;
import com.gleanerdispatch.runner.fake.FileOddities;

import tools.jackson.databind.ObjectMapper;

/**
 * The Claude Code executor against a fake {@code claude} program and a throw-away git
 * repository. Each test gets its own folder with a repository ("the owner's checkout") and a
 * data folder.
 */
class ClaudeCodeExecutorTest {

    /** A prompt full of things a shell would trip over. It must arrive exactly like this. */
    private static final String PROMPT = """
            --not-a-flag: add "tests" for the billing module; $(touch should-not-exist) `whoami`
            Do not change production code & keep it small.
            """;
    private static final String BRANCH = "gleaner/my-task-1";

    /** No time limit and no cancel: these tests are about the executor, not about stopping. */
    private static final RunContext CONTEXT = new RunContext() {

        @Override
        public Process start(ProcessBuilder builder) throws IOException {
            return builder.start();
        }

        @Override
        public RunStatus stopReason() {
            return null;
        }
    };

    private Path dir;
    private Path repo;
    private List<String> claude;
    private RunPaths paths;

    @BeforeEach
    void setUp() {
        dir = RunnerFixtures.tempDir("executor-");
        repo = RunnerFixtures.newRepo(dir);
        claude = RunnerFixtures.fakeClaude();
        Path data = dir.resolve("data");
        paths = new RunPaths(data.resolve("worktrees/run-1"), data.resolve("scratch/run-1"),
                data.resolve("transcripts/run-1.jsonl"), data.resolve("outbox/my-task-run-1.md"));
    }

    @Test
    void aCodeTaskEndsAsOneCommitOnANewBranchAndTheOwnersCheckoutIsUntouched() throws Exception {
        // The owner is in the middle of something: an edited file and a new file, both uncommitted.
        Files.writeString(repo.resolve("README.md"), "# My app\nhalf-finished sentence\n");
        Files.writeString(repo.resolve("notes.txt"), "private notes\n");
        String mainBefore = git(repo, "rev-parse", "main");
        String statusBefore = git(repo, "status", "--porcelain");

        RunResult result = executor().execute(codeJob(Delivery.BRANCH, PROMPT), CONTEXT);

        assertThat(result.status()).as(result.message()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(result.branch()).isEqualTo(BRANCH);
        assertThat(result.resultLink()).isEqualTo(BRANCH);
        assertThat(result.exitCode()).isZero();
        assertThat(result.message()).contains("1 commit(s) on branch " + BRANCH).contains("in 3 turn(s)");

        // The work is one commit on the new branch, and the prompt arrived exactly as written.
        assertThat(git(repo, "log", "--format=%s", "main.." + BRANCH)).isEqualTo("Gleaner: Write billing tests");
        assertThat(git(repo, "show", BRANCH + ":gleaner-fake.txt")).isEqualTo(PROMPT.strip());
        assertThat(git(repo, "show", "--name-only", "--format=", BRANCH)).isEqualTo("gleaner-fake.txt");

        // The owner's checkout: same branch, same commit, same uncommitted changes, nothing new.
        assertThat(git(repo, "rev-parse", "--abbrev-ref", "HEAD")).isEqualTo("main");
        assertThat(git(repo, "rev-parse", "main")).isEqualTo(mainBefore);
        assertThat(git(repo, "status", "--porcelain")).isEqualTo(statusBefore);
        assertThat(repo.resolve("README.md")).hasContent("# My app\nhalf-finished sentence\n");
        assertThat(repo.resolve("gleaner-fake.txt")).doesNotExist();
        assertThat(repo.resolve("should-not-exist")).doesNotExist();

        // The worktree folder is gone, the branch stays.
        assertThat(paths.worktree()).doesNotExist();
        assertThat(git(repo, "worktree", "list").lines()).hasSize(1);

        // The transcript is valid JSON lines and records the command, the agent's output and the git steps.
        List<String> transcript = Files.readAllLines(paths.transcript());
        ObjectMapper mapper = new ObjectMapper();
        assertThat(transcript).isNotEmpty().allSatisfy(line -> assertThat(mapper.readTree(line).isObject()).isTrue());
        String text = String.join("\n", transcript);
        assertThat(text).contains("\"event\":\"agent_start\"").contains("\"event\":\"tool\"")
                .contains("\"type\":\"result\"").contains("\"event\":\"finished\"");

        // What the fake claude saw: the documented flags, and only the environment variables on the list.
        String init = transcript.stream().filter(l -> l.contains("fake_args")).findFirst().orElseThrow();
        assertThat(mapper.readTree(init).path("fake_args").asString()).isEqualTo(
                "-p --output-format stream-json --verbose --permission-mode acceptEdits --allowedTools "
                        + "Read,Edit,Write,Glob,Grep,Bash(git status *),Bash(git diff *),Bash(git log *),"
                        + "Bash(git add *),Bash(git commit *) --max-turns 40 --model test-model");
        String environment = mapper.readTree(init).path("fake_env").asString();
        assertThat(environment.split(" ")).contains("PATH", "HOME").doesNotContain("GLEANER_TEST_SECRET", "ANTHROPIC_API_KEY");
        assertThat(text).doesNotContain("dangerously").doesNotContain("do-not-leak");
    }

    @Test
    void commitsMadeByTheAgentItselfAreKeptAsTheyAre() throws Exception {
        RunResult result = executor().execute(codeJob(Delivery.COMMIT, "FAKE_COMMIT please"), CONTEXT);

        assertThat(result.status()).as(result.message()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(git(repo, "log", "--format=%s", "main.." + BRANCH)).isEqualTo("Agent's own commit");
    }

    @Test
    void anAgentThatChangesNothingFailsTheRun() throws Exception {
        RunResult result = executor().execute(codeJob(Delivery.BRANCH, "FAKE_NOCHANGE"), CONTEXT);

        assertThat(result.status()).isEqualTo(RunStatus.FAILED);
        assertThat(result.message()).containsIgnoringCase("agent made no changes");
        assertThat(result.branch()).isNull();
        // Nothing worth keeping: no worktree, no empty branch.
        assertThat(paths.worktree()).doesNotExist();
        assertThat(git(repo, "branch", "--list", BRANCH)).isEmpty();
    }

    @Test
    void aFailingAgentFailsTheRunAndTheWorktreeIsKeptForInspection() throws Exception {
        RunResult result = executor().execute(codeJob(Delivery.BRANCH, "FAKE_FAIL"), CONTEXT);

        assertThat(result.status()).isEqualTo(RunStatus.FAILED);
        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.message())
                .contains("exited with code 1")
                .contains("The fake agent failed on purpose")
                .contains("kept at " + paths.worktree());
        assertThat(result.branch()).isEqualTo(BRANCH);
        assertThat(paths.worktree()).isDirectory();
        assertThat(Files.readString(paths.transcript())).contains("{\"type\":\"stderr\",\"text\":\"fake claude: something broke\"}")
                .contains("\"event\":\"agent_exit\"");
    }

    @Test
    void aPullRequestTaskPushesOnlyItsBranchAndOpensADraft() throws Exception {
        Path origin = addOrigin();
        String originMain = git(origin, "rev-parse", "main");
        Path ghArguments = dir.resolve("gh.args");

        RunResult result = executor(RunnerFixtures.fakeGh(ghArguments), List.of())
                .execute(codeJob(Delivery.PULL_REQUEST, PROMPT), CONTEXT);

        assertThat(result.status()).as(result.message()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(result.resultLink()).isEqualTo("https://github.com/example/my-app/pull/7");
        assertThat(result.branch()).isEqualTo(BRANCH);
        assertThat(git(origin, "log", "--format=%s", "main.." + BRANCH)).isEqualTo("Gleaner: Write billing tests");
        assertThat(git(origin, "rev-parse", "main")).isEqualTo(originMain);
        // Each argument arrived as one piece, and the prompt in the body exactly as written, quotes and all.
        assertThat(Files.readString(ghArguments))
                .startsWith(String.join("\n", "pr", "create", "--draft", "--base", "main", "--head", BRANCH,
                        "--title", "Write billing tests", "--body", "Draft opened by Gleaner Dispatch"))
                .contains("    " + PROMPT.lines().findFirst().orElseThrow() + "\n")
                .endsWith("    Do not change production code & keep it small.\n\n");
        assertThat(paths.worktree()).doesNotExist();
    }

    @Test
    void withoutGhThePushedBranchIsLeftAndTheOutcomeSaysSo() throws Exception {
        Path origin = addOrigin();

        RunResult result = executor().execute(codeJob(Delivery.PULL_REQUEST, PROMPT), CONTEXT);

        assertThat(result.status()).as(result.message()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(result.resultLink()).isEqualTo(BRANCH);
        assertThat(result.message()).contains("could not be started").contains("so no pull request was opened");
        assertThat(git(origin, "rev-parse", "--verify", BRANCH)).isNotEmpty();
    }

    @Test
    void withoutARemoteAPullRequestTaskLeavesALocalBranch() throws Exception {
        RunResult result = executor().execute(codeJob(Delivery.PULL_REQUEST, PROMPT), CONTEXT);

        assertThat(result.status()).as(result.message()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(result.resultLink()).isEqualTo(BRANCH);
        assertThat(result.message()).contains("no 'origin' remote");
    }

    @Test
    void aChatTaskWritesTheAnswerToTheOutbox() throws Exception {
        RunJob job = new RunJob(1, "my-task", "Summarise the news", TaskKind.CHAT, PROMPT, null, null, Delivery.FILE,
                null, Duration.ofMinutes(5), "claude-code-local", ExecutorType.CLAUDE_CODE, null, paths);

        RunResult result = executor().execute(job, CONTEXT);

        assertThat(result.status()).as(result.message()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(result.resultLink()).isEqualTo(paths.outboxFile().toString());
        assertThat(result.branch()).isNull();
        assertThat(paths.outboxFile()).hasContent("The fake answer.\n");
        assertThat(paths.scratch()).doesNotExist();
        // Read-only: no edit tools exist for the agent, and anything not allowed is refused.
        assertThat(Files.readString(paths.transcript())).contains("--permission-mode dontAsk "
                + "--tools Read,Glob,Grep,WebSearch,WebFetch --allowedTools WebSearch,WebFetch --max-turns 40\"");
    }

    private RunJob assetJob(String prompt) {
        return new RunJob(1, "my-task", "Draw the chart", TaskKind.ASSET, prompt, null, null, Delivery.FILE,
                null, Duration.ofMinutes(5), "claude-code-local", ExecutorType.CLAUDE_CODE, null, paths);
    }

    @Test
    void anAssetTaskDeliversTheFilesItMadeToTheOutbox() throws Exception {
        RunResult result = executor().execute(assetJob("Make a chart. FAKE_ASSET"), CONTEXT);

        assertThat(result.status()).as(result.message()).isEqualTo(RunStatus.SUCCEEDED);
        Path folder = paths.outboxFile().resolveSibling("my-task-run-1");
        assertThat(result.resultLink()).isEqualTo(folder.toString());
        assertThat(result.message()).contains("3 file(s) in " + folder);
        assertThat(folder.resolve("report.md")).content().contains("Make a chart.");
        assertThat(folder.resolve("images").resolve("chart.svg")).exists();
        assertThat(folder.resolve("notas de ação.txt")).hasContent("ação\n");
        // The final message is kept next to the folder; the scratch folder is gone.
        assertThat(paths.outboxFile()).hasContent("The fake answer.\n");
        assertThat(paths.scratch()).doesNotExist();
        // It may write, but only in its own folder: file edits are allowed for ./** and nothing else.
        assertThat(Files.readString(paths.transcript())).contains("--permission-mode dontAsk "
                + "--tools Read,Write,Edit,Glob,Grep,WebSearch,WebFetch --allowedTools Edit(./**),WebSearch,WebFetch");
    }

    @Test
    void aLinkAnAssetRunLeavesIsNeverFollowedOrDelivered() throws Exception {
        RunResult result = executor().execute(assetJob("FAKE_LINK"), CONTEXT);

        // The fake agent linked a folder outside its own into it: a junction on Windows, a symbolic link elsewhere.
        Path secret = paths.scratch().resolveSibling("outside-secrets").resolve("secret.txt");
        assertThat(result.status()).as(result.message()).isEqualTo(RunStatus.SUCCEEDED);
        Path folder = paths.outboxFile().resolveSibling("my-task-run-1");
        assertThat(result.message()).contains("3 file(s)").contains("Left out").contains("linked-folder");
        assertThat(folder.resolve("linked-folder")).doesNotExist();
        assertThat(folder.resolve("secret-link.txt")).doesNotExist();
        // Exactly the agent's own three files arrived: nothing from behind the link, and nothing that is a link.
        try (var files = Files.walk(folder)) {
            List<Path> delivered = files.filter(p -> !Files.isDirectory(p)).toList();
            assertThat(delivered).extracting(p -> folder.relativize(p).toString().replace('\\', '/'))
                    .containsExactlyInAnyOrder("report.md", "images/chart.svg", "notas de ação.txt");
            for (Path file : delivered) {
                assertThat(Files.isSymbolicLink(file)).as(file.toString()).isFalse();
                assertThat(Files.readString(file)).doesNotContain("not for the outbox");
            }
        }
        // Cleaning up removed the link, not what it points at.
        assertThat(paths.scratch()).doesNotExist();
        assertThat(secret).hasContent("not for the outbox\n");
    }

    @Test
    void whenTheFilesCannotBeDeliveredTheyAreKeptAndTheOutcomeSaysWhere() throws Exception {
        // The outbox cannot be made: a file is in the way of its folder.
        Path blocker = dir.resolve("data").resolve("blocked");
        Files.createDirectories(blocker.getParent());
        Files.writeString(blocker, "in the way\n");
        paths = new RunPaths(paths.worktree(), paths.scratch(), paths.transcript(), blocker.resolve("my-task-run-1.md"));

        RunResult result = executor().execute(assetJob("FAKE_ASSET"), CONTEXT);

        assertThat(result.status()).isEqualTo(RunStatus.FAILED);
        assertThat(result.message()).contains("could not be delivered").contains("kept in " + paths.scratch());
        assertThat(result.exitCode()).isZero();
        // Everything the agent made is still there.
        assertThat(paths.scratch().resolve("report.md")).exists();
        assertThat(paths.scratch().resolve("images").resolve("chart.svg")).exists();
        assertThat(paths.scratch().resolve("notas de ação.txt")).hasContent("ação\n");
        assertThat(blocker).hasContent("in the way\n");
        assertThat(Files.readString(paths.transcript())).contains("\"event\":\"scratch_kept\"");
    }

    @Test
    void aFileNameThisSystemCannotHandleNeverCostsTheWork() throws Exception {
        Path folder = paths.outboxFile().resolveSibling("my-task-run-1");
        try {
            // A name ending with a space: ordinary on Linux and macOS, and one Java cannot make a path of on Windows.
            RunResult result = executor().execute(assetJob("FAKE_ODDNAME"), CONTEXT);

            if (result.status() == RunStatus.SUCCEEDED) {
                // Where the name is fine, the file is delivered like any other.
                assertThat(result.message()).contains("4 file(s)");
                assertThat(folder.resolve(FileOddities.TRAILING_SPACE_NAME)).hasContent("odd\n");
                assertThat(paths.scratch()).doesNotExist();
            } else {
                // Where it is not, the run fails with a message that names the file, and nothing is thrown away.
                assertThat(result.status()).isEqualTo(RunStatus.FAILED);
                assertThat(result.message()).contains("could not be delivered")
                        .contains("'" + FileOddities.TRAILING_SPACE_NAME + "'").contains("kept in " + paths.scratch());
                assertThat(folder).doesNotExist();
                assertThat(paths.scratch().resolve("report.md")).exists();
                assertThat(paths.scratch().resolve("images").resolve("chart.svg")).exists();
            }
        } finally {
            // Java cannot delete such a file on Windows, and it would break the build's clean-up.
            FileOddities.removeTrailingSpaceFile(paths.scratch());
            FileOddities.removeTrailingSpaceFile(folder);
        }
    }

    @Test
    void whatTheAgentLeftRunningIsStoppedBeforeItsFilesAreCollected() throws Exception {
        RunResult result = executor().execute(assetJob("FAKE_LINGER"), CONTEXT);

        long child = RunnerFixtures.readPid(paths.scratch().resolveSibling("lingering-child.pid"));
        assertThat(RunnerFixtures.isRunning(child)).as("the child process the agent left behind").isFalse();
        assertThat(result.status()).as(result.message()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(result.message()).contains("3 file(s)");
        assertThat(Files.readString(paths.transcript())).contains("\"event\":\"leftover_processes_stopped\"");
        // On Windows a folder cannot be removed while a process still works in it.
        assertThat(paths.scratch()).doesNotExist();
    }

    @Test
    void anAssetRunThatMakesNoFilesFailsAndOneThatFailsKeepsItsFiles() throws Exception {
        RunResult nothing = executor().execute(assetJob("FAKE_NOCHANGE"), CONTEXT);
        assertThat(nothing.status()).isEqualTo(RunStatus.FAILED);
        assertThat(nothing.message()).contains("made no files");
        assertThat(paths.scratch()).doesNotExist();
        assertThat(paths.outboxFile().resolveSibling("my-task-run-1")).doesNotExist();

        RunResult failed = executor().execute(assetJob("FAKE_FAIL"), CONTEXT);
        assertThat(failed.status()).isEqualTo(RunStatus.FAILED);
        assertThat(paths.outboxFile().resolveSibling("my-task-run-1")).doesNotExist();
        // The fake fails before it writes anything, so there is nothing to keep and nothing is said about keeping.
        assertThat(failed.message()).doesNotContain("kept in");
        assertThat(paths.scratch()).doesNotExist();
    }

    @Test
    void anAssetRunNeverOverwritesAnEarlierDelivery() throws Exception {
        Path folder = paths.outboxFile().resolveSibling("my-task-run-1");
        Files.createDirectories(folder);
        Files.writeString(folder.resolve("keep.txt"), "earlier\n");

        RunResult result = executor().execute(assetJob("FAKE_ASSET"), CONTEXT);

        assertThat(result.status()).isEqualTo(RunStatus.FAILED);
        assertThat(result.message()).contains("already exists").contains(paths.scratch().toString());
        assertThat(folder.resolve("keep.txt")).hasContent("earlier\n");
        assertThat(paths.scratch().resolve("report.md")).exists();
    }

    @Test
    void whatIsNotSupportedYetFailsCleanly() throws Exception {
        RunResult cloud = executor().execute(codeJob(Delivery.CLOUD_AGENT, PROMPT), CONTEXT);
        assertThat(cloud.status()).isEqualTo(RunStatus.FAILED);
        assertThat(cloud.message()).contains("cloud_agent").contains("not supported yet");

        RunJob onBase = new RunJob(1, "my-task", "Write billing tests", TaskKind.CODE, PROMPT, repo.toString(), "main",
                Delivery.BRANCH, "main", Duration.ofMinutes(5), "claude-code-local", ExecutorType.CLAUDE_CODE, null, paths);
        RunResult refused = executor().execute(onBase, CONTEXT);
        assertThat(refused.status()).isEqualTo(RunStatus.FAILED);
        assertThat(refused.message()).contains("not the base branch");

        RunJob noSuchBase = new RunJob(1, "my-task", "Write billing tests", TaskKind.CODE, PROMPT, repo.toString(),
                "release", Delivery.BRANCH, BRANCH, Duration.ofMinutes(5), "claude-code-local", ExecutorType.CLAUDE_CODE,
                null, paths);
        RunResult missing = executor().execute(noSuchBase, CONTEXT);
        assertThat(missing.status()).isEqualTo(RunStatus.FAILED);
        assertThat(missing.message()).contains("Base branch 'release' was not found");
        assertThat(git(repo, "worktree", "list").lines()).hasSize(1);
    }

    @Test
    void aMissingClaudeProgramFailsTheRunAndLeavesNothingBehind() throws Exception {
        ClaudeCodeExecutor executor = new ClaudeCodeExecutor(
                RunnerFixtures.properties(RunnerFixtures.missingProgram(dir, "no-such-claude"), List.of("gh"), List.of()),
                environment());

        RunResult result = executor.execute(codeJob(Delivery.BRANCH, PROMPT), CONTEXT);

        assertThat(result.status()).isEqualTo(RunStatus.FAILED);
        assertThat(result.message()).contains("Could not start").contains("gleaner.runner.claude-code.command");
        assertThat(paths.worktree()).doesNotExist();
        assertThat(git(repo, "branch", "--list", BRANCH)).isEmpty();
    }

    @Test
    void theFlagThatSwitchesPermissionChecksOffIsRefusedAtStartup() {
        assertThatThrownBy(() -> executor(List.of("gh"), List.of("--dangerously-skip-permissions")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("--dangerously-skip-permissions");
        assertThatThrownBy(() -> executor(List.of("gh"), List.of("--permission-mode=bypassPermissions")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theCommandLineIsBuiltFromTheSettings() {
        // The command from the settings comes first, whole; the flags follow it.
        List<String> code = executor().command(null, AgentMode.CODE);
        assertThat(code.subList(0, claude.size())).isEqualTo(claude);
        assertThat(code.subList(claude.size(), code.size())).containsExactly("-p",
                "--output-format", "stream-json", "--verbose",
                "--permission-mode", "acceptEdits",
                "--allowedTools", "Read,Edit,Write,Glob,Grep,Bash(git status *),Bash(git diff *),Bash(git log *),"
                        + "Bash(git add *),Bash(git commit *)",
                "--max-turns", "40");
        List<String> chat = executor(List.of("gh"), List.of("--permission-prompts", "none")).command("sonnet", AgentMode.CHAT);
        assertThat(chat.subList(claude.size(), chat.size())).containsExactly(
                "-p",
                "--output-format", "stream-json", "--verbose",
                "--permission-mode", "dontAsk",
                "--tools", "Read,Glob,Grep,WebSearch,WebFetch",
                "--allowedTools", "WebSearch,WebFetch",
                "--max-turns", "40",
                "--model", "sonnet",
                "--permission-prompts", "none");
    }

    private ClaudeCodeExecutor executor() {
        return executor(RunnerFixtures.missingProgram(dir, "no-such-gh"), List.of());
    }

    private ClaudeCodeExecutor executor(List<String> gh, List<String> extraArgs) {
        return new ClaudeCodeExecutor(RunnerFixtures.properties(claude, gh, extraArgs), environment());
    }

    /**
     * Stands in for the daemon's environment: variables the agent needs (a UTF-8 locale among
     * them, as a desktop session has, so the fake agent can name files with accents) and two it
     * must never see.
     */
    private static Map<String, String> environment() {
        return Map.of(
                "PATH", System.getenv("PATH"),
                "HOME", System.getProperty("user.home"),
                "LANG", "C.UTF-8",
                "GLEANER_TEST_SECRET", "do-not-leak",
                "ANTHROPIC_API_KEY", "do-not-leak");
    }

    private RunJob codeJob(Delivery delivery, String prompt) {
        return new RunJob(1, "my-task", "Write billing tests", TaskKind.CODE, prompt, repo.toString(), "main", delivery,
                BRANCH, Duration.ofMinutes(5), "claude-code-local", ExecutorType.CLAUDE_CODE, "test-model", paths);
    }

    /** Gives the repository an {@code origin}: a bare repository next to it that already has {@code main}. */
    private Path addOrigin() {
        Path origin = dir.resolve("origin.git");
        git(dir, "init", "-q", "--bare", "-b", "main", origin.toString());
        git(repo, "remote", "add", "origin", origin.toString());
        git(repo, "push", "-q", "origin", "main");
        return origin;
    }
}
