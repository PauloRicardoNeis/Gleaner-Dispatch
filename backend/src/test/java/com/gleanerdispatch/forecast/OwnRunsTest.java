package com.gleanerdispatch.forecast;

import static com.gleanerdispatch.forecast.ForecastMathsTest.CLAUDE;
import static com.gleanerdispatch.forecast.ForecastMathsTest.MONDAY;
import static com.gleanerdispatch.forecast.ForecastMathsTest.hours;
import static com.gleanerdispatch.forecast.ForecastMathsTest.sample;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.gleanerdispatch.usage.Caution;
import com.gleanerdispatch.usage.UsageSample;
import com.gleanerdispatch.usage.UsageWindow;

/**
 * The forecast must not learn the app's own runs as the owner's normal burn, and the
 * protected last hours must only apply to a plan's longest window.
 */
class OwnRunsTest {

    private static BurnSpan span(double fromHour, double toHour, double burn) {
        return new BurnSpan(hours(MONDAY, fromHour), hours(MONDAY, toHour), burn);
    }

    private static RunInterval run(double fromHour, Double toHour) {
        return new RunInterval(hours(MONDAY, fromHour), toHour == null ? null : hours(MONDAY, toHour));
    }

    @Test
    void spansThatOverlapARunAreDroppedAndTheOthersAreKept() {
        BurnSpan before = span(0, 1, 0.5);
        BurnSpan endsAsTheRunStarts = span(1, 2, 0.5);
        BurnSpan insideTheRun = span(2, 2.5, 4);
        BurnSpan runEndsInside = span(2.5, 3.5, 3);
        BurnSpan startsAsTheRunEnds = span(3.5, 4, 0.5);
        BurnSpan after = span(4, 5, 0.5);
        List<BurnSpan> spans = List.of(before, endsAsTheRunStarts, insideTheRun, runEndsInside, startsAsTheRunEnds, after);

        // The run goes from 02:00 to 03:00; a second one is still going from 04:30 on.
        assertThat(OwnRuns.exclude(spans, List.of(run(2, 3.0))))
                .containsExactly(before, endsAsTheRunStarts, startsAsTheRunEnds, after);
        assertThat(OwnRuns.exclude(spans, List.of(run(2, 3.0), run(4.5, null))))
                .containsExactly(before, endsAsTheRunStarts, startsAsTheRunEnds);
    }

    @Test
    void aRunInsideOneLongSpanDropsThatSpan() {
        BurnSpan long1 = span(0, 6, 3);
        assertThat(OwnRuns.exclude(List.of(long1), List.of(run(2, 2.5)))).isEmpty();
    }

    @Test
    void withoutRunsNothingChanges() {
        List<BurnSpan> spans = List.of(span(0, 1, 1), span(1, 2, 1));
        assertThat(OwnRuns.exclude(spans, List.of())).isSameAs(spans);
    }

    /** Steady 0.5% per hour, plus one hour in which the app's own run burned 10%: the baseline must not see it. */
    @Test
    void theBaselineDoesNotLearnTheBurnOfTheAppsOwnRuns() {
        List<UsageSample> samples = new ArrayList<>();
        double used = 0;
        Instant reset = hours(MONDAY, 168);
        for (int hour = 0; hour <= 48; hour++) {
            samples.add(sample(hours(MONDAY, hour), used, reset));
            used += hour == 20 ? 10.5 : 0.5; // the run happened between 20:00 and 21:00
        }
        ForecastProperties settings = ForecastProperties.defaults(ZoneOffset.UTC);
        List<BurnSpan> all = Cycles.burnSpans(Cycles.split(samples, settings.resetDropPercent(), settings.resetShiftTolerance()));

        List<BurnSpan> owners = OwnRuns.exclude(all, List.of(run(20, 21.0)));

        assertThat(all).hasSize(48);
        assertThat(owners).hasSize(47);
        double learnedRate = owners.stream().mapToDouble(BurnSpan::burnPercent).sum()
                / owners.stream().mapToDouble(BurnSpan::hours).sum();
        assertThat(learnedRate).isCloseTo(0.5, within(1e-9));
        double pollutedRate = all.stream().mapToDouble(BurnSpan::burnPercent).sum() / all.stream().mapToDouble(BurnSpan::hours).sum();
        assertThat(pollutedRate).isGreaterThan(0.7);
    }

