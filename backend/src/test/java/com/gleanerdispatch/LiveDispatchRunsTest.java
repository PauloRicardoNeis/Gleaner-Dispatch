package com.gleanerdispatch;

import static com.gleanerdispatch.DispatchTestData.FIVE_HOUR;
import static com.gleanerdispatch.DispatchTestData.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.gleanerdispatch.DispatchTestData.TestClock;
import com.gleanerdispatch.backlog.BacklogService;
import com.gleanerdispatch.backlog.Delivery;
import com.gleanerdispatch.backlog.Executor;
import com.gleanerdispatch.backlog.NewTask;
import com.gleanerdispatch.backlog.Task;
import com.gleanerdispatch.backlog.TaskKind;
import com.gleanerdispatch.backlog.TaskSource;
import com.gleanerdispatch.backlog.TaskStatus;
import com.gleanerdispatch.backlog.Tier;
import com.gleanerdispatch.dispatch.DispatchDecision;
import com.gleanerdispatch.dispatch.DispatchOutcome;
import com.gleanerdispatch.dispatch.DispatchService;
import com.gleanerdispatch.dispatch.EstimateService;
import com.gleanerdispatch.dispatch.PauseService;
import com.gleanerdispatch.dispatch.Run;
import com.gleanerdispatch.dispatch.RunService;
import com.gleanerdispatch.dispatch.RunTrigger;
import com.gleanerdispatch.dispatch.TaskEstimate;
import com.gleanerdispatch.runner.RunJob;
import com.gleanerdispatch.runner.RunListener;
import com.gleanerdispatch.runner.RunStatus;
import com.gleanerdispatch.runner.Runner;
import com.gleanerdispatch.runner.RunnerFixtures;
import com.gleanerdispatch.runner.RunnerProperties;
import com.gleanerdispatch.runner.collectors.UsageCollector;
import com.gleanerdispatch.runner.executors.AgentExecutor;
import com.gleanerdispatch.scheduler.MainLoop;
import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.store.RunRepository;
import com.gleanerdispatch.usage.NewUsageSample;
import com.gleanerdispatch.usage.SampleSource;
import com.gleanerdispatch.usage.UsageService;

/**
 * Live mode from end to end: the real dispatcher, the real runner and the fake {@code claude},
 * with a usage collector the test controls. Every test gets a new app and an empty backlog,
 * and waits for its runs to end before it returns.
 */
