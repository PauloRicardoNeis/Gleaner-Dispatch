package com.gleanerdispatch;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import com.gleanerdispatch.DispatchTestData.TestClock;
import com.gleanerdispatch.backlog.BacklogService;
import com.gleanerdispatch.backlog.Executor;
import com.gleanerdispatch.backlog.Task;
import com.gleanerdispatch.backlog.TaskStatus;
import com.gleanerdispatch.dispatch.DispatchDecision;
import com.gleanerdispatch.dispatch.DispatchMode;
import com.gleanerdispatch.dispatch.DispatchOutcome;
import com.gleanerdispatch.dispatch.DispatchService;
import com.gleanerdispatch.dispatch.RunLauncher;
import com.gleanerdispatch.scheduler.MainLoop;
import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.usage.UsageService;

/**
 * Live mode with a stand-in runner: the app's own {@link RunLauncher} bean replaces the
 * fallback, picked tasks are handed to it, and a refused launch is recorded as skipped.
 */
@SpringBootTest(properties = "gleaner.dispatch.mode=live")
@ActiveProfiles("test")
@DirtiesContext
class DispatchLiveTest {

    /** Refuses launches until told otherwise; a started run keeps its plan busy and the task running. */
    static class FakeLauncher implements RunLauncher {

        private final BacklogService backlog;
        final List<String> launched = new ArrayList<>();
        final Set<String> busyPlans = new HashSet<>();
        boolean connected;

        FakeLauncher(BacklogService backlog) {
            this.backlog = backlog;
        }

        @Override
        public boolean isPlanBusy(String planId) {
            return busyPlans.contains(planId);
        }

        @Override
        public long launch(Task task, Executor executor) {
            if (!connected) {
                throw new IllegalStateException("runner not connected");
            }
            backlog.markRunning(task.id());
            busyPlans.add(executor.planId());
            launched.add(task.id() + " -> " + executor.id());
            return 40 + launched.size();
        }
    }

    @TestConfiguration
    static class Beans {

        @Bean
        @Primary
        TestClock testClock() {
            return new TestClock();
        }

        @Bean
        @Primary // the app's real launcher (RunnerRunLauncher) exists too; this one stands in for it
        FakeLauncher fakeLauncher(@Lazy BacklogService backlog) {
            return new FakeLauncher(backlog);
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
    FakeLauncher launcher;

    @Autowired
    EventRepository events;

    @Test
    void liveModeHandsPickedTasksToTheLauncher() {
        DispatchTestData.recordHistory(usage);

        // The launcher refuses: the task is recorded as skipped with the launcher's reason and stays ready.
        mainLoop.tick();
        assertThat(dispatch.mode()).isEqualTo(DispatchMode.LIVE);
        DispatchDecision refused = dispatch.latestDecisions().get(0);
        assertThat(refused.mode()).isEqualTo(DispatchMode.LIVE);
        assertThat(refused.taskId()).isEqualTo("tests-billing-module");
        assertThat(refused.decision()).isEqualTo(DispatchOutcome.SKIPPED);
        assertThat(refused.executorId()).isEqualTo("claude-code-local");
        assertThat(refused.reason()).isEqualTo("runner not connected");
        assertThat(backlog.get("tests-billing-module").status()).isEqualTo(TaskStatus.READY);
        String couldNotStart =
                "could not start 'Write unit tests for the billing module' on claude-code-local: runner not connected";
        assertThat(dispatchEvents()).containsExactly(couldNotStart);

        // Still refusing on the next tick: the same pair, so no second event.
        mainLoop.tick();
        assertThat(dispatchEvents()).containsExactly(couldNotStart);

        // Now it starts runs: one per plan, so only the first task goes out.
        launcher.connected = true;
        mainLoop.tick();
        assertThat(launcher.launched).containsExactly("tests-billing-module -> claude-code-local");
        assertThat(dispatch.latestDecisions()).extracting(DispatchDecision::decision)
                .containsExactly(DispatchOutcome.LAUNCHED, DispatchOutcome.SKIPPED);
        // The launched decision keeps the id of the run the launcher started; the others have none.
        assertThat(dispatch.latestDecisions()).extracting(DispatchDecision::runId).containsExactly(41L, null);
        assertThat(refused.runId()).isNull();
        assertThat(backlog.get("tests-billing-module").status()).isEqualTo(TaskStatus.RUNNING);
        assertThat(dispatchEvents()).last().isEqualTo(
                "launched 'Write unit tests for the billing module' on claude-code-local (est. 6%, spendable 84.8%)");

        // While that run is going the plan is busy, so the other task keeps waiting.
        mainLoop.tick();
        assertThat(launcher.launched).hasSize(1);
        assertThat(dispatch.status().plans().get(0).busy()).isTrue();
        assertThat(dispatch.latestDecisions()).singleElement().satisfies(decision -> {
            assertThat(decision.taskId()).isEqualTo("coverage-analysis");
            assertThat(decision.decision()).isEqualTo(DispatchOutcome.SKIPPED);
            assertThat(decision.reason()).isEqualTo("claude-code-local: plan test-plan already has a run in progress");
        });
    }

    private List<String> dispatchEvents() {
        return events.recent(1000).stream()
                .filter(e -> e.type().equals("dispatch"))
                .map(EventRepository.Event::message)
                .toList()
                .reversed();
    }
}
