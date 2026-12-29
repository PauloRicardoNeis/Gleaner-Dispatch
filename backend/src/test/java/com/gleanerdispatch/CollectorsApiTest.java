package com.gleanerdispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.gleanerdispatch.runner.collectors.CollectorSwitches;
import com.gleanerdispatch.runner.collectors.ProviderCollector;
import com.gleanerdispatch.runner.collectors.UsageSource;
import com.gleanerdispatch.runner.collectors.WindowReading;
import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.store.PlanRepository;
import com.gleanerdispatch.store.UsageWindowRepository;
import com.gleanerdispatch.usage.NewUsageSample;
import com.gleanerdispatch.usage.SampleSource;

/**
 * The collectors' switches through the API. The real collectors are off in tests, so the app
 * gets one made-up collector with two sources that always answer.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext
class CollectorsApiTest {

    /** A source that reports a fixed percentage for the five-hour window. */
    record FixedSource(String name, SampleSource sampleSource, double percent) implements UsageSource {

        @Override
        public boolean available() {
            return true;
        }

        @Override
        public List<WindowReading> read() {
            return List.of(new WindowReading("five_hour", null, percent, null, null));
        }
    }

    @TestConfiguration
    static class Beans {

        @Bean
        ProviderCollector switchedCollector(PlanRepository plans, UsageWindowRepository windows, EventRepository events,
                CollectorSwitches switches) {
            List<UsageSource> sources = List.of(new FixedSource("best", SampleSource.CLI, 30),
                    new FixedSource("fallback", SampleSource.LOGS, 29));
            return new ProviderCollector("switched", "anthropic", sources, plans, windows, events, switches,
                    Clock.systemUTC());
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ProviderCollector collector;

    @Autowired
    EventRepository events;

    @Autowired
    JdbcClient jdbc;

    @AfterEach
    void forgetTheSwitches() {
        jdbc.sql("DELETE FROM setting").update();
    }

    @Test
    void aSourceIsSwitchedOffAndOnAgain() throws Exception {
        mvc.perform(get("/api/collectors"))
                .andExpect(jsonPath("$[*].source", contains("best", "fallback")))
                .andExpect(jsonPath("$[*].state", contains("UNKNOWN", "UNKNOWN")))
                .andExpect(jsonPath("$[*].enabled", contains(true, true)))
                .andExpect(jsonPath("$[*].collectorEnabled", contains(true, true)));

        switchIt("/api/collectors/switched/sources/best", false)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].state", contains("OFF", "UNKNOWN")))
                .andExpect(jsonPath("$[*].enabled", contains(false, true)))
                .andExpect(jsonPath("$[*].collectorEnabled", contains(true, true)));
        EventRepository.Event event = events.latestOfType("settings").orElseThrow();
        assertThat(event.message()).isEqualTo("usage source switched/best switched off");
        assertThat(event.actor()).isEqualTo("dashboard");

        // The collector skips it and the next source answers.
        assertThat(collector.collect()).extracting(NewUsageSample::source).containsExactly(SampleSource.LOGS);
        mvc.perform(get("/api/collectors")).andExpect(jsonPath("$[*].state", contains("OFF", "WORKING")));

        switchIt("/api/collectors/switched/sources/best", true)
                .andExpect(jsonPath("$[*].state", contains("UNKNOWN", "WORKING")))
                .andExpect(jsonPath("$[*].enabled", contains(true, true)));
        assertThat(collector.collect()).extracting(NewUsageSample::source).containsExactly(SampleSource.CLI);
    }

    @Test
    void aWholeCollectorIsSwitchedOffAndOnAgain() throws Exception {
        switchIt("/api/collectors/switched", false)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].state", contains("OFF", "OFF")))
                // Each source's own switch is still on; it is the collector that is off.
                .andExpect(jsonPath("$[*].enabled", contains(true, true)))
                .andExpect(jsonPath("$[*].collectorEnabled", contains(false, false)));
        assertThat(events.latestOfType("settings").orElseThrow().message()).isEqualTo("collector switched switched off");
        assertThat(collector.collect()).isEmpty();

        switchIt("/api/collectors/switched", true)
                .andExpect(jsonPath("$[*].collectorEnabled", contains(true, true)));
        assertThat(collector.collect()).hasSize(1);
    }

    @Test
    void whatDoesNotExistIsNotFoundAndTheBodyMustSayOnOrOff() throws Exception {
        switchIt("/api/collectors/no-such-collector", false)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Unknown collector 'no-such-collector'. "
                        + "GET /api/collectors lists the ones this app has."));
        switchIt("/api/collectors/switched/sources/no-such-source", false)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Collector 'switched' has no source 'no-such-source'."));
        mvc.perform(patch("/api/collectors/switched").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("enabled is required"));
    }

    private ResultActions switchIt(String path, boolean enabled) throws Exception {
        return mvc.perform(patch(path).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\": " + enabled + "}").header("X-Gleaner-Client", "dashboard"));
    }
}
