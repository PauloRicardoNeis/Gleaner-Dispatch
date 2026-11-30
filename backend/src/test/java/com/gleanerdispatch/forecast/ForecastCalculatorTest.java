package com.gleanerdispatch.forecast;

import static com.gleanerdispatch.forecast.ForecastMathsTest.CLAUDE;
import static com.gleanerdispatch.forecast.ForecastMathsTest.MONDAY;
import static com.gleanerdispatch.forecast.ForecastMathsTest.hours;
import static com.gleanerdispatch.forecast.ForecastMathsTest.sample;
import static com.gleanerdispatch.forecast.ForecastMathsTest.weeks;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.gleanerdispatch.usage.Caution;
import com.gleanerdispatch.usage.UsageSample;
import com.gleanerdispatch.usage.UsageWindow;

/** The whole calculation for one window, including the spec's worked example and the safety rules. */
class ForecastCalculatorTest {

    static final UsageWindow WEEKLY = new UsageWindow("plan.seven_day", "plan", "seven_day", 10080, "percent");
    static final ForecastProperties SETTINGS = ForecastProperties.defaults(ZoneOffset.UTC);

    final ForecastCalculator calculator = new ForecastCalculator(SETTINGS, Duration.ofMinutes(15));

    /** Four past weeks at 0.5% per hour; the fifth week resets Monday 2026-12-07 00:00. */
    static final Instant RESET = hours(MONDAY, 5 * 168.0);
    static final Instant FRIDAY_18 = hours(RESET, -54);

    private Optional<Forecast> calculate(UsageWindow window, Caution caution, List<UsageSample> samples, Instant now) {
        List<Cycle> cycles = Cycles.split(samples, SETTINGS.resetDropPercent(), SETTINGS.resetShiftTolerance());
        return calculator.calculate(window, caution, cycles, Cycles.burnSpans(cycles), now);
    }

    private static List<UsageSample> steadyWeeksThen(UsageSample... current) {
        List<UsageSample> samples = new ArrayList<>(weeks(0.5, 0.5, 0.5, 0.5));
        samples.addAll(List.of(current));
        return samples;
    }

    /**
     * Spec, "Worked example": weekly window of 168 h, Friday 18:00 with 54 h left, 40% used,
     * normal weekend burn about 0.5% per hour, so the expected leftover is 33%, and the
     * reserve is 10 + (20 - 10) x 54 / 168 = about 13%. (The spec's "10th-percentile leftover
     * 22%" comes from made-up week-to-week spread; this history is perfectly steady, so the
     * whole range sits at 33%. The step from 22% to "9% spendable" is checked in
     * ForecastMathsTest.spendableIsTheCautiousLeftoverMinusTheReserve.)
     */
    @Test
    void workedExampleFromTheSpec() {
        Forecast forecast = calculate(WEEKLY, CLAUDE, steadyWeeksThen(sample(FRIDAY_18, 40, RESET)), FRIDAY_18).orElseThrow();

        assertThat(forecast.status()).isEqualTo(ForecastStatus.OK);
        assertThat(forecast.resetsAt()).isEqualTo(RESET);
        assertThat(forecast.usedPercent()).isEqualTo(40.0);
        assertThat(forecast.leftoverP50()).isCloseTo(33.0, within(0.01));
        assertThat(forecast.leftoverP10()).isCloseTo(33.0, within(0.01));
        assertThat(forecast.leftoverAtCaution()).isCloseTo(33.0, within(0.01));
        assertThat(forecast.reservePercent()).isCloseTo(13.21, within(0.01));
        assertThat(forecast.spendablePercent()).isCloseTo(33.0 - 13.21, within(0.02));
        assertThat(forecast.inProtectedHours()).isFalse();
        assertThat(forecast.basisCycles()).isEqualTo(5);
        assertThat(forecast.basisPairs()).isEqualTo(4 * 167);
        assertThat(forecast.basis()).startsWith("baseline from 668 sample pairs");
    }

    @Test
    void protectedLastHoursBlockSpending() {
        Instant sunday19 = hours(RESET, -5);
        Forecast forecast = calculate(WEEKLY, CLAUDE, steadyWeeksThen(sample(sunday19, 70, RESET)), sunday19).orElseThrow();

        assertThat(forecast.status()).isEqualTo(ForecastStatus.OK);
        assertThat(forecast.inProtectedHours()).isTrue();
        assertThat(forecast.leftoverP50()).isCloseTo(27.5, within(0.01));
        assertThat(forecast.spendablePercent()).isEqualTo(0.0);
    }

