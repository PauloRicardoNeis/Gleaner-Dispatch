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

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The Codex executor against a fake {@code codex exec} program and a throw-away git
 * repository. The flow it shares with Claude Code (pull requests, missing base branches and so
 * on) is covered by {@link ClaudeCodeExecutorTest}; these tests are about what is Codex's own,
 * plus the guarantees that matter most.
 */
class CodexExecutorTest {

    /** A prompt full of things a shell would trip over. It must arrive exactly like this. */
    private static final String PROMPT = """
            --not-a-flag: add "tests" for the billing module; $(touch should-not-exist) `whoami`
            Do not change production code & keep it small.
            """;
    private static final String BRANCH = "gleaner/my-task-1";
    private static final ObjectMapper MAPPER = new ObjectMapper();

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
    private List<String> codex;
    private RunPaths paths;

    @BeforeEach
    void setUp() {
        dir = RunnerFixtures.tempDir("codex-executor-");
        repo = RunnerFixtures.newRepo(dir);
        codex = RunnerFixtures.fakeCodex();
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

        RunResult result = executor().execute(codeJob(PROMPT), CONTEXT);

        assertThat(result.status()).as(result.message()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(result.branch()).isEqualTo(BRANCH);
        assertThat(result.resultLink()).isEqualTo(BRANCH);
        assertThat(result.exitCode()).isZero();
        assertThat(result.message()).startsWith("Codex finished. 1 commit(s) on branch " + BRANCH);

        // The work is one commit on the new branch, and the prompt arrived exactly as written.
        assertThat(git(repo, "log", "--format=%s%n%b", "main.." + BRANCH))
                .startsWith("Gleaner: Write billing tests").contains("done by Codex through Gleaner Dispatch");
        assertThat(git(repo, "show", BRANCH + ":gleaner-fake.txt")).isEqualTo(PROMPT.strip());
        // Only the agent's file: the file Codex writes its answer to is not in the worktree.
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

        // The transcript is valid JSON lines and records the command, the agent's events and the git steps.
        List<String> transcript = Files.readAllLines(paths.transcript());
        assertThat(transcript).isNotEmpty().allSatisfy(line -> assertThat(MAPPER.readTree(line).isObject()).isTrue());
        String text = String.join("\n", transcript);
        assertThat(text).contains("\"event\":\"agent_start\"").contains("\"event\":\"tool\"")
                .contains("\"type\":\"turn.completed\"").contains("\"event\":\"finished\"");

        // What the fake codex saw: the sandboxed command line, and only the environment variables on the list.
        JsonNode first = fakeStart(transcript);
        String arguments = first.path("fake_args").asString();
        assertThat(arguments).startsWith("exec --json --color never --sandbox workspace-write -c approval_policy=never "
                + "--model test-model --output-last-message ");
        // PATH and HOME are on the list every agent shares, CODEX_HOME on Codex's own; Claude's own is not passed on.
        assertThat(first.path("fake_env").asString().split(" ")).contains("PATH", "HOME", "CODEX_HOME")
                .doesNotContain("GLEANER_TEST_SECRET", "OPENAI_API_KEY", "CLAUDE_CONFIG_DIR");
        assertThat(text).doesNotContain("danger").doesNotContain("do-not-leak");

        // The answer file was outside the worktree and is cleaned up.
        Path answerFile = Path.of(arguments.substring(arguments.indexOf("--output-last-message ") + 22));
        assertThat(answerFile).doesNotExist();
        assertThat(answerFile.toAbsolutePath().startsWith(paths.worktree().toAbsolutePath())).isFalse();
    }

    @Test
    void anAgentThatChangesNothingFailsTheRun() throws Exception {
        RunResult result = executor().execute(codeJob("FAKE_NOCHANGE"), CONTEXT);

        assertThat(result.status()).isEqualTo(RunStatus.FAILED);
        assertThat(result.message()).containsIgnoringCase("agent made no changes");
        assertThat(result.branch()).isNull();
        assertThat(paths.worktree()).doesNotExist();
        assertThat(git(repo, "branch", "--list", BRANCH)).isEmpty();
    }

    @Test
    void aFailingAgentFailsTheRunAndTheWorktreeIsKeptForInspection() throws Exception {
        RunResult result = executor().execute(codeJob("FAKE_FAIL"), CONTEXT);

        assertThat(result.status()).isEqualTo(RunStatus.FAILED);
        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.message())
                .startsWith("Codex exited with code 1: The fake agent failed on purpose.")
                .contains("kept at " + paths.worktree());
        assertThat(result.branch()).isEqualTo(BRANCH);
        assertThat(paths.worktree()).isDirectory();
        assertThat(Files.readString(paths.transcript())).contains("{\"type\":\"stderr\",\"text\":\"fake codex: something broke\"}")
                .contains("\"type\":\"turn.failed\"").contains("\"event\":\"agent_exit\"");
    }

