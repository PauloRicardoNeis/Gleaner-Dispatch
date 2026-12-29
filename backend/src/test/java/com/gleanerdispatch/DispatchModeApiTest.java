package com.gleanerdispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.gleanerdispatch.DispatchLiveTest.FakeLauncher;
import com.gleanerdispatch.DispatchTestData.TestClock;
import com.gleanerdispatch.backlog.BacklogService;
import com.gleanerdispatch.dispatch.DispatchDecision;
import com.gleanerdispatch.dispatch.DispatchMode;
import com.gleanerdispatch.dispatch.DispatchOutcome;
import com.gleanerdispatch.dispatch.DispatchService;
import com.gleanerdispatch.scheduler.MainLoop;
import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.usage.UsageService;

/**
 * Dry run or live, switched through the API while the app runs. The app starts in dry run (the
 * configured mode of the tests); a stand-in launcher shows what live mode hands over.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext
class DispatchModeApiTest {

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
    MockMvc mvc;

    @Autowired
    MainLoop mainLoop;

    @Autowired
    UsageService usage;

    @Autowired
    DispatchService dispatch;

    @Autowired
    FakeLauncher launcher;

    @Autowired
    EventRepository events;

    @Autowired
    TestClock clock;

    @Autowired
    JdbcClient jdbc;

    /** The stored choice would otherwise decide the mode of every test that shares this database. */
    @AfterEach
    void forgetTheChoice() {
        jdbc.sql("DELETE FROM setting").update();
    }

    @Test
    void switchingToLiveStartsRunsFromTheNextPassAndSwitchingBackStopsThat() throws Exception {
        DispatchTestData.recordHistory(usage);
        launcher.connected = true;

        mainLoop.tick();
        assertThat(dispatch.latestDecisions().get(0).decision()).isEqualTo(DispatchOutcome.WOULD_RUN);
        assertThat(launcher.launched).isEmpty();

        switchTo("live")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("LIVE"));
        assertThat(dispatch.mode()).isEqualTo(DispatchMode.LIVE);
        // Nothing starts on the switch itself; the next pass does it.
        assertThat(launcher.launched).isEmpty();
        EventRepository.Event switched = events.latestOfType("mode").orElseThrow();
        assertThat(switched.message()).isEqualTo("switched to live: the dispatcher now starts real runs");
        assertThat(switched.actor()).isEqualTo("dashboard");

        clock.now = DispatchTestData.NOW.plus(Duration.ofMinutes(15));
        mainLoop.tick();
        assertThat(launcher.launched).containsExactly("tests-billing-module -> claude-code-local");
        DispatchDecision started = dispatch.latestDecisions().get(0);
        assertThat(started.decision()).isEqualTo(DispatchOutcome.LAUNCHED);
        assertThat(started.mode()).isEqualTo(DispatchMode.LIVE);

        switchTo("dry-run")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("DRY_RUN"));
        mvc.perform(get("/api/dispatch")).andExpect(jsonPath("$.mode").value("DRY_RUN"));
        assertThat(events.latestOfType("mode").orElseThrow().message())
                .isEqualTo("switched to dry run: nothing new is started; runs that are going carry on");

        // The plan's run is not stopped by the switch, and nothing else is started.
        launcher.busyPlans.clear();
        clock.now = DispatchTestData.NOW.plus(Duration.ofMinutes(30));
        mainLoop.tick();
        assertThat(launcher.launched).hasSize(1);
        assertThat(dispatch.latestDecisions()).extracting(DispatchDecision::mode).containsOnly(DispatchMode.DRY_RUN);
    }

    @Test
    void switchingToTheModeItIsInWritesNoEvent() throws Exception {
        long before = modeEvents();

        switchTo("DRY_RUN").andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("DRY_RUN"));

        assertThat(modeEvents()).isEqualTo(before);
    }

    @Test
    void anUnknownModeIsRefused() throws Exception {
        switchTo("turbo")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("mode must be one of dry_run, live")));
        mvc.perform(post("/api/dispatch/mode").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("mode must not be blank"));
        assertThat(dispatch.mode()).isEqualTo(DispatchMode.DRY_RUN);
    }

    private ResultActions switchTo(String mode) throws Exception {
        return mvc.perform(post("/api/dispatch/mode").contentType(MediaType.APPLICATION_JSON)
                .content("{\"mode\": \"" + mode + "\"}").header("X-Gleaner-Client", "dashboard"));
    }

    private long modeEvents() {
        return events.recent(1000).stream().filter(e -> e.type().equals("mode")).count();
    }
}
