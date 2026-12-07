package com.gleanerdispatch.runner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.gleanerdispatch.backlog.Delivery;
import com.gleanerdispatch.backlog.ExecutorType;
import com.gleanerdispatch.backlog.TaskKind;
import com.gleanerdispatch.runner.executors.AgentExecutor;
import com.gleanerdispatch.runner.executors.ClaudeCodeExecutor;

/**
 * The runner's own promises: the time limit, cancel, killing the whole process tree, and
 * failing cleanly. The process tests use the real Claude Code executor with the fake
 * {@code claude}, whose FAKE_SLEEP mode starts a child process and hangs forever.
 */
class RunnerTest {

    /** Generous, for slow machines; every wait below polls and returns as soon as it can. */
    private static final Duration PATIENCE = Duration.ofSeconds(90);

    /** Remembers what the runner reported. */
    private static final class Recorder implements RunListener {

        final List<Long> started = new CopyOnWriteArrayList<>();
        final Map<Long, RunResult> finished = new ConcurrentHashMap<>();

        @Override
        public void started(long runId) {
            started.add(runId);
        }

        @Override
        public void finished(long runId, RunResult result) {
            finished.put(runId, result);
        }

        RunResult await(long runId) {
            org.awaitility.Awaitility.await().atMost(PATIENCE).until(() -> finished.containsKey(runId));
            return finished.get(runId);
        }
    }

    private final Recorder recorder = new Recorder();
    private Path dir;
    private Path repo;
    private Runner runner;

    @BeforeEach
    void setUp() {
        dir = RunnerFixtures.tempDir("runner-");
        repo = RunnerFixtures.newRepo(dir);
    }

    @AfterEach
    void stopRunner() {
        if (runner != null) {
            runner.shutdown();
        }
    }

    @Test
    void aRunOverItsTimeLimitIsKilledAndReportedAsTimedOut() {
        runner = runnerWithFakeClaude();
        RunJob job = codeJob(1, "FAKE_SLEEP", Duration.ofSeconds(5));

        runner.submit(job, recorder);
        RunResult result = recorder.await(1);

        assertThat(result.status()).isEqualTo(RunStatus.TIMED_OUT);
        assertThat(result.message()).contains("time limit of 5 s");
        assertThat(recorder.started).containsExactly(1L);
        assertThat(runner.isActive(1)).isFalse();
        // On a very slow machine the limit can pass before the agent even starts; then there is nothing to kill.
        Path pidFile = job.paths().worktree().resolve("fake-claude.pid");
        if (Files.exists(pidFile)) {
            assertThat(result.message()).contains("kept at " + job.paths().worktree());
            assertThat(result.branch()).isEqualTo(job.branch());
            awaitDead(pidFile);
            awaitDead(job.paths().worktree().resolve("fake-claude-child.pid"));
        }
        assertThat(job.paths().transcript()).exists();
    }

    @Test
    void cancelKillsTheAgentAndEverythingItStarted() {
        runner = runnerWithFakeClaude();
        RunJob job = codeJob(2, "FAKE_SLEEP", Duration.ofMinutes(30));
        Path pidFile = job.paths().worktree().resolve("fake-claude.pid");
        Path childPidFile = job.paths().worktree().resolve("fake-claude-child.pid");

        runner.submit(job, recorder);
        await().atMost(PATIENCE).until(() -> Files.exists(pidFile) && Files.exists(childPidFile)
                && Files.size(pidFile) > 0 && Files.size(childPidFile) > 0);
        long agent = RunnerFixtures.readPid(pidFile);
        long child = RunnerFixtures.readPid(childPidFile);
        assertThat(RunnerFixtures.isRunning(agent)).isTrue();
        assertThat(RunnerFixtures.isRunning(child)).isTrue();
        assertThat(runner.isActive(2)).isTrue();

        assertThat(runner.cancel(2)).isTrue();
        RunResult result = recorder.await(2);

        assertThat(result.status()).isEqualTo(RunStatus.CANCELLED);
        assertThat(result.message()).startsWith("Cancelled.").contains("kept at " + job.paths().worktree());
        await().atMost(PATIENCE).until(() -> !RunnerFixtures.isRunning(agent) && !RunnerFixtures.isRunning(child));
        await().atMost(PATIENCE).until(() -> !runner.isActive(2));
        assertThat(runner.cancel(2)).isFalse();
    }

    @Test
    void aCancelledAssetRunKeepsWhatTheAgentMadeAndSaysWhere() {
        runner = runnerWithFakeClaude();
        RunPaths paths = runner.pathsFor(3, "my-task");
        RunJob job = new RunJob(3, "my-task", "Title", TaskKind.ASSET, "FAKE_SLEEP", null, null, Delivery.FILE, null,
                Duration.ofMinutes(30), "claude-code-local", ExecutorType.CLAUDE_CODE, null, paths);
        // The fake agent's two notes are the files it "made" before it was stopped.
        Path pidFile = paths.scratch().resolve("fake-claude.pid");
        Path childPidFile = paths.scratch().resolve("fake-claude-child.pid");

        runner.submit(job, recorder);
        await().atMost(PATIENCE).until(() -> Files.exists(pidFile) && Files.exists(childPidFile)
                && Files.size(pidFile) > 0 && Files.size(childPidFile) > 0);
        assertThat(runner.cancel(3)).isTrue();
        RunResult result = recorder.await(3);

        assertThat(result.status()).isEqualTo(RunStatus.CANCELLED);
        assertThat(result.message()).startsWith("Cancelled.").contains("kept in " + paths.scratch());
        assertThat(pidFile).exists();
        assertThat(childPidFile).exists();
        assertThat(paths.outboxFile()).doesNotExist();
        awaitDead(pidFile);
        awaitDead(childPidFile);
    }