    // ---- protected hours ----

    private static final UsageWindow FIVE_HOUR = new UsageWindow("plan.five_hour", "plan", "five_hour", 300, "percent");
    private static final UsageWindow WEEKLY = new UsageWindow("plan.seven_day", "plan", "seven_day", 10080, "percent");
    private static final UsageWindow NO_LENGTH = new UsageWindow("plan.other", "plan", "other", null, "percent");

    @Test
    void protectedHoursApplyOnlyToThePlansLongestWindow() {
        List<UsageWindow> plan = List.of(FIVE_HOUR, WEEKLY, NO_LENGTH);

        assertThat(SpendableRule.forWindow(CLAUDE, WEEKLY, plan)).isEqualTo(CLAUDE);
        assertThat(SpendableRule.forWindow(CLAUDE, FIVE_HOUR, plan)).isEqualTo(new Caution(10, 20, 10, 0));
        assertThat(SpendableRule.forWindow(CLAUDE, NO_LENGTH, plan)).isEqualTo(new Caution(10, 20, 10, 0));

        // The only window with a known length is the longest one, however short it is.
        assertThat(SpendableRule.forWindow(CLAUDE, FIVE_HOUR, List.of(FIVE_HOUR, NO_LENGTH))).isEqualTo(CLAUDE);
        // No window with a known length: nothing is protected.
        assertThat(SpendableRule.forWindow(CLAUDE, NO_LENGTH, List.of(NO_LENGTH))).isEqualTo(new Caution(10, 20, 10, 0));
    }

    /**
     * The bug this fixes: a 5-hour window is never more than 5 hours from its reset, so with
     * {@code protected-hours: 6} it was protected all the time and the plan could never spend.
     */
    @Test
    void aFiveHourWindowIsNoLongerProtectedAllTheTime() {
        ForecastProperties settings = ForecastProperties.defaults(ZoneOffset.UTC);
        ForecastCalculator calculator = new ForecastCalculator(settings, Duration.ofMinutes(15));
        // Two days of 5-hour cycles, 2% per hour, a reading every 30 minutes.
        List<UsageSample> samples = new ArrayList<>();
        Instant now = hours(MONDAY, 48 + 2);
        for (Instant t = MONDAY; !t.isAfter(now); t = t.plus(Duration.ofMinutes(30))) {
            long minutesIntoCycle = Math.floorMod(Duration.between(MONDAY, t).toMinutes(), 300);
            Instant cycleStart = t.minus(Duration.ofMinutes(minutesIntoCycle));
            samples.add(new UsageSample(0, FIVE_HOUR.id(), t, 2.0 * minutesIntoCycle / 60.0, cycleStart.plus(Duration.ofMinutes(300)),
                    com.gleanerdispatch.usage.SampleSource.MANUAL, null));
        }
        List<Cycle> cycles = Cycles.split(samples, settings.resetDropPercent(), settings.resetShiftTolerance());
        List<UsageWindow> plan = List.of(FIVE_HOUR, WEEKLY);

        Forecast planWide = calculator.calculate(FIVE_HOUR, CLAUDE, cycles, Cycles.burnSpans(cycles), now).orElseThrow();
        Forecast fixed = calculator.calculate(FIVE_HOUR, SpendableRule.forWindow(CLAUDE, FIVE_HOUR, plan), cycles,
                Cycles.burnSpans(cycles), now).orElseThrow();

        assertThat(planWide.inProtectedHours()).isTrue();
        assertThat(planWide.spendablePercent()).isEqualTo(0.0);
        assertThat(fixed.status()).isEqualTo(ForecastStatus.OK);
        assertThat(fixed.inProtectedHours()).isFalse();
        assertThat(fixed.spendablePercent()).isGreaterThan(50.0);
    }
}
