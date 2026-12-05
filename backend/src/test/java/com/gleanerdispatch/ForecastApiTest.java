package com.gleanerdispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import com.gleanerdispatch.forecast.Forecast;
import com.gleanerdispatch.forecast.ForecastService;
import com.gleanerdispatch.forecast.ForecastStatus;
import com.gleanerdispatch.scheduler.MainLoop;
import com.gleanerdispatch.usage.NewUsageSample;
import com.gleanerdispatch.usage.SampleSource;
import com.gleanerdispatch.usage.UsageService;

/** The forecast end to end: readings in the database, a scheduler tick, then the service and the API. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class ForecastApiTest {

    static final String FIVE_HOUR = "test-plan.five_hour";
    static final String SEVEN_DAY = "test-plan.seven_day";

    /** The five-hour window resets one hour after this moment. */
    static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");
    static final Instant NEXT_RESET = NOW.plus(Duration.ofHours(1));

    /** A clock the test can move, so a reset can "pass" between two ticks. */
    static class TestClock extends Clock {
        Instant now = NOW;

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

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
    ForecastService forecasts;

    @Autowired
    TestClock clock;

    /**
     * Thirty hours of readings every 30 minutes on the five-hour window. Each cycle burns a
     * steady 2% per hour from zero, so at NOW (four hours into the current cycle) 8% is used.
     */
    @BeforeEach
    void recordHistory() {
        for (Instant t = NOW.minus(Duration.ofHours(30)); !t.isAfter(NOW); t = t.plus(Duration.ofMinutes(30))) {
            long minutesToReset = Math.floorMod(Duration.between(t, NEXT_RESET).toMinutes(), 300);
            if (minutesToReset == 0) {
                minutesToReset = 300; // exactly on a reset: the reading already belongs to the new cycle
            }
            double used = 2.0 * (300 - minutesToReset) / 60.0;
            record(FIVE_HOUR, t, used, t.plus(Duration.ofMinutes(minutesToReset)));
        }
    }

    private void record(String windowId, Instant takenAt, double used, Instant resetsAt) {
        usage.record(new NewUsageSample(windowId, takenAt, used, resetsAt, SampleSource.MANUAL, null));
    }

    @Test
    void tickStoresAForecastPerWindowWithReadings() throws Exception {
        mainLoop.tick();

        Forecast forecast = forecasts.latest(FIVE_HOUR).orElseThrow();
        assertThat(forecast.status()).isEqualTo(ForecastStatus.OK);
        assertThat(forecast.computedAt()).isEqualTo(NOW);
        assertThat(forecast.resetsAt()).isEqualTo(NEXT_RESET);
        assertThat(forecast.usedPercent()).isEqualTo(8.0);
        // 100 - 8 used - 2% per hour for the last hour.
        assertThat(forecast.leftoverP50()).isCloseTo(90.0, within(0.01));
        // test-plan caution: percentile 25, start-reserve 10, floor 4 => 4 + 6 x 1/5.
        assertThat(forecast.cautionPercentile()).isEqualTo(25.0);
        assertThat(forecast.reservePercent()).isCloseTo(5.2, within(0.01));
        assertThat(forecast.spendablePercent()).isCloseTo(84.8, within(0.01));
        assertThat(forecast.inProtectedHours()).isFalse();

        assertThat(forecasts.latest(SEVEN_DAY)).isEmpty();
        assertThat(forecasts.latestForPlan("test-plan")).hasSize(1);

        mvc.perform(get("/api/forecasts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].windowId").value(FIVE_HOUR))
                .andExpect(jsonPath("$[0].status").value("OK"))
                .andExpect(jsonPath("$[0].resetsAt").value("2026-11-30T13:00:00Z"))
                .andExpect(jsonPath("$[0].spendablePercent").value(84.8))
                .andExpect(jsonPath("$[0].actualLeftover").doesNotExist());

        mvc.perform(get("/api/status"))
                .andExpect(jsonPath("$.plans[0].plan.caution.percentile").value(25.0))
                .andExpect(jsonPath("$.plans[0].plan.caution.floor").value(4.0))
                .andExpect(jsonPath("$.plans[0].plan.caution.protectedHours").value(0.0))
                .andExpect(jsonPath("$.plans[0].windows[0].forecast.spendablePercent").value(84.8))
                .andExpect(jsonPath("$.plans[0].windows[1].forecast").doesNotExist());
    }

    @Test
    void planSpendableIsTheTightestWindowAndZeroWhenAWindowHasNoForecast() {
        mainLoop.tick();
        // The seven-day window has no readings, so no forecast: the plan may spend nothing.
        assertThat(forecasts.spendablePercent("test-plan")).isEqualTo(0.0);
        assertThat(forecasts.spendablePercent("no-such-plan")).isEqualTo(0.0);

        // One reading on the weekly window gives it a (cold start) forecast, which is the tighter one.
        record(SEVEN_DAY, NOW, 20, NOW.plus(Duration.ofDays(3)));
        mainLoop.tick();
        assertThat(forecasts.latest(SEVEN_DAY)).hasValueSatisfying(f -> {
            assertThat(f.status()).isEqualTo(ForecastStatus.COLD_START);
            assertThat(f.leftoverP50()).isNull();
            // The test plan's weekly window has no length, so the full start reserve applies.
            assertThat(f.reservePercent()).isEqualTo(10.0);
        });
        assertThat(forecasts.spendablePercent("test-plan")).isEqualTo(0.0);
    }

    @Test
    void planSpendableFollowsTheForecastWhileItIsFresh() {
        // Give the weekly window enough history too: 30 hours at 0.5% per hour.
        Instant weeklyReset = NOW.plus(Duration.ofHours(10));
        for (int i = 60; i >= 0; i--) {
            record(SEVEN_DAY, NOW.minus(Duration.ofMinutes(30L * i)), 50 - 0.25 * i, weeklyReset);
        }
        mainLoop.tick();

        // Weekly: 100 - 50 - 0.5 x 10 = 45 leftover, minus the reserve of 10 = 35. Five-hour: 84.8.
        assertThat(forecasts.latest(SEVEN_DAY).orElseThrow().spendablePercent()).isCloseTo(35.0, within(0.01));
        assertThat(forecasts.spendablePercent("test-plan")).isCloseTo(35.0, within(0.01));

        // No tick for 45 minutes (more than two 15-minute ticks): the stored forecast is too old to act on.
        clock.now = NOW.plus(Duration.ofMinutes(45));
        assertThat(forecasts.spendablePercent("test-plan")).isEqualTo(0.0);
    }

    @Test
    void forecastsAreScoredAfterTheirReset() throws Exception {
        mainLoop.tick();
        assertThat(forecasts.latest(FIVE_HOUR).orElseThrow().scoredAt()).isNull();

        // The owner keeps working: 30% used a quarter of an hour before the reset.
        clock.now = NOW.plus(Duration.ofMinutes(45));
        record(FIVE_HOUR, clock.now, 30, NEXT_RESET);
        mainLoop.tick();

        // After the reset a new cycle starts.
        clock.now = NEXT_RESET.plus(Duration.ofMinutes(15));
        record(FIVE_HOUR, clock.now, 1, NEXT_RESET.plus(Duration.ofHours(5)));
        mainLoop.tick();

        mvc.perform(get("/api/usage/windows/" + FIVE_HOUR + "/forecasts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                // Oldest first: both forecasts for the passed reset are scored against the last reading before it.
                .andExpect(jsonPath("$[0].computedAt").value("2026-11-30T12:00:00Z"))
                .andExpect(jsonPath("$[0].leftoverP50").value(90.0))
                .andExpect(jsonPath("$[0].actualLeftover").value(70.0))
                .andExpect(jsonPath("$[0].scoredAt").value("2026-11-30T13:15:00Z"))
                .andExpect(jsonPath("$[1].usedPercent").value(30.0))
                .andExpect(jsonPath("$[1].actualLeftover").value(70.0))
                // The newest one is about the next reset and still open.
                .andExpect(jsonPath("$[2].resetsAt").value("2026-11-30T18:00:00Z"))
                .andExpect(jsonPath("$[2].usedPercent").value(1.0))
                .andExpect(jsonPath("$[2].scoredAt").doesNotExist());

        mvc.perform(get("/api/usage/windows/" + FIVE_HOUR + "/forecasts")
                        .param("since", "2026-11-30T12:30:00Z").param("limit", "1"))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].computedAt").value("2026-11-30T12:45:00Z"));
    }

    @Test
    void historyOfAnUnknownWindowIsNotFound() throws Exception {
        mvc.perform(get("/api/usage/windows/nope.five_hour/forecasts"))
                .andExpect(status().isNotFound());
    }
}
