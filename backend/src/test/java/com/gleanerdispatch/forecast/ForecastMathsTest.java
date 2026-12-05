package com.gleanerdispatch.forecast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.gleanerdispatch.usage.Caution;
import com.gleanerdispatch.usage.SampleSource;
import com.gleanerdispatch.usage.UsageSample;

/** The small building blocks: cycles, the hour-of-week baseline, the range, and the spendable rule. */
class ForecastMathsTest {

    static final Duration TOLERANCE = Duration.ofMinutes(10);
    static final Caution CLAUDE = new Caution(10, 20, 10, 6);

    /** 2026-11-02 is a Monday. */
    static final Instant MONDAY = Instant.parse("2026-11-02T00:00:00Z");

    static UsageSample sample(Instant takenAt, double usedPercent, Instant resetsAt) {
        return new UsageSample(0, "plan.seven_day", takenAt, usedPercent, resetsAt, SampleSource.MANUAL, null);
    }

    static Instant hours(Instant from, double hours) {
        return from.plusSeconds(Math.round(hours * 3600));
    }

    /** Hourly readings for whole weeks from {@link #MONDAY}; week i burns {@code ratesPerHour[i]} every hour. */
    static List<UsageSample> weeks(double... ratesPerHour) {
        List<UsageSample> samples = new ArrayList<>();
        for (int week = 0; week < ratesPerHour.length; week++) {
            Instant start = hours(MONDAY, week * 168.0);
            for (int hour = 0; hour < 168; hour++) {
                samples.add(sample(hours(start, hour), ratesPerHour[week] * hour, hours(start, 168)));
            }
        }
        return samples;
    }

    // ---- Cycles ----

    @Test
    void aChangedResetTimeStartsANewCycle() {
        Instant firstReset = hours(MONDAY, 5);
        Instant secondReset = hours(MONDAY, 10);
        List<Cycle> cycles = Cycles.split(List.of(
                sample(hours(MONDAY, 1), 10, firstReset),
                sample(hours(MONDAY, 2), 20, firstReset.plusSeconds(30)), // a wobble, not a reset
                sample(hours(MONDAY, 6), 18, secondReset),
                sample(hours(MONDAY, 7), 25, secondReset)), 5, TOLERANCE);

        assertThat(cycles).hasSize(2);
        assertThat(cycles.get(0).samples()).hasSize(2);
        assertThat(cycles.get(1).resetsAt()).isEqualTo(secondReset);
    }

    @Test
    void aSharpDropStartsANewCycleButASmallDipDoesNot() {
        List<Cycle> cycles = Cycles.split(List.of(
                sample(hours(MONDAY, 1), 50, null),
                sample(hours(MONDAY, 2), 49, null),  // rounding dip: same cycle, zero burn
                sample(hours(MONDAY, 3), 60, null),
                sample(hours(MONDAY, 4), 2, null),   // reset
                sample(hours(MONDAY, 5), 6, null)), 5, TOLERANCE);

        assertThat(cycles).hasSize(2);
        assertThat(cycles.get(0).burnSpans()).extracting(BurnSpan::burnPercent).containsExactly(0.0, 11.0);
        assertThat(cycles.get(1).burnSpans()).extracting(BurnSpan::burnPercent).containsExactly(4.0);
    }

    @Test
    void passingTheKnownResetTimeStartsANewCycle() {
        Instant reset = hours(MONDAY, 5);
        List<Cycle> cycles = Cycles.split(List.of(
                sample(hours(MONDAY, 3), 3, reset),
                sample(hours(MONDAY, 4), 4, null),
                sample(hours(MONDAY, 5), 4, null),   // exactly at the reset: already the next cycle
                sample(hours(MONDAY, 6), 5, null)), 5, TOLERANCE);

        assertThat(cycles).hasSize(2);
        assertThat(cycles.get(0).resetsAt()).isEqualTo(reset);
        assertThat(cycles.get(1).resetsAt()).isNull();
        assertThat(Cycles.burnSpans(cycles)).hasSize(2); // no span across the reset
    }

    // ---- BurnBaseline ----

