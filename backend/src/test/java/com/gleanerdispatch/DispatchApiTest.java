package com.gleanerdispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import com.gleanerdispatch.DispatchTestData.TestClock;
import com.gleanerdispatch.backlog.BacklogService;
import com.gleanerdispatch.backlog.TaskStatus;
import com.gleanerdispatch.dispatch.DispatchDecision;
import com.gleanerdispatch.dispatch.DispatchMode;
import com.gleanerdispatch.dispatch.DispatchOutcome;
import com.gleanerdispatch.dispatch.DispatchService;
import com.gleanerdispatch.dispatch.PauseService;
import com.gleanerdispatch.dispatch.RunLauncher;
import com.gleanerdispatch.dispatch.RunnerRunLauncher;
import com.gleanerdispatch.scheduler.MainLoop;
import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.usage.NewUsageSample;
import com.gleanerdispatch.usage.SampleSource;
import com.gleanerdispatch.usage.UsageService;

/**
 * The dispatcher in dry-run mode (the default) end to end, and the pause switch through the
 * API. The test config has one plan, two executors on it, and two ready tasks:
 * tests-billing-module (backlog, code, 6%) and coverage-analysis (evergreen, chat, 5%).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class DispatchApiTest {

    private static final String BILLING_EVENT =
            "would run 'Write unit tests for the billing module' on claude-code-local (est. 6%, spendable 84.8%)";

    @TestConfiguration
    static class FixedTime {

        @Bean
        @Primary
        TestClock testClock() {
            return new TestClock();
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    MainLoop mainLoop;

    @Autowired
    UsageService usage;

    @Autowired
    BacklogService backlog;

    @Autowired
    DispatchService dispatch;

    @Autowired
    PauseService pauses;

    @Autowired
    RunLauncher launcher;

    @Autowired
    EventRepository events;

    @Autowired
    TestClock clock;

    @BeforeEach
    void recordHistory() {
        DispatchTestData.recordHistory(usage);
    }

    @Test
    void dryRunWritesDownWhatWouldRunAndStartsNothing() throws Exception {
        mainLoop.tick();

        assertThat(dispatch.mode()).isEqualTo(DispatchMode.DRY_RUN);
        assertThat(dispatch.budget("test-plan").budgetPercent()).isCloseTo(84.8, within(0.01));

        List<DispatchDecision> decisions = dispatch.latestDecisions();
        assertThat(decisions).extracting(DispatchDecision::taskId)
                .containsExactly("tests-billing-module", "coverage-analysis");
        DispatchDecision billing = decisions.get(0);
        assertThat(billing.decision()).isEqualTo(DispatchOutcome.WOULD_RUN);
        assertThat(billing.mode()).isEqualTo(DispatchMode.DRY_RUN);
        assertThat(billing.executorId()).isEqualTo("claude-code-local");
        assertThat(billing.planId()).isEqualTo("test-plan");
        assertThat(billing.spendableBefore()).isCloseTo(84.8, within(0.01));
        assertThat(billing.estimatePercent()).isEqualTo(6.0);
        assertThat(billing.at()).isEqualTo(DispatchTestData.NOW);
        // Live mode would start one run per plan, so the second task waits although the budget has room.
        assertThat(decisions.get(1).decision()).isEqualTo(DispatchOutcome.SKIPPED);
        assertThat(decisions.get(1).executorId()).isNull();
        assertThat(decisions.get(1).reason()).contains("one run per plan");

        // Nothing was started and no status changed.
        assertThat(backlog.get("tests-billing-module").status()).isEqualTo(TaskStatus.READY);
        assertThat(backlog.get("coverage-analysis").status()).isEqualTo(TaskStatus.READY);
        assertThat(dispatchEvents()).containsExactly(BILLING_EVENT);

        // The next tick picks the same pair: a new row in the table, no new event.
        clock.now = DispatchTestData.NOW.plus(Duration.ofMinutes(15));
        mainLoop.tick();
        assertThat(dispatchEvents()).containsExactly(BILLING_EVENT);
        assertThat(dispatch.latestDecisions().get(0).tick()).isEqualTo(billing.tick() + 1);

        mvc.perform(get("/api/dispatch"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("DRY_RUN"))
                .andExpect(jsonPath("$.paused").value(false))
                .andExpect(jsonPath("$.lastDecisionAt").value("2026-11-30T12:15:00Z"))
                .andExpect(jsonPath("$.plans", hasSize(1)))
                .andExpect(jsonPath("$.plans[0].planId").value("test-plan"))
                .andExpect(jsonPath("$.plans[0].paused").value(false))
                .andExpect(jsonPath("$.plans[0].busy").value(false))
                .andExpect(jsonPath("$.plans[0].budgetReason").value("spendable amount of window test-plan.five_hour"))
                .andExpect(jsonPath("$.plans[0].windows", hasSize(2)))
                .andExpect(jsonPath("$.plans[0].windows[0].windowId").value("test-plan.five_hour"))
                .andExpect(jsonPath("$.plans[0].windows[0].longest").value(true))
                .andExpect(jsonPath("$.plans[0].windows[0].forecast.status").value("OK"))
                .andExpect(jsonPath("$.plans[0].windows[1].open").value(true))
                .andExpect(jsonPath("$.decisions", hasSize(2)))
                .andExpect(jsonPath("$.decisions[0].taskId").value("tests-billing-module"))
                .andExpect(jsonPath("$.decisions[0].taskTitle").value("Write unit tests for the billing module"))
                .andExpect(jsonPath("$.decisions[0].decision").value("WOULD_RUN"))
                // Only a run that really started is named; a dry run starts none.
                .andExpect(jsonPath("$.decisions[0].runId").value(nullValue()))
                .andExpect(jsonPath("$.decisions[0].executorId").value("claude-code-local"))
                .andExpect(jsonPath("$.decisions[1].decision").value("SKIPPED"));

        // History: newest first, two ticks of two rows each.
        mvc.perform(get("/api/dispatch/decisions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(4)))
                .andExpect(jsonPath("$[0].at").value("2026-11-30T12:15:00Z"))
                .andExpect(jsonPath("$[0].taskId").value("coverage-analysis"))
                .andExpect(jsonPath("$[3].at").value("2026-11-30T12:00:00Z"));
        mvc.perform(get("/api/dispatch/decisions").param("since", "2026-11-30T12:10:00Z"))
                .andExpect(jsonPath("$", hasSize(2)));
        mvc.perform(get("/api/dispatch/decisions").param("limit", "1"))
                .andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void aClosedShortWindowMeansNoBudget() {
        // The weekly window (unknown length, so "short") must have 10% spendable. At 99% used it has nothing.
        clock.now = DispatchTestData.NOW.plus(Duration.ofMinutes(15));
        usage.record(new NewUsageSample(DispatchTestData.SEVEN_DAY, clock.now, 99,
                DispatchTestData.NOW.plus(Duration.ofHours(10)), SampleSource.MANUAL, null));
        mainLoop.tick();

        assertThat(dispatch.budget("test-plan").budgetPercent()).isEqualTo(0.0);
        assertThat(dispatch.budget("test-plan").reason()).startsWith("window test-plan.seven_day: only 0% spendable");
        assertThat(dispatch.latestDecisions()).extracting(DispatchDecision::decision)
                .containsExactly(DispatchOutcome.SKIPPED, DispatchOutcome.SKIPPED);
        assertThat(dispatch.latestDecisions().get(0).reason()).isEqualTo(
                "claude-code-local: plan test-plan has 0% spendable, the task needs 6%; "
                        + "codex-local: plan test-plan has 0% spendable, the task needs 6%");
        assertThat(dispatchEvents()).isEmpty();
    }

    @Test
    void pausingAPlanStopsItsWorkAndResumingBringsItBack() throws Exception {
        mainLoop.tick();
        assertThat(dispatchEvents()).containsExactly(BILLING_EVENT);

        mvc.perform(post("/api/dispatch/pause").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planId\": \"test-plan\", \"reason\": \"big release this week\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paused").value(false))
                .andExpect(jsonPath("$.plans[0].paused").value(true))
                .andExpect(jsonPath("$.plans[0].pause.reason").value("big release this week"))
                .andExpect(jsonPath("$.plans[0].pause.pausedAt").value("2026-11-30T12:00:00Z"));
        assertThat(pauses.isPaused("test-plan")).isTrue();
        assertThat(pauses.isAllPaused()).isFalse();
        assertThat(events.latestOfType("pause"))
                .hasValueSatisfying(e -> assertThat(e.message()).isEqualTo("paused plan test-plan: big release this week"));

        mainLoop.tick();
        assertThat(dispatch.latestDecisions()).extracting(DispatchDecision::decision)
                .containsExactly(DispatchOutcome.SKIPPED, DispatchOutcome.SKIPPED);
        assertThat(dispatch.latestDecisions().get(1).reason()).isEqualTo("claude-code-local: plan test-plan is paused");
        assertThat(dispatchEvents()).containsExactly(BILLING_EVENT,
                "would run nothing now: no ready task fits the spendable amount");

        mvc.perform(post("/api/dispatch/resume").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planId\": \"test-plan\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plans[0].paused").value(false));
        assertThat(pauses.isPaused("test-plan")).isFalse();
        assertThat(events.latestOfType("resume"))
                .hasValueSatisfying(e -> assertThat(e.message()).isEqualTo("resumed plan test-plan"));

        mainLoop.tick();
        assertThat(dispatch.latestDecisions().get(0).decision()).isEqualTo(DispatchOutcome.WOULD_RUN);
        assertThat(dispatchEvents()).hasSize(3).last().isEqualTo(BILLING_EVENT);
    }

    @Test
    void pausingEverythingNeedsNoBodyAndSkipsTheWholePass() throws Exception {
        mvc.perform(post("/api/dispatch/pause"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paused").value(true))
                .andExpect(jsonPath("$.pause.scope").value("all"))
                .andExpect(jsonPath("$.plans[0].paused").value(true))
                // The plan itself is not paused, so it has no pause of its own.
                .andExpect(jsonPath("$.plans[0].pause").doesNotExist());
        assertThat(pauses.isAllPaused()).isTrue();
        assertThat(pauses.isPaused("test-plan")).isTrue();
        assertThat(events.latestOfType("pause"))
                .hasValueSatisfying(e -> assertThat(e.message()).isEqualTo("paused everything"));

        // Pausing again only changes the reason: no second event.
        mvc.perform(post("/api/dispatch/pause").contentType(MediaType.APPLICATION_JSON).content("{\"reason\": \"holiday\"}"))
                .andExpect(jsonPath("$.pause.reason").value("holiday"));
        assertThat(events.recent(100).stream().filter(e -> e.type().equals("pause"))).hasSize(1);

        mainLoop.tick();
        assertThat(dispatch.latestDecisions()).singleElement().satisfies(decision -> {
            assertThat(decision.decision()).isEqualTo(DispatchOutcome.IDLE);
            assertThat(decision.taskId()).isNull();
            assertThat(decision.reason()).isEqualTo("everything is paused");
        });
        assertThat(dispatchEvents()).isEmpty();

        mvc.perform(post("/api/dispatch/resume"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paused").value(false))
                .andExpect(jsonPath("$.decisions[0].decision").value("IDLE"));
        assertThat(events.latestOfType("resume"))
                .hasValueSatisfying(e -> assertThat(e.message()).isEqualTo("resumed everything"));
        // Resuming what is not paused is fine and writes nothing.
        mvc.perform(post("/api/dispatch/resume")).andExpect(status().isOk());
        assertThat(events.recent(100).stream().filter(e -> e.type().equals("resume"))).hasSize(1);

        mainLoop.tick();
        assertThat(dispatchEvents()).containsExactly(BILLING_EVENT);
    }

    @Test
    void anUnknownPlanIsNotFound() throws Exception {
        mvc.perform(post("/api/dispatch/pause").contentType(MediaType.APPLICATION_JSON).content("{\"planId\": \"nope\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value(containsString("nope")));
        mvc.perform(post("/api/dispatch/resume").contentType(MediaType.APPLICATION_JSON).content("{\"planId\": \"nope\"}"))
                .andExpect(status().isNotFound());
        assertThat(pauses.pauses()).isEmpty();
    }

    @Test
    void theLauncherIsTheRealOneAndDryRunNeverCallsIt() {
        // The app's own launcher replaces the "runner not connected" fallback (see RunLauncherFallbackTest).
        assertThat(launcher).isInstanceOf(RunnerRunLauncher.class);
        assertThat(launcher.isPlanBusy("test-plan")).isFalse();

        DispatchTestData.recordHistory(usage);
        mainLoop.tick();

        assertThat(dispatchEvents()).containsExactly(BILLING_EVENT);
        assertThat(launcher.isPlanBusy("test-plan")).isFalse();
        assertThat(backlog.get("tests-billing-module").status()).isEqualTo(TaskStatus.READY);
    }

    private List<String> dispatchEvents() {
        return events.recent(1000).stream()
                .filter(e -> e.type().equals("dispatch"))
                .map(EventRepository.Event::message)
                .toList()
                .reversed();
    }
}