@SpringBootTest(properties = {
        "gleaner.dispatch.mode=live",
        "spring.datasource.url=jdbc:sqlite:file:live-dispatch-runs?mode=memory&cache=shared" })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class LiveDispatchRunsTest {

    private static final Duration PATIENCE = Duration.ofSeconds(90);
    private static final Path CONFIG_DIR = TestConfigDir.fresh();
    private static final Path WORK_DIR = RunnerFixtures.tempDir("live-dispatch-");
    private static final Path DATA_DIR = WORK_DIR.resolve("data");
    private static final Path REPO = RunnerFixtures.newRepo(WORK_DIR);

    @DynamicPropertySource
    static void useOwnFoldersAndTheFakeClaude(DynamicPropertyRegistry registry) {
        registry.add("gleaner.config-dir", CONFIG_DIR::toString);
        registry.add("gleaner.data-dir", DATA_DIR::toString);
        RunnerFixtures.register(registry, "gleaner.runner.claude-code.command", RunnerFixtures.fakeClaude());
        RunnerFixtures.register(registry, "gleaner.runner.gh-command", RunnerFixtures.missingProgram(WORK_DIR, "no-such-gh"));
        registry.add("gleaner.runner.kill-grace", () -> "PT2S");
    }

    /**
     * Stands in for the Claude collector of the test plan (provider "anthropic"). While it is
     * on, every read reports the five-hour window at {@code used + stepPerRead x reads so far},
     * with a time one second later than the read before, so two readings are never equally old.
     */
    static class FakeCollector implements UsageCollector {

        private final Clock clock;
        private final AtomicInteger reads = new AtomicInteger();
        volatile boolean on;
        volatile double used = 8.0;
        volatile double stepPerRead;

        FakeCollector(Clock clock) {
            this.clock = clock;
        }

        @Override
        public String name() {
            return "fake";
        }

        @Override
        public boolean readsProvider(String provider) {
            return provider.equals("anthropic");
        }

        @Override
        public List<NewUsageSample> collect() {
            if (!on) {
                return List.of();
            }
            int read = reads.incrementAndGet();
            return List.of(new NewUsageSample(FIVE_HOUR, clock.instant().plusSeconds(read), used + stepPerRead * read,
                    NOW.plus(Duration.ofHours(1)), SampleSource.MANUAL, null));
        }
    }

    /** The real runner, except that it turns the next job away when told to, as a runner that is shutting down does. */
    static class RejectingRunner extends Runner {

        volatile boolean rejectNext;

        RejectingRunner(List<AgentExecutor> executors, RunnerProperties properties, String dataDir) {
            super(executors, properties, dataDir);
        }

        @Override
        public void submit(RunJob job, RunListener listener) {
            if (rejectNext) {
                rejectNext = false;
                throw new RejectedExecutionException("the runner is shutting down");
            }
            super.submit(job, listener);
        }
    }

    @TestConfiguration
    static class Beans {

        @Bean
        @Primary
        RejectingRunner rejectingRunner(List<AgentExecutor> executors, RunnerProperties properties,
                @Value("${gleaner.data-dir}") String dataDir) {
            return new RejectingRunner(executors, properties, dataDir);
        }

        @Bean
        @Primary
        TestClock testClock() {
            return new TestClock();
        }

        @Bean
        FakeCollector fakeCollector(Clock clock) {
            return new FakeCollector(clock);
        }
    }

    @Autowired
    MainLoop mainLoop;

    @Autowired
    UsageService usage;

    @Autowired
    BacklogService backlog;

    @Autowired
    DispatchService dispatch;

    @Autowired
    RunService runs;

    @Autowired
    RunRepository runRepository;

    @Autowired
    PauseService pauses;

    @Autowired
    EstimateService estimates;

    @Autowired
    EventRepository events;

    @Autowired
    FakeCollector collector;

    @Autowired
    TestClock clock;

    @Autowired
    RejectingRunner runner;

    @Autowired
    MockMvc mvc;

    /** Task files written by an earlier test (and the two from the shared test config) must not be dispatched here. */
    @BeforeEach
    void emptyBacklog() throws IOException {
        try (Stream<Path> files = Files.list(CONFIG_DIR.resolve("tasks"))) {
            for (Path file : files.toList()) {
                Files.delete(file);
            }
        }
        backlog.sync();
        assertThat(backlog.candidates(NOW)).isEmpty();
    }

    @Test
    void aTickLaunchesARunStoresItsUsageAndTheNextTickSeesThePlanFreeAgain() {
        DispatchTestData.recordHistory(usage);
        codeTask("write-tests", "Add a file.", 10, 6.0);
        codeTask("more-tests", "Add a file.", 20, 6.0);
        collector.on = true;
        collector.stepPerRead = 3.0;

        mainLoop.tick();

        List<DispatchDecision> first = dispatch.latestDecisions();
        assertThat(first).extracting(DispatchDecision::taskId).containsExactly("write-tests", "more-tests");
        assertThat(first).extracting(DispatchDecision::decision)
                .containsExactly(DispatchOutcome.LAUNCHED, DispatchOutcome.SKIPPED);
        assertThat(first.get(0).executorId()).isEqualTo("claude-code-local");
        assertThat(first.get(0).reason()).isEqualTo("first executor in route 'code-default'");
        assertThat(first.get(0).estimatePercent()).isEqualTo(6.0);
        assertThat(first.get(1).reason()).contains("plan test-plan was already given a task in this tick");
        assertThat(eventsOfType("dispatch"))
                .containsExactly("launched 'Task write-tests' on claude-code-local (est. 6%, spendable 84.8%)");

        Run started = runs.recent(10).get(0);
        assertThat(runs.recent(10)).hasSize(1);
        assertThat(started.taskId()).isEqualTo("write-tests");
        assertThat(started.trigger()).isEqualTo(RunTrigger.DISPATCHED);
        // The decision names the run it started; the skipped one names none.
        assertThat(first.get(0).runId()).isEqualTo(started.id());
        assertThat(first.get(1).runId()).isNull();
        assertThat(dispatch.decisions(null, started.id(), 10)).singleElement()
                .satisfies(decision -> assertThat(decision.taskId()).isEqualTo("write-tests"));
        assertThat(dispatch.decisions(null, started.id() + 1000, 10)).isEmpty();
        assertThat(started.estimatePercent()).isEqualTo(6.0);
        assertThat(started.costWindowId()).isEqualTo(FIVE_HOUR);
        assertThat(eventsOfType("run_started")).singleElement().asString().endsWith(", dispatched");

        Run finished = awaitEnd(started.id());
        assertThat(finished.status()).as(finished.message()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(backlog.get("write-tests").status()).isEqualTo(TaskStatus.DONE);
        // One reading right before the run and one right after it, both asked from the collector.
        Run.WindowUsage before = fiveHour(finished.usageBefore());
        Run.WindowUsage after = fiveHour(finished.usageAfter());
        assertThat(before.takenAt()).isAfter(NOW);
        assertThat(after.takenAt()).isAfter(before.takenAt());
        assertThat(after.usedPercent() - before.usedPercent()).isCloseTo(3.0, within(1e-9));
        assertThat(finished.actualCostPercent()).isEqualTo(3.0);

        // The plan is free again, so the next tick gives it the task that had to wait.
        assertThat(dispatch.isPlanBusy("test-plan")).isFalse();
        assertThat(dispatch.status().plans().get(0).busy()).isFalse();
        clock.now = NOW.plus(Duration.ofMinutes(1));
        mainLoop.tick();

        assertThat(dispatch.latestDecisions()).singleElement().satisfies(decision -> {
            assertThat(decision.taskId()).isEqualTo("more-tests");
            assertThat(decision.decision()).isEqualTo(DispatchOutcome.LAUNCHED);
        });
        Run second = awaitEnd(runs.recent(10).get(0).id());
        assertThat(second.taskId()).isEqualTo("more-tests");
        assertThat(second.status()).as(second.message()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(second.actualCostPercent()).isEqualTo(3.0);
        assertThat(runs.recent(10)).hasSize(2);
    }

    @Test
    void aJobTheRunnerTurnsAwayStillLeavesADecisionThatNamesItsRun() {
        DispatchTestData.recordHistory(usage);
        codeTask("turned-away", "Add a file.", 10, 6.0);
        collector.on = true;
        runner.rejectNext = true;

        mainLoop.tick();

        Run failed = runs.recent(1).get(0);
        assertThat(failed.taskId()).isEqualTo("turned-away");
        assertThat(failed.status()).isEqualTo(RunStatus.FAILED);
        assertThat(failed.message()).contains("The runner did not accept the job");
        assertThat(dispatch.latestDecisions()).singleElement().satisfies(decision -> {
            assertThat(decision.decision()).isEqualTo(DispatchOutcome.LAUNCHED);
            assertThat(decision.runId()).isEqualTo(failed.id());
        });
        assertThat(backlog.get("turned-away").status()).isEqualTo(TaskStatus.FAILED);
    }

    @Test
    void pausingStopsTheRunningWorkAndPutsItsTaskBackInTheQueue() {
        DispatchTestData.recordHistory(usage);
        codeTask("sleeper-paused", "FAKE_SLEEP", 10, 6.0);

        mainLoop.tick();
        Run first = runs.recent(10).get(0);
        assertThat(first.status().isActive()).isTrue();
        assertThat(backlog.get("sleeper-paused").status()).isEqualTo(TaskStatus.RUNNING);

        // Pausing the plan stops the run that is going on it.
        pauses.pausePlan("test-plan", "release week");
        Run cancelled = awaitEnd(first.id());

        assertThat(cancelled.status()).isEqualTo(RunStatus.CANCELLED);
        assertThat(cancelled.message()).startsWith(
                "Cancelled: plan test-plan was paused. The task is ready again and will be picked up after the pause is lifted.");
        assertThat(backlog.get("sleeper-paused").status()).isEqualTo(TaskStatus.READY);
        assertThat(eventsOfType("pause")).containsExactly("paused plan test-plan: release week; stopped 1 active run(s)");
        assertThat(eventsOfType("run_finished")).singleElement().asString()
                .startsWith("Run %d cancelled: task 'sleeper-paused' on claude-code-local. Cancelled: plan test-plan was paused."
                        .formatted(first.id()));

        // While paused nothing is started, although the task is ready.
        mainLoop.tick();
        assertThat(runs.recent(10)).hasSize(1);
        assertThat(dispatch.latestDecisions()).singleElement().satisfies(decision -> {
            assertThat(decision.decision()).isEqualTo(DispatchOutcome.SKIPPED);
            assertThat(decision.reason()).contains("plan test-plan is paused");
        });

        // After the pause is lifted the task is picked up again; "pause everything" stops it as well.
        pauses.resumePlan("test-plan");
        mainLoop.tick();
        assertThat(runs.recent(10)).hasSize(2);
        Run again = runs.recent(10).get(0);
        assertThat(again.taskId()).isEqualTo("sleeper-paused");
        assertThat(again.status().isActive()).isTrue();

        pauses.pauseAll(null);
        Run cancelledAgain = awaitEnd(again.id());

        assertThat(cancelledAgain.status()).isEqualTo(RunStatus.CANCELLED);
        assertThat(cancelledAgain.message()).startsWith("Cancelled: everything was paused.");
        assertThat(backlog.get("sleeper-paused").status()).isEqualTo(TaskStatus.READY);
        assertThat(eventsOfType("pause")).last().isEqualTo("paused everything; stopped 1 active run(s)");
        assertThat(runs.hasActiveRun("test-plan")).isFalse();
    }

    @Test
    void aRunThatCostsFarMoreThanItsEstimateIsStopped() {
        Task task = codeTask("sleeper-overrun", "FAKE_SLEEP", 10, 2.0);
        collector.on = true;
        collector.used = 8.0;

        Run started = runs.start(task, executor("claude-code-local"));
        assertThat(started.estimatePercent()).isEqualTo(2.0);
        assertThat(fiveHour(started.usageBefore()).usedPercent()).isEqualTo(8.0);

        // Nothing spent yet, then 2.9 points: under the limit of 1.5 x 2% = 3%.
        assertThat(runs.stopOverruns()).isZero();
        collector.used = 10.9;
        assertThat(runs.stopOverruns()).isZero();
        assertThat(runs.find(started.id()).orElseThrow().status().isActive()).isTrue();

        // 3.5 points: over the limit.
        collector.used = 11.5;
        assertThat(runs.stopOverruns()).isEqualTo(1);
        Run stopped = awaitEnd(started.id());

        assertThat(stopped.status()).isEqualTo(RunStatus.CANCELLED);
        assertThat(stopped.message()).startsWith("Stopped: used 3.5%, estimate was 2%.");
        assertThat(stopped.actualCostPercent()).isEqualTo(3.5);
        assertThat(backlog.get("sleeper-overrun").status()).isEqualTo(TaskStatus.FAILED);
        assertThat(eventsOfType("run_stopped")).containsExactly(
                "Run %d (task 'sleeper-overrun' on plan test-plan): used 3.5%%, estimate was 2%% on window %s, the limit is 1.5 times the estimate"
                        .formatted(started.id(), FIVE_HOUR));
        assertThat(eventsOfType("run_finished")).singleElement().asString()
                .contains("cancelled").contains("Stopped: used 3.5%, estimate was 2%.");
        assertThat(runs.stopOverruns()).isZero();
    }

    @Test
    void aRunWithoutFreshReadingsIsNotStoppedOnAGuess() {
        // No collector for the plan: the only reading is an old one typed in by hand.
        usage.record(new NewUsageSample(FIVE_HOUR, NOW.minus(Duration.ofHours(3)), 8.0, null, SampleSource.MANUAL, null));
        Task task = codeTask("sleeper-blind", "FAKE_SLEEP", 10, 2.0);

        Run started = runs.start(task, executor("claude-code-local"));
        // The owner used the plan heavily since that old reading; none of it can be pinned on the run.
        usage.record(new NewUsageSample(FIVE_HOUR, NOW, 60.0, null, SampleSource.MANUAL, null));

        assertThat(runs.stopOverruns()).isZero();
        assertThat(runs.cancel(started.id())).isTrue();
        Run cancelled = awaitEnd(started.id());
        assertThat(cancelled.message()).startsWith("Cancelled.");
        assertThat(cancelled.actualCostPercent()).isNull();
        // The owner's own cancel leaves the task failed, so it is not started again on the next tick.
        assertThat(backlog.get("sleeper-blind").status()).isEqualTo(TaskStatus.FAILED);
    }

    @Test
    void estimatesAreBlendedWithWhatPastRunsReallyCost() throws Exception {
        DispatchTestData.recordHistory(usage);
        Task template = backlog.create(new NewTask("digest", "Daily digest", Tier.EVERGREEN, null, TaskKind.CHAT, "Summarise.",
                null, null, 5.0, null, null, null, Duration.ofDays(1), null, false, null, null, null));
        Task next = codeTask("next-one", "Add a file.", 10, 6.0);
        Task note = backlog.create(new NewTask("note", "A note", Tier.BACKLOG, 90, TaskKind.CHAT, "Write a note.", null, null,
                8.0, null, null, null, null, null, false, null, null, null));

        // Two measured runs of other one-off code tasks are not enough yet.
        pastRun(doneCodeTask("past-1"), RunStatus.SUCCEEDED, 1.0);
        pastRun(doneCodeTask("past-2"), RunStatus.SUCCEEDED, 2.0);
        TaskEstimate early = estimates.estimateFor(next);
        assertThat(early.learned()).isFalse();
        assertThat(early.percent()).isEqualTo(6.0);
        assertThat(early.runsCounted()).isEqualTo(2);
        assertThat(early.source()).isEqualTo("your guess of 6% (2 past run(s) of code tasks on route code-default "
                + "with a measured cost, 3 needed before they count)");

        // The third one tips it. Failed runs, unmeasured runs and runs of evergreen templates do not count.
        pastRun(doneCodeTask("past-3"), RunStatus.SUCCEEDED, 3.0);
        pastRun(doneCodeTask("past-4"), RunStatus.FAILED, 50.0);
        pastRun(doneCodeTask("past-5"), RunStatus.SUCCEEDED, null);
        for (int i = 0; i < 3; i++) {
            pastRun(template, RunStatus.SUCCEEDED, 1.0);
        }
        TaskEstimate learned = estimates.estimateFor(next);
        assertThat(learned.learned()).isTrue();
        assertThat(learned.percent()).isEqualTo(4.0); // (3 x 6% + 3 x 2%) / 6
        assertThat(learned.manualPercent()).isEqualTo(6.0);
        assertThat(learned.runsCounted()).isEqualTo(3);
        assertThat(learned.averageActualPercent()).isEqualTo(2.0);
        assertThat(learned.basis()).isEqualTo("same_kind_and_route");
        String source = "your guess of 6% blended with 3 past run(s) of code tasks on route code-default averaging 2%";
        assertThat(learned.source()).isEqualTo(source);

        // An evergreen template learns from its own runs only; a task of another kind has nothing to learn from.
        TaskEstimate ofTemplate = estimates.estimateFor(template);
        assertThat(ofTemplate.percent()).isEqualTo(3.0); // (3 x 5% + 3 x 1%) / 6
        assertThat(ofTemplate.basis()).isEqualTo("same_task");
        assertThat(ofTemplate.source()).isEqualTo("your guess of 5% blended with 3 past run(s) of this task averaging 1%");
        assertThat(estimates.estimateFor(note).learned()).isFalse();
        assertThat(estimates.estimateFor(note).percent()).isEqualTo(8.0);

        // The task's own file and API response keep the owner's number.
        assertThat(backlog.get("next-one").estimate().costPercent()).isEqualTo(6.0);
        mvc.perform(get("/api/tasks/next-one/estimate"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.taskId").value("next-one"))
                .andExpect(jsonPath("$.percent").value(4.0))
                .andExpect(jsonPath("$.manualPercent").value(6.0))
                .andExpect(jsonPath("$.learned").value(true))
                .andExpect(jsonPath("$.runsCounted").value(3))
                .andExpect(jsonPath("$.averageActualPercent").value(2.0))
                .andExpect(jsonPath("$.basis").value("same_kind_and_route"))
                .andExpect(jsonPath("$.source").value(source));
        mvc.perform(get("/api/estimates")).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(8)));
        mvc.perform(get("/api/tasks/no-such-task/estimate")).andExpect(status().isNotFound());

        // The dispatcher budgets with the learned number, says so, and the run is held to it.
        mainLoop.tick();
        DispatchDecision decision = dispatch.latestDecisions().get(0);
        assertThat(decision.taskId()).isEqualTo("next-one");
        assertThat(decision.decision()).isEqualTo(DispatchOutcome.LAUNCHED);
        assertThat(decision.estimatePercent()).isEqualTo(4.0);
        assertThat(decision.reason()).isEqualTo("first executor in route 'code-default'; estimate 4%: " + source);
        assertThat(eventsOfType("dispatch")).last().asString().contains("(est. 4%, spendable 84.8%)");
        Run run = awaitEnd(runs.recent(1).get(0).id());
        assertThat(run.taskId()).isEqualTo("next-one");
        assertThat(run.estimatePercent()).isEqualTo(4.0);

        // The dashboard asks for the decision behind a run by the run's id.
        mvc.perform(get("/api/dispatch/decisions").param("runId", String.valueOf(run.id())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].runId").value((int) run.id()))
                .andExpect(jsonPath("$[0].reason").value(decision.reason()));
    }

    @Test
    void aTemplateIsToldTheYamlFormatAndItsAnswerBecomesTasksThatWaitForReview() throws Exception {
        Task template = backlog.create(new NewTask("find-work", "Find work", Tier.EVERGREEN, null, TaskKind.CHAT,
                "Look for gaps. FAKE_SPAWN", null, null, null, null, null, null, Duration.ofDays(7),
                new Task.Spawn(Tier.BACKLOG, "chat-default", true), false, null, null, null));

        Run run = awaitEnd(runs.start(template, executor("claude-code-local")).id());

        assertThat(run.status()).as(run.message()).isEqualTo(RunStatus.SUCCEEDED);
        // The prompt as sent ends with the format instruction; the task's own prompt is unchanged.
        assertThat(run.prompt()).startsWith("Look for gaps. FAKE_SPAWN\n").contains("How to hand over follow-up tasks")
                .contains("```yaml\n- title:").contains("at most 5");
        assertThat(backlog.get("find-work").prompt()).isEqualTo("Look for gaps. FAKE_SPAWN");
        assertThat(Files.readString(DATA_DIR.resolve("outbox/find-work-run-" + run.id() + ".md"))).contains("```yaml");

        // The follow-up tasks are filed right after the run is recorded as succeeded, so they may be a moment behind it.
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(backlog.tasks(null, null).stream()
                .filter(task -> "find-work".equals(task.parentTaskId())).map(Task::id))
                .containsExactlyInAnyOrder("write-tests-for-billing", "explain-the-flaky-login-test"));
        Task billing = backlog.get("write-tests-for-billing");
        assertThat(billing.title()).isEqualTo("Write tests for billing");
        assertThat(billing.status()).isEqualTo(TaskStatus.NEEDS_REVIEW);
        assertThat(billing.tier()).isEqualTo(Tier.BACKLOG);
        assertThat(billing.kind()).isEqualTo(TaskKind.CHAT);
        assertThat(billing.routeId()).isEqualTo("chat-default");
        assertThat(billing.prompt()).isEqualTo("List the missing tests for billing.\nBe brief.");
        assertThat(billing.estimate().costPercent()).isEqualTo(3.0);
        assertThat(billing.source()).isEqualTo(TaskSource.API);
        assertThat(billing.spawn()).isNull();
        assertThat(billing.every()).isNull();
        assertThat(CONFIG_DIR.resolve("tasks/write-tests-for-billing.yaml")).exists();
        assertThat(eventsOfType("task_spawned")).containsExactly(
                "Run %d of 'find-work' filed task 'write-tests-for-billing' (Write tests for billing); it waits for your review"
                        .formatted(run.id()),
                "Run %d of 'find-work' filed task 'explain-the-flaky-login-test' (Explain the flaky login test); it waits for your review"
                        .formatted(run.id()));
        assertThat(eventsOfType("spawn_error")).singleElement().asString()
                .startsWith("Run %d of 'find-work': 'Broken entry' was not filed: kind must be one of".formatted(run.id()));
        Task after = backlog.get("find-work");
        assertThat(after.status()).isEqualTo(TaskStatus.READY);
        assertThat(after.lastRunAt()).isNotNull();

        // Next week the template proposes the same two again: they are still open, so they are not filed twice.
        Run secondRun = awaitEnd(runs.start(after, executor("claude-code-local")).id());

        assertThat(secondRun.status()).isEqualTo(RunStatus.SUCCEEDED);
        // As above, the run is recorded as ended before its answer is read, so wait for both skips.
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(eventsOfType("spawn_skipped")).hasSize(2));
        assertThat(backlog.tasks(null, null).stream().filter(task -> "find-work".equals(task.parentTaskId()))).hasSize(2);
        assertThat(eventsOfType("task_spawned")).hasSize(2);
    }

    @Test
    void oneRunFilesNoMoreTasksThanTheLimit() {
        Task template = backlog.create(new NewTask("find-more", "Find more", Tier.EVERGREEN, null, TaskKind.CHAT, "Look.",
                null, null, null, null, null, null, Duration.ofDays(7), new Task.Spawn(Tier.SCHEDULED, null, false), false, null,
                null, null));
        String answer = """
                - {title: Capped one, kind: chat, prompt: Do one.}
                - {title: Capped broken, kind: chat}
                - {title: Capped two, kind: chat, prompt: Do two.}
                - {title: Capped three, kind: chat, prompt: Do three.}
                - {title: Capped four, kind: chat, prompt: Do four.}
                """;

        List<Task> filed = backlog.fileSpawnedTasks(template, answer, 7, 2);

        assertThat(filed).extracting(Task::id).containsExactly("capped-one", "capped-two");
        // This template files tasks that need no review, in the scheduled tier, on the default route for their kind.
        assertThat(filed).extracting(Task::status).containsOnly(TaskStatus.READY);
        assertThat(filed).extracting(Task::tier).containsOnly(Tier.SCHEDULED);
        assertThat(filed).extracting(Task::routeId).containsOnly("chat-default");
        assertThat(filed).extracting(Task::parentTaskId).containsOnly("find-more");
        assertThat(backlog.find("capped-three")).isEmpty();
        assertThat(eventsOfType("spawn_error")).containsExactly(
                "Run 7 of 'find-more': 'Capped broken' was not filed: prompt is required",
                "Run 7 of 'find-more': 2 more task(s) were ignored, one run may file at most 2 (gleaner.dispatch.max-spawned-tasks)");
        assertThat(eventsOfType("task_spawned")).hasSize(2).allMatch(message -> message.endsWith("it is ready"));

        // An answer with no task list at all is reported once and files nothing.
        assertThat(backlog.fileSpawnedTasks(template, "The fake answer.\n", 8, 2)).isEmpty();
        assertThat(eventsOfType("spawn_error")).last()
                .isEqualTo("Run 8 of 'find-more' filed no tasks: the answer holds no YAML task list");
    }

    // ---------------------------------------------------------------- helpers

    /** A code task on the test repository that is ready at once. */
    private Task codeTask(String id, String prompt, int rank, double costPercent) {
        return backlog.create(new NewTask(id, "Task " + id, Tier.BACKLOG, rank, TaskKind.CODE, prompt,
                new Task.Workspace(REPO.toString(), "main"), Delivery.BRANCH, costPercent, null, null, null, null, null, false, null,
                null, null));
    }

    /** A one-off code task that already ran, so the dispatcher leaves it alone. */
    private Task doneCodeTask(String id) {
        codeTask(id, "Add a file.", 100, 6.0);
        backlog.markRunning(id);
        return backlog.markDone(id);
    }

    /** A finished run in the run table, with the cost it measured (or null for "not measured"). */
    private void pastRun(Task task, RunStatus status, Double actualCostPercent) {
        long id = runRepository.insert(task.id(), "claude-code-local", "test-plan", NOW.minus(Duration.ofDays(2)), List.of(),
                task.prompt(), task.estimate().costPercent(), FIVE_HOUR, RunTrigger.DISPATCHED);
        runRepository.finish(id, status, NOW.minus(Duration.ofDays(2)).plusSeconds(600), List.of(), "A past run.", null, null, 0,
                actualCostPercent);
    }

    private Executor executor(String id) {
        return backlog.executors().stream().filter(e -> e.id().equals(id)).findFirst().orElseThrow();
    }

    private static Run.WindowUsage fiveHour(List<Run.WindowUsage> usage) {
        return usage.stream().filter(entry -> entry.windowId().equals(FIVE_HOUR)).findFirst().orElseThrow();
    }

    private Run awaitEnd(long id) {
        await().atMost(PATIENCE).pollInterval(Duration.ofMillis(100))
                .until(() -> !runs.find(id).orElseThrow().status().isActive());
        return runs.find(id).orElseThrow();
    }

    /** The messages of all events of one type, oldest first. */
    private List<String> eventsOfType(String type) {
        return events.recent(1000).stream()
                .filter(e -> e.type().equals(type))
                .map(EventRepository.Event::message)
                .toList()
                .reversed();
    }
}