    @Test
    void coldStartSpendsNothingAndSaysWhy() {
        List<UsageSample> fiveHours = new ArrayList<>();
        for (int hour = 0; hour <= 5; hour++) {
            fiveHours.add(sample(hours(MONDAY, hour), hour, hours(MONDAY, 168)));
        }
        Forecast forecast = calculate(WEEKLY, CLAUDE, fiveHours, hours(MONDAY, 5)).orElseThrow();

        assertThat(forecast.status()).isEqualTo(ForecastStatus.COLD_START);
        assertThat(forecast.spendablePercent()).isEqualTo(0.0);
        assertThat(forecast.basis()).isEqualTo("cold start: 5.0 h of history in 5 sample pair(s), need 24.0 h and 12 pairs");
        assertThat(forecast.leftoverP50()).isNotNull(); // a rough range is still shown
    }

    @Test
    void aSingleReadingGivesNoRangeAtAll() {
        Forecast forecast = calculate(WEEKLY, CLAUDE, List.of(sample(MONDAY, 3, hours(MONDAY, 168))), MONDAY).orElseThrow();

        assertThat(forecast.status()).isEqualTo(ForecastStatus.COLD_START);
        assertThat(forecast.leftoverP10()).isNull();
        assertThat(forecast.leftoverAtCaution()).isNull();
        assertThat(forecast.spendablePercent()).isEqualTo(0.0);
    }

    @Test
    void staleReadingSpendsNothing() {
        List<UsageSample> samples = steadyWeeksThen(sample(FRIDAY_18, 40, RESET));

        Forecast fresh = calculate(WEEKLY, CLAUDE, samples, FRIDAY_18.plus(Duration.ofMinutes(30))).orElseThrow();
        assertThat(fresh.status()).isEqualTo(ForecastStatus.OK);

        Forecast stale = calculate(WEEKLY, CLAUDE, samples, FRIDAY_18.plus(Duration.ofMinutes(31))).orElseThrow();
        assertThat(stale.status()).isEqualTo(ForecastStatus.STALE);
        assertThat(stale.spendablePercent()).isEqualTo(0.0);
        assertThat(stale.basis()).isEqualTo("stale: latest reading is 31 min old, limit 30 min");
    }

    @Test
    void aReadingFromBeforeTheResetIsStaleAndTheNextResetIsInferred() {
        Instant justBefore = RESET.minus(Duration.ofMinutes(10));
        Instant justAfter = RESET.plus(Duration.ofMinutes(5));
        Forecast forecast = calculate(WEEKLY, CLAUDE, steadyWeeksThen(sample(justBefore, 90, RESET)), justAfter).orElseThrow();

        assertThat(forecast.status()).isEqualTo(ForecastStatus.STALE);
        assertThat(forecast.resetsAt()).isEqualTo(hours(RESET, 168));
        assertThat(forecast.spendablePercent()).isEqualTo(0.0);
        assertThat(forecast.basis()).contains("has reset since").contains("inferred");
    }

    @Test
    void resetTimeIsInferredFromAnEarlierCycleWhenTheSourceStopsReportingIt() {
        Forecast forecast = calculate(WEEKLY, CLAUDE, steadyWeeksThen(sample(FRIDAY_18, 40, null)), FRIDAY_18).orElseThrow();

        assertThat(forecast.resetsAt()).isEqualTo(RESET);
        assertThat(forecast.status()).isEqualTo(ForecastStatus.OK);
        assertThat(forecast.basis()).endsWith("; reset time inferred from the window length");
    }

    @Test
    void noForecastWhenTheResetTimeIsUnknown() {
        List<UsageSample> noResetTimes = List.of(sample(MONDAY, 1, null), sample(hours(MONDAY, 1), 2, null));
        assertThat(calculate(WEEKLY, CLAUDE, noResetTimes, hours(MONDAY, 1))).isEmpty();

        // A reset time from an earlier cycle is no help when the window length is unknown.
        UsageWindow unknownLength = new UsageWindow("plan.seven_day", "plan", "seven_day", null, "percent");
        assertThat(calculate(unknownLength, CLAUDE, steadyWeeksThen(sample(FRIDAY_18, 40, null)), FRIDAY_18)).isEmpty();

        assertThat(calculate(WEEKLY, CLAUDE, List.of(), MONDAY)).isEmpty();
    }

    @Test
    void theCautionPercentilePicksThePointInTheRange() {
        List<UsageSample> samples = new ArrayList<>(weeks(0.3, 0.5, 0.3, 0.5));
        samples.add(sample(FRIDAY_18, 40, RESET));

        Forecast careful = calculate(WEEKLY, new Caution(10, 20, 10, 0), samples, FRIDAY_18).orElseThrow();
        Forecast relaxed = calculate(WEEKLY, new Caution(50, 20, 10, 0), samples, FRIDAY_18).orElseThrow();

        assertThat(careful.leftoverAtCaution()).isEqualTo(careful.leftoverP10());
        assertThat(relaxed.leftoverAtCaution()).isEqualTo(relaxed.leftoverP50());
        assertThat(careful.spendablePercent()).isLessThan(relaxed.spendablePercent());
        assertThat(careful.leftoverP10()).isLessThan(careful.leftoverP90());
    }
}