    @Test
    void baselineLearnsARatePerHourOfTheWeek() {
        // Two Mondays: 00:00-01:00 burns 2% then 4%; 01:00-02:00 burns 1% both times.
        List<BurnSpan> spans = new ArrayList<>();
        for (int week = 0; week < 2; week++) {
            Instant monday = hours(MONDAY, week * 168.0);
            spans.add(new BurnSpan(monday, hours(monday, 1), week == 0 ? 2 : 4));
            spans.add(new BurnSpan(hours(monday, 1), hours(monday, 2), 1));
        }
        BurnBaseline baseline = BurnBaseline.learn(spans, ZoneOffset.UTC);

        assertThat(baseline.ratePerHour(0)).isEqualTo(3.0);
        assertThat(baseline.ratePerHour(1)).isEqualTo(1.0);
        assertThat(baseline.overallRatePerHour()).isEqualTo(2.0);
        // Tuesday 10:00 was never observed: fall back to the overall average.
        assertThat(baseline.ratePerHour(24 + 10)).isEqualTo(2.0);
        // Monday 00:30 to 02:00 = half an hour at 3 plus an hour at 1.
        assertThat(baseline.expectedBurn(hours(MONDAY, 0.5), hours(MONDAY, 2))).isCloseTo(2.5, within(1e-9));
    }

    @Test
    void baselineSpreadsALongSpanOverTheHoursItTouchesAndUsesTheZone() {
        // 6% between Monday 00:30 and 03:30 UTC = 2% per hour, in four clock hours.
        BurnBaseline utc = BurnBaseline.learn(List.of(new BurnSpan(hours(MONDAY, 0.5), hours(MONDAY, 3.5), 6)), ZoneOffset.UTC);
        assertThat(utc.expectedBurn(hours(MONDAY, 1), hours(MONDAY, 3))).isCloseTo(4.0, within(1e-9));

        // In Sao Paulo (UTC-3) the same span is Sunday 21:30 to Monday 00:30.
        ZoneId saoPaulo = ZoneId.of("America/Sao_Paulo");
        BurnBaseline local = BurnBaseline.learn(List.of(
                new BurnSpan(hours(MONDAY, 0.5), hours(MONDAY, 3.5), 6),
                new BurnSpan(hours(MONDAY, 168.5), hours(MONDAY, 171.5), 6)), saoPaulo);
        assertThat(BurnBaseline.bucketOf(hours(MONDAY, 1).atZone(saoPaulo))).isEqualTo(6 * 24 + 22);
        assertThat(local.ratePerHour(6 * 24 + 22)).isCloseTo(2.0, within(1e-9)); // Sunday 22:00, seen 2 x 1 h
    }

    // ---- SpendableRule ----

    @Test
    void reserveShrinksFromTheStartReserveToTheFloor() {
        assertThat(SpendableRule.reserve(CLAUDE, 168, 168.0)).isEqualTo(20.0);
        assertThat(SpendableRule.reserve(CLAUDE, 54, 168.0)).isCloseTo(13.21, within(0.01));
        assertThat(SpendableRule.reserve(CLAUDE, 12, 168.0)).isCloseTo(10.71, within(0.01));
        assertThat(SpendableRule.reserve(CLAUDE, 0, 168.0)).isEqualTo(10.0);
        // Unknown window length: keep the full start reserve.
        assertThat(SpendableRule.reserve(CLAUDE, 12, null)).isEqualTo(20.0);
    }

    /** The spec's worked example: p10 leftover 22%, 54 h left of 168 h, reserve about 13%, so about 9% spendable. */
    @Test
    void spendableIsTheCautiousLeftoverMinusTheReserve() {
        assertThat(SpendableRule.spendable(CLAUDE, 22, 54, 168.0)).isCloseTo(8.79, within(0.01));
        // Sunday 12:00 in the same example: p10 leftover 20%, reserve about 11%, another 9% spendable.
        assertThat(SpendableRule.spendable(CLAUDE, 20, 12, 168.0)).isCloseTo(9.29, within(0.01));
        assertThat(SpendableRule.spendable(CLAUDE, 5, 54, 168.0)).isEqualTo(0.0);
    }

    @Test
    void nothingIsSpendableInTheProtectedLastHours() {
        assertThat(SpendableRule.inProtectedHours(CLAUDE, 6.5)).isFalse();
        assertThat(SpendableRule.inProtectedHours(CLAUDE, 6)).isTrue();
        assertThat(SpendableRule.spendable(CLAUDE, 50, 5, 168.0)).isEqualTo(0.0);
        // protected-hours 0 switches the rule off, even at the reset itself.
        Caution relaxed = new Caution(50, 5, 0, 0);
        assertThat(SpendableRule.inProtectedHours(relaxed, 0)).isFalse();
        assertThat(SpendableRule.spendable(relaxed, 50, 0, 24.0)).isEqualTo(50.0);
    }

    // ---- LeftoverProjector ----