    @Test
    void aJobForAToolWithoutAnExecutorFailsCleanly() {
        runner = runnerWithFakeClaude();
        RunJob job = new RunJob(3, "my-task", "Title", TaskKind.CODE, "prompt", repo.toString(), "main", Delivery.BRANCH,
                "gleaner/my-task-3", Duration.ofMinutes(5), "codex-cloud", ExecutorType.CODEX_CLOUD, null,
                runner.pathsFor(3, "my-task"));

        runner.submit(job, recorder);

        RunResult result = recorder.await(3);
        assertThat(result.status()).isEqualTo(RunStatus.FAILED);
        assertThat(result.message()).isEqualTo("no executor for type CODEX_CLOUD yet");
    }

    @Test
    void aJobCancelledWhileItWaitsIsReportedAtOnceAndNeverStarts() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        AgentExecutor blocking = executor((job, context) -> {
            release.await();
            return RunResult.succeeded("done", null, null, 0);
        });
        runner = new Runner(List.of(blocking), properties(1), dir.resolve("data").toString());

        runner.submit(simpleJob(10, Duration.ofMinutes(5)), recorder);
        await().atMost(PATIENCE).until(() -> recorder.started.contains(10L));
        runner.submit(simpleJob(11, Duration.ofMinutes(5)), recorder); // the only worker is busy

        assertThat(runner.cancel(11)).isTrue();
        assertThat(recorder.finished.get(11L).status()).isEqualTo(RunStatus.CANCELLED);
        assertThat(runner.isActive(11)).isFalse();

        release.countDown();
        assertThat(recorder.await(10).status()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(recorder.started).containsExactly(10L);
    }

    @Test
    void anExecutorThatThrowsOrHangsStillEndsTheRun() {
        AgentExecutor broken = executor((job, context) -> {
            if (job.runId() == 20) {
                throw new IllegalStateException("the tool fell over");
            }
            Thread.sleep(Duration.ofHours(1)); // no child process to kill: the runner must wake the thread
            return RunResult.succeeded("never", null, null, 0);
        });
        runner = new Runner(List.of(broken), properties(2), dir.resolve("data").toString());

        runner.submit(simpleJob(20, Duration.ofMinutes(5)), recorder);
        runner.submit(simpleJob(21, Duration.ofMillis(300)), recorder);

        assertThat(recorder.await(20).status()).isEqualTo(RunStatus.FAILED);
        assertThat(recorder.await(20).message()).isEqualTo("the tool fell over");
        assertThat(recorder.await(21).status()).isEqualTo(RunStatus.TIMED_OUT);
    }

    @Test
    void everyRunGetsItsOwnPlacesInsideTheDataFolder() {
        runner = runnerWithFakeClaude();
        Path data = dir.resolve("data").toAbsolutePath();

        RunPaths paths = runner.pathsFor(7, "tests-billing-module");

        assertThat(paths.worktree()).isEqualTo(data.resolve("worktrees/run-7"));
        assertThat(paths.scratch()).isEqualTo(data.resolve("scratch/run-7"));
        assertThat(paths.transcript()).isEqualTo(data.resolve("transcripts/run-7.jsonl"));
        assertThat(paths.outboxFile()).isEqualTo(data.resolve("outbox/tests-billing-module-run-7.md"));
    }

    private Runner runnerWithFakeClaude() {
        RunnerProperties properties = RunnerFixtures.properties(RunnerFixtures.fakeClaude(), List.of("gh"), List.of());
        return new Runner(List.of(new ClaudeCodeExecutor(properties)), properties, dir.resolve("data").toString());
    }

    private static RunnerProperties properties(int workers) {
        RunnerProperties defaults = RunnerFixtures.properties(List.of("claude"), List.of("gh"), List.of());
        return new RunnerProperties(workers, defaults.killGrace(), defaults.gitCommand(), defaults.ghCommand(),
                defaults.toolTimeout(), defaults.envPassthrough(), defaults.claudeCode(), defaults.codex());
    }

    private RunJob codeJob(long runId, String prompt, Duration timeout) {
        return new RunJob(runId, "my-task", "Title", TaskKind.CODE, prompt, repo.toString(), "main", Delivery.BRANCH,
                "gleaner/my-task-" + runId, timeout, "claude-code-local", ExecutorType.CLAUDE_CODE, null,
                runner.pathsFor(runId, "my-task"));
    }

    private RunJob simpleJob(long runId, Duration timeout) {
        return new RunJob(runId, "my-task", "Title", TaskKind.CHAT, "prompt", null, null, Delivery.FILE, null, timeout,
                "claude-code-local", ExecutorType.CLAUDE_CODE, null, runner.pathsFor(runId, "my-task"));
    }

    private static void awaitDead(Path pidFile) {
        if (Files.exists(pidFile)) {
            long pid = RunnerFixtures.readPid(pidFile);
            await().atMost(PATIENCE).until(() -> !RunnerFixtures.isRunning(pid));
        }
    }

    /** What a test executor does; the type is always CLAUDE_CODE. */
    private interface Work {
        RunResult execute(RunJob job, RunContext context) throws Exception;
    }

    private static AgentExecutor executor(Work work) {
        return new AgentExecutor() {

            @Override
            public ExecutorType type() {
                return ExecutorType.CLAUDE_CODE;
            }

            @Override
            public RunResult execute(RunJob job, RunContext context) throws Exception {
                return work.execute(job, context);
            }
        };
    }
}
