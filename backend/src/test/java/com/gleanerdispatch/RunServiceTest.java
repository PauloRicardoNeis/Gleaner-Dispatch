package com.gleanerdispatch;

import static com.gleanerdispatch.runner.RunnerFixtures.git;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.gleanerdispatch.backlog.BacklogService;
import com.gleanerdispatch.backlog.Delivery;
import com.gleanerdispatch.backlog.Executor;
import com.gleanerdispatch.backlog.NewTask;
import com.gleanerdispatch.backlog.Task;
import com.gleanerdispatch.backlog.TaskConflictException;
import com.gleanerdispatch.backlog.TaskKind;
import com.gleanerdispatch.backlog.TaskStatus;
import com.gleanerdispatch.backlog.Tier;
import com.gleanerdispatch.dispatch.Run;
import com.gleanerdispatch.dispatch.RunConflictException;
import com.gleanerdispatch.dispatch.RunService;
import com.gleanerdispatch.runner.RunStatus;
import com.gleanerdispatch.runner.RunnerFixtures;
import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.store.RunRepository;
import com.gleanerdispatch.usage.NewUsageSample;
import com.gleanerdispatch.usage.SampleSource;
import com.gleanerdispatch.usage.UsageService;

/**
 * The control plane's bookkeeping around a run, with the real runner and the fake
 * {@code claude}. All tests share one database and one plan ("test-plan", used by both test
 * executors), so every test waits for its runs to end before it returns.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext
class RunServiceTest {

    private static final Duration PATIENCE = Duration.ofSeconds(90);
    private static final Path CONFIG_DIR = TestConfigDir.fresh();
    private static final Path WORK_DIR = RunnerFixtures.tempDir("run-service-");
    private static final Path DATA_DIR = WORK_DIR.resolve("data");
    private static final Path REPO = RunnerFixtures.newRepo(WORK_DIR);

    @DynamicPropertySource
    static void useOwnFoldersAndTheFakeClaude(DynamicPropertyRegistry registry) {
        registry.add("gleaner.config-dir", CONFIG_DIR::toString);
        registry.add("gleaner.data-dir", DATA_DIR::toString);
        RunnerFixtures.register(registry, "gleaner.runner.claude-code.command", RunnerFixtures.fakeClaude());
        RunnerFixtures.register(registry, "gleaner.runner.codex.command", RunnerFixtures.fakeCodex());
        RunnerFixtures.register(registry, "gleaner.runner.gh-command", RunnerFixtures.missingProgram(WORK_DIR, "no-such-gh"));
        registry.add("gleaner.runner.kill-grace", () -> "PT2S");
    }

    @Autowired
    RunService runs;

    @Autowired
    RunRepository runRepository;

    @Autowired
    BacklogService backlog;

    @Autowired
    UsageService usage;

    @Autowired
    EventRepository events;

    @Autowired
    Clock clock;

    @Test
    void aRunIsRecordedFromStartToFinishAndItsTaskBecomesDone() {
        usage.record(new NewUsageSample("test-plan.five_hour", null, 41, null, SampleSource.MANUAL, null));
        Task task = codeTask("happy-path", "Add a file.");

        Run started = runs.start(task, executor("claude-code-local"));

        assertThat(started.status().isActive()).isTrue();
        assertThat(started.taskId()).isEqualTo("happy-path");
        assertThat(started.executorId()).isEqualTo("claude-code-local");
        assertThat(started.planId()).isEqualTo("test-plan");
        assertThat(started.prompt()).isEqualTo("Add a file.");
        assertThat(started.branch()).isEqualTo("gleaner/happy-path-" + started.id());
        assertThat(started.worktreePath()).isEqualTo(DATA_DIR.resolve("worktrees/run-" + started.id()).toString());
        assertThat(started.transcriptPath()).isEqualTo(DATA_DIR.resolve("transcripts/run-" + started.id() + ".jsonl").toString());
        assertThat(started.usageBefore()).extracting(Run.WindowUsage::windowId, Run.WindowUsage::usedPercent)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("test-plan.five_hour", 41.0),
                        org.assertj.core.groups.Tuple.tuple("test-plan.seven_day", null));
        assertThat(started.usageAfter()).isNull();
        assertThat(started.endedAt()).isNull();
        assertThat(events.latestOfType("run_started")).hasValueSatisfying(e -> assertThat(e.message())
                .isEqualTo("Run %d: task 'happy-path' on claude-code-local (plan test-plan), dispatched".formatted(started.id())));

        Run finished = awaitEnd(started.id());

        assertThat(finished.status()).as(finished.message()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(finished.startedAt()).isNotNull();
        assertThat(finished.endedAt()).isNotNull();
        assertThat(finished.exitCode()).isZero();
        assertThat(finished.resultLink()).isEqualTo(started.branch());
        assertThat(finished.message()).contains("1 commit(s) on branch " + started.branch());
        assertThat(finished.usageAfter()).hasSize(2);
        assertThat(Path.of(finished.transcriptPath())).exists();
        assertThat(git(REPO, "log", "--format=%s", "main.." + started.branch())).isEqualTo("Gleaner: Task happy-path");
        assertThat(backlog.get("happy-path").status()).isEqualTo(TaskStatus.DONE);
        assertThat(runs.hasActiveRun("test-plan")).isFalse();
        assertThat(runs.find(started.id())).contains(finished);
        assertThat(runs.recent(1)).containsExactly(finished);
        assertThat(events.latestOfType("run_finished")).hasValueSatisfying(e -> assertThat(e.message())
                .startsWith("Run %d succeeded: task 'happy-path' on claude-code-local.".formatted(started.id())));
    }

    @Test
    void aPlanRunsOneThingAtATimeAndARunCanBeCancelled() {
        Task sleeper = codeTask("sleeper", "FAKE_SLEEP");
        Task waiting = codeTask("waiting", "Add a file.");

        Run first = runs.start(sleeper, executor("claude-code-local"));

        assertThat(runs.hasActiveRun("test-plan")).isTrue();
        assertThat(backlog.get("sleeper").status()).isEqualTo(TaskStatus.RUNNING);
        // Another executor, but the same plan.
        assertThatThrownBy(() -> runs.start(waiting, executor("codex-local")))
                .isInstanceOf(RunConflictException.class)
                .hasMessageContaining("Plan 'test-plan' already has an active run (run %d, task 'sleeper')".formatted(first.id()));
        assertThat(backlog.get("waiting").status()).isEqualTo(TaskStatus.READY);

        assertThat(runs.cancel(first.id())).isTrue();
        Run cancelled = awaitEnd(first.id());

        assertThat(cancelled.status()).isEqualTo(RunStatus.CANCELLED);
        assertThat(cancelled.message()).startsWith("Cancelled.");
        assertThat(backlog.get("sleeper").status()).isEqualTo(TaskStatus.FAILED);
        assertThat(runs.hasActiveRun("test-plan")).isFalse();
        assertThat(runs.cancel(first.id())).isFalse();
        assertThat(runs.cancel(987_654)).isFalse();
    }

    @Test
    void cancelAllStopsEveryActiveRun() {
        Run run = runs.start(codeTask("sleeper-two", "FAKE_SLEEP"), executor("claude-code-local"));

        assertThat(runs.cancelAll()).isEqualTo(1);

        assertThat(awaitEnd(run.id()).status()).isEqualTo(RunStatus.CANCELLED);
        assertThat(runs.cancelAll()).isZero();
    }

    @Test
    void aFailedRunMarksItsTaskFailed() {
        Run run = runs.start(codeTask("breaks", "FAKE_FAIL"), executor("claude-code-local"));

        Run failed = awaitEnd(run.id());

        assertThat(failed.status()).isEqualTo(RunStatus.FAILED);
        assertThat(failed.exitCode()).isEqualTo(1);
        assertThat(failed.message()).contains("exited with code 1").contains("kept at " + failed.worktreePath());
        assertThat(backlog.get("breaks").status()).isEqualTo(TaskStatus.FAILED);
        assertThat(events.latestOfType("run_finished")).hasValueSatisfying(e -> assertThat(e.message())
                .startsWith("Run %d failed: task 'breaks'".formatted(run.id())));
    }

    @Test
    void aRunOnACodexExecutorIsDoneByCodex() {
        Run run = runs.start(codeTask("for-codex", "Add a file."), executor("codex-local"));

        Run finished = awaitEnd(run.id());

        assertThat(finished.status()).as(finished.message()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(finished.message()).startsWith("Codex finished. 1 commit(s) on branch " + run.branch());
        assertThat(git(REPO, "show", run.branch() + ":gleaner-fake.txt")).isEqualTo("Add a file.");
        assertThat(backlog.get("for-codex").status()).isEqualTo(TaskStatus.DONE);
    }

    @Test
    void anEvergreenChatTaskWritesToTheOutboxAndGoesBackToReady() throws Exception {
        Task template = backlog.create(new NewTask("daily-digest", "Daily digest", Tier.EVERGREEN, null, TaskKind.CHAT,
                "Summarise.", null, null, null, null, null, null, Duration.ofDays(1), null, false, null, null, null));
        assertThat(template.delivery()).isEqualTo(Delivery.FILE);

        Run run = runs.start(template, executor("claude-code-local"));
        Run finished = awaitEnd(run.id());

        assertThat(finished.status()).as(finished.message()).isEqualTo(RunStatus.SUCCEEDED);
        Path outbox = DATA_DIR.resolve("outbox/daily-digest-run-" + run.id() + ".md");
        assertThat(finished.resultLink()).isEqualTo(outbox.toString());
        assertThat(Files.readString(outbox)).isEqualTo("The fake answer.\n");
        assertThat(finished.branch()).isNull();
        assertThat(finished.worktreePath()).isNull();
        Task after = backlog.get("daily-digest");
        assertThat(after.status()).isEqualTo(TaskStatus.READY);
        assertThat(after.lastRunAt()).isNotNull();
    }

    @Test
    void aTaskThatIsNotReadyDoesNotStartAndLeavesNoRunBehind() {
        Task task = codeTask("on-hold", "Add a file.");
        backlog.pause("on-hold");
        int before = runs.recent(200).size();

        assertThatThrownBy(() -> runs.start(task, executor("claude-code-local")))
                .isInstanceOf(TaskConflictException.class)
                .hasMessageContaining("it is paused (must be ready)");

        assertThat(runs.recent(200)).hasSize(before);
        assertThat(runs.hasActiveRun("test-plan")).isFalse();
    }

    @Test
    void runsLeftActiveByAPreviousProcessAreMarkedFailedOnStartup() {
        // What a crash leaves behind: the task says running and so does the run, but no agent exists.
        codeTask("orphan", "Add a file.");
        backlog.markRunning("orphan");
        long id = runRepository.insert("orphan", "claude-code-local", "test-plan", clock.instant(), List.of(), "Add a file.");
        runRepository.setWorkplace(id, "gleaner/orphan-" + id, "/somewhere/worktrees/run-" + id, null);
        runRepository.markRunning(id, clock.instant());
        assertThat(runs.hasActiveRun("test-plan")).isTrue();

        assertThat(runs.recoverInterruptedRuns()).isEqualTo(1);

        Run recovered = runs.find(id).orElseThrow();
        assertThat(recovered.status()).isEqualTo(RunStatus.FAILED);
        assertThat(recovered.message()).contains("interrupted by restart").contains("/somewhere/worktrees/run-" + id);
        assertThat(recovered.endedAt()).isNotNull();
        assertThat(backlog.get("orphan").status()).isEqualTo(TaskStatus.FAILED);
        assertThat(runs.hasActiveRun("test-plan")).isFalse();
        assertThat(events.latestOfType("run_finished")).hasValueSatisfying(e -> assertThat(e.message())
                .contains("Run %d failed".formatted(id)).contains("interrupted by restart"));
        assertThat(runs.recoverInterruptedRuns()).isZero();
    }

    private Task codeTask(String id, String prompt) {
        return backlog.create(new NewTask(id, "Task " + id, Tier.BACKLOG, null, TaskKind.CODE, prompt,
                new Task.Workspace(REPO.toString(), "main"), Delivery.BRANCH, null, null, null, null, null, null, false, null,
                null, null));
    }

    private Executor executor(String id) {
        return backlog.executors().stream().filter(e -> e.id().equals(id)).findFirst().orElseThrow();
    }

    private Run awaitEnd(long id) {
        await().atMost(PATIENCE).pollInterval(Duration.ofMillis(100))
                .until(() -> !runs.find(id).orElseThrow().status().isActive());
        return runs.find(id).orElseThrow();
    }
}
