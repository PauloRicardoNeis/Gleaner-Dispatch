package com.gleanerdispatch.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.gleanerdispatch.dispatch.Run.WindowUsage;

/** How the cost of a run is measured, when it is "unknown" instead, and how estimates are blended. */
class RunCostTest {

    private static final String WEEK = "plan.seven_day";
    private static final Instant START = Instant.parse("2026-11-30T12:00:00Z");
    private static final Instant END = START.plus(Duration.ofMinutes(20));

    private static List<WindowUsage> reading(Double used, Instant takenAt) {
        return List.of(new WindowUsage("plan.five_hour", 1.0, takenAt), new WindowUsage(WEEK, used, takenAt));
    }

    @Test
    void theCostIsTheRiseOfTheWindowBetweenTheTwoReadings() {
        assertThat(RunCost.rise(reading(40.0, START.minusSeconds(2)), reading(44.5, END.plusSeconds(1)), WEEK, START, END))
                .hasValueCloseTo(4.5, within(1e-9));
        // No rise at all is a measurement too; the caller decides what to do with a zero.
        assertThat(RunCost.rise(reading(40.0, START), reading(40.0, END), WEEK, START, END)).hasValue(0.0);
    }

    @Test
    void theCostIsUnknownWhenTheReadingsDoNotBracketTheRun() {
        List<WindowUsage> before = reading(40.0, START);
        List<WindowUsage> after = reading(44.0, END);

        // The first reading is from long before the run: what rose since then is not the run's doing.
        assertThat(RunCost.rise(reading(40.0, START.minus(Duration.ofMinutes(6))), after, WEEK, START, END)).isEmpty();
        // Exactly at the limit still counts.
        assertThat(RunCost.rise(reading(40.0, START.minus(RunCost.MAX_READING_AGE)), after, WEEK, START, END)).isPresent();
        // The second reading is too old to describe the end of the run.
        assertThat(RunCost.rise(before, reading(44.0, END.minus(Duration.ofMinutes(6))), WEEK, START, END)).isEmpty();
        // No newer reading at all: a plan without a working collector.
        assertThat(RunCost.rise(before, before, WEEK, START, START.plusSeconds(30))).isEmpty();
        // Usage went down: the window reset during the run.
        assertThat(RunCost.rise(before, reading(3.0, END), WEEK, START, END)).isEmpty();
        // Missing readings, or no window to measure in.
        assertThat(RunCost.rise(reading(null, null), after, WEEK, START, END)).isEmpty();
        assertThat(RunCost.rise(before, null, WEEK, START, END)).isEmpty();
        assertThat(RunCost.rise(before, after, "plan.unknown", START, END)).isEmpty();
        assertThat(RunCost.rise(before, after, null, START, END)).isEmpty();
    }

    @Test
    void theManualGuessCountsAsTheMinimumNumberOfRunsInTheBlend() {
        // Guess 6%, three runs averaging 2%: half and half.
        assertThat(TaskEstimate.blend(6, 2, 3, 3)).isCloseTo(4.0, within(1e-9));
        // Nine runs: the measurements weigh three times as much as the guess.
        assertThat(TaskEstimate.blend(6, 2, 9, 3)).isCloseTo(3.0, within(1e-9));
        // Measurements above the guess pull it up as well.
        assertThat(TaskEstimate.blend(6, 12, 3, 3)).isCloseTo(9.0, within(1e-9));
    }
}