    private static LeftoverRange project(List<UsageSample> samples, double usedNow, Instant now, Instant resetsAt) {
        List<BurnSpan> history = Cycles.burnSpans(Cycles.split(samples, 5, TOLERANCE));
        return LeftoverProjector.project(BurnBaseline.learn(history, ZoneOffset.UTC), history, usedNow, now, resetsAt, 25);
    }

    @Test
    void steadyHistoryGivesAPointForecast() {
        Instant reset = hours(MONDAY, 5 * 168.0);
        LeftoverRange range = project(weeks(0.5, 0.5, 0.5, 0.5), 40, hours(reset, -54), reset);

        assertThat(range.expectedBurn()).isCloseTo(27.0, within(1e-6));
        assertThat(range.p10()).isCloseTo(33.0, within(1e-6));
        assertThat(range.p50()).isCloseTo(33.0, within(1e-6));
        assertThat(range.p90()).isCloseTo(33.0, within(1e-6));
    }

    @Test
    void unevenWeeksGiveARangeThatNarrowsTowardTheReset() {
        // Light and heavy weeks alternate: 0.3 and 0.5 percent per hour, 0.4 on average.
        List<UsageSample> samples = weeks(0.3, 0.5, 0.3, 0.5, 0.3, 0.5);
        Instant reset = hours(MONDAY, 7 * 168.0);

        LeftoverRange far = project(samples, 40, hours(reset, -54), reset);
        // Expected burn 0.4 x 54 = 21.6; a heavy week burns 5.4 more, a light week 5.4 less.
        assertThat(far.p10()).isCloseTo(60 - 21.6 - 5.4, within(0.5));
        assertThat(far.p90()).isCloseTo(60 - 21.6 + 5.4, within(0.5));
        assertThat(far.p50()).isBetween(far.p10(), far.p90());
        assertThat(far.atCaution()).isBetween(far.p10(), far.p50()); // 25th percentile
        assertThat(far.spanHours()).isEqualTo(54);

        LeftoverRange near = project(samples, 40, hours(reset, -2), reset);
        assertThat(near.p90() - near.p10()).isLessThan(far.p90() - far.p10()).isLessThan(1.0);

        LeftoverRange atReset = project(samples, 40, reset, reset);
        assertThat(List.of(atReset.p10(), atReset.p50(), atReset.p90())).containsOnly(60.0);
    }

    @Test
    void leftoverStaysBetweenZeroAndWhatIsUnusedNow() {
        List<UsageSample> samples = weeks(0.3, 0.5, 0.3, 0.5);
        Instant reset = hours(MONDAY, 5 * 168.0);

        LeftoverRange nearlyFull = project(samples, 95, hours(reset, -54), reset);
        assertThat(nearlyFull.p10()).isEqualTo(0.0);
        assertThat(nearlyFull.p90()).isEqualTo(0.0);

        LeftoverRange quiet = project(weeks(0, 0, 0, 0), 30, hours(reset, -54), reset);
        assertThat(quiet.p90()).isEqualTo(70.0);
        assertThat(quiet.p10()).isEqualTo(70.0);
    }

    @Test
    void shortHistoryUsesAShorterFrameScaledUp() {
        // 20 hours of history, 54 hours to go: frames of 10 h (half the history), scaled by 5.4.
        List<UsageSample> samples = new ArrayList<>();
        Instant reset = hours(MONDAY, 168);
        double used = 0;
        for (int hour = 0; hour <= 20; hour++) {
            samples.add(sample(hours(MONDAY, hour), used, reset));
            used += hour % 2 == 0 ? 0.2 : 0.6;
        }
        LeftoverRange range = project(samples, used, hours(MONDAY, 20), hours(MONDAY, 74));

        assertThat(range.spanHours()).isEqualTo(10);
        assertThat(range.pastSpans()).isGreaterThan(5);
        assertThat(range.p10()).isLessThanOrEqualTo(range.p50());
        assertThat(range.p50()).isLessThanOrEqualTo(range.p90());
    }

    @Test
    void quantileInterpolatesBetweenNeighbours() {
        double[] values = { 4, 1, 3, 2, 5 };
        assertThat(LeftoverProjector.quantile(values, 0)).isEqualTo(1.0);
        assertThat(LeftoverProjector.quantile(values, 50)).isEqualTo(3.0);
        assertThat(LeftoverProjector.quantile(values, 90)).isCloseTo(4.6, within(1e-9));
        assertThat(LeftoverProjector.quantile(new double[0], 50)).isEqualTo(0.0);
    }
}