    @Test
    void aChatTaskRunsReadOnlyAndWritesTheAnswerToTheOutbox() throws Exception {
        RunResult result = executor().execute(chatJob(PROMPT), CONTEXT);

        assertThat(result.status()).as(result.message()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(result.resultLink()).isEqualTo(paths.outboxFile().toString());
        assertThat(result.branch()).isNull();
        assertThat(result.message()).startsWith("Codex finished. The answer is in " + paths.outboxFile());
        assertThat(paths.outboxFile()).hasContent("The fake answer.\n");
        assertThat(paths.scratch()).doesNotExist();
        // Read-only sandbox, and allowed to start outside a git repository. No model was asked for.
        assertThat(fakeStart(Files.readAllLines(paths.transcript())).path("fake_args").asString()).startsWith(
                "exec --json --color never --sandbox read-only -c approval_policy=never --skip-git-repo-check "
                        + "--output-last-message ");
    }

    @Test
    void aChatTaskWithoutAFinalMessageFailsTheRun() throws Exception {
        RunResult result = executor().execute(chatJob("FAKE_NOANSWER"), CONTEXT);

        assertThat(result.status()).isEqualTo(RunStatus.FAILED);
        assertThat(result.message()).isEqualTo("Codex gave no final answer.");
        assertThat(paths.outboxFile()).doesNotExist();
    }

    @Test
    void aMissingCodexProgramFailsTheRunAndLeavesNothingBehind() throws Exception {
        CodexExecutor executor = new CodexExecutor(RunnerFixtures.codexProperties(
                RunnerFixtures.missingProgram(dir, "no-such-codex"), List.of("gh"), List.of()), environment());

        RunResult result = executor.execute(codeJob(PROMPT), CONTEXT);

        assertThat(result.status()).isEqualTo(RunStatus.FAILED);
        assertThat(result.message()).contains("Could not start").contains("Is Codex installed?")
                .contains("gleaner.runner.codex.command");
        assertThat(paths.worktree()).doesNotExist();
        assertThat(git(repo, "branch", "--list", BRANCH)).isEmpty();
    }

    @Test
    void settingsThatReachPastTheSandboxAreRefusedAtStartup() {
        // CodexArgumentsTest has every case; these show the rule is applied to the settings, with a message that helps.
        assertThatThrownBy(() -> executor(List.of("--dangerously-bypass-approvals-and-sandbox")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("gleaner.runner.codex must not use '--dangerously-bypass-approvals-and-sandbox'");
        List<List<String>> refused = List.of(
                List.of("--sandbox", "danger-full-access"),
                List.of("--yolo"),
                List.of("--add-dir", dir.toString()),
                List.of("-C", repo.toString()),
                List.of("--cd", repo.toString()),
                List.of("--approve-for-me"),
                List.of("-c", "approval_policy=on-request"),
                List.of("-c", "sandbox_workspace_write.writable_roots=[\"/\"]"),
                List.of("-c", "sandbox_workspace_write.network_access=true"),
                List.of("-c", "sandbox_mode=\"danger\\u002dfull\\u002daccess\""),
                List.of("-c=sandbox_mode=read-only"),
                List.of("--config=sandbox_mode=read-only"));
        assertThat(refused).allSatisfy(extraArgs -> assertThatThrownBy(() -> executor(extraArgs))
                .as(String.join(" ", extraArgs)).isInstanceOf(IllegalStateException.class));
        // Not in the extra arguments, and not smuggled in with the program either.
        List<String> smuggled = List.of("codex", "--dangerously-bypass-approvals-and-sandbox");
        assertThatThrownBy(() -> new CodexExecutor(RunnerFixtures.codexProperties(smuggled, List.of("gh"), List.of()),
                environment())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theCommandLineIsBuiltFromTheSettings() {
        Path answer = dir.resolve("answer.md");
        // The command from the settings comes first, whole; the flags follow it.
        List<String> code = executor().command(null, AgentMode.CODE, answer);
        assertThat(code.subList(0, codex.size())).isEqualTo(codex);
        assertThat(code.subList(codex.size(), code.size())).containsExactly("exec", "--json", "--color", "never",
                "--sandbox", "workspace-write",
                "-c", "approval_policy=never",
                "--output-last-message", answer.toString());
        List<String> chat = executor(List.of("--ephemeral")).command("gpt-test", AgentMode.CHAT, answer);
        assertThat(chat.subList(codex.size(), chat.size())).containsExactly("exec", "--json", "--color", "never",
                "--sandbox", "read-only",
                "-c", "approval_policy=never",
                "--skip-git-repo-check",
                "--model", "gpt-test",
                "--output-last-message", answer.toString(),
                "--ephemeral");
        // An asset task may write, in its own empty folder only (the folder it is started in): the extra
        // writable folders and the temporary folders that workspace-write would add are taken away.
        List<String> asset = executor().command(null, AgentMode.ASSET, answer);
        assertThat(asset.subList(codex.size(), asset.size())).containsExactly("exec", "--json", "--color", "never",
                "--sandbox", "workspace-write",
                "-c", "approval_policy=never",
                "-c", "sandbox_workspace_write.writable_roots=[]",
                "-c", "sandbox_workspace_write.exclude_tmpdir_env_var=true",
                "-c", "sandbox_workspace_write.exclude_slash_tmp=true",
                "--skip-git-repo-check",
                "--output-last-message", answer.toString());
        // A code or chat task is not started with them.
        assertThat(code).doesNotContain("sandbox_workspace_write.writable_roots=[]");
        assertThat(chat).doesNotContain("sandbox_workspace_write.writable_roots=[]");
    }

    @Test
    void theSettingsCannotGiveAnAssetTaskItsWritableFoldersBack() {
        for (String override : List.of("sandbox_workspace_write.writable_roots=[\"/\"]",
                "sandbox_workspace_write.exclude_slash_tmp=false", "sandbox_workspace_write.exclude_tmpdir_env_var=false")) {
            assertThatThrownBy(() -> executor(List.of("-c", override))).as(override)
                    .isInstanceOf(IllegalStateException.class);
        }
        assertThatThrownBy(() -> executor(List.of("--add-dir", "/somewhere"))).isInstanceOf(IllegalStateException.class);
    }

    private CodexExecutor executor() {
        return executor(List.of());
    }

    private CodexExecutor executor(List<String> extraArgs) {
        return new CodexExecutor(RunnerFixtures.codexProperties(codex,
                RunnerFixtures.missingProgram(dir, "no-such-gh"), extraArgs), environment());
    }

    /** Stands in for the daemon's environment: two variables the agent needs and two it must never see. */
    private static Map<String, String> environment() {
        return Map.of(
                "PATH", System.getenv("PATH"),
                "HOME", System.getProperty("user.home"),
                "CODEX_HOME", System.getProperty("user.home") + "/.codex",
                "CLAUDE_CONFIG_DIR", "not-for-codex",
                "GLEANER_TEST_SECRET", "do-not-leak",
                "OPENAI_API_KEY", "do-not-leak");
    }

    /** The first line the fake codex printed, which carries the arguments and environment it got. */
    private static JsonNode fakeStart(List<String> transcript) {
        return MAPPER.readTree(transcript.stream().filter(l -> l.contains("fake_args")).findFirst().orElseThrow());
    }

    private RunJob codeJob(String prompt) {
        return new RunJob(1, "my-task", "Write billing tests", TaskKind.CODE, prompt, repo.toString(), "main",
                Delivery.BRANCH, BRANCH, Duration.ofMinutes(5), "codex-local", ExecutorType.CODEX, "test-model", paths);
    }

    private RunJob chatJob(String prompt) {
        return new RunJob(1, "my-task", "Summarise the news", TaskKind.CHAT, prompt, null, null, Delivery.FILE,
                null, Duration.ofMinutes(5), "codex-local", ExecutorType.CODEX, null, paths);
    }
}
