package com.gleanerdispatch.dispatch;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.gleanerdispatch.forecast.Forecast;
import com.gleanerdispatch.forecast.ForecastStatus;
import com.gleanerdispatch.usage.UsageWindow;

/** How window forecasts become one plan budget, without Spring or a database. */
class PlanBudgetRuleTest {

    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");
    private static final Instant OLDEST_ALLOWED = NOW.minus(Duration.ofMinutes(30));

    private static final UsageWindow FIVE_HOUR = new UsageWindow("claude-max.five_hour", "claude-max", "five_hour", 300, "percent");
    private static final UsageWindow WEEK = new UsageWindow("claude-max.seven_day", "claude-max", "seven_day", 10080, "percent");
    private static final UsageWindow SONNET = new UsageWindow("claude-max.seven_day_sonnet", "claude-max", "seven_day_sonnet", null, "percent");

    private final Map<String, Forecast> forecasts = new HashMap<>();

    @Test
    void theBudgetIsTheLongestWindowsSpendableWhenTheShortOnesAreOpen() {
        forecasts.put(WEEK.id(), forecast(WEEK, 9, ForecastStatus.OK, false, NOW));
        forecasts.put(FIVE_HOUR.id(), forecast(FIVE_HOUR, 60, ForecastStatus.OK, false, NOW));

        PlanBudget budget = budget(FIVE_HOUR, WEEK);

        // Not the 60% of the short window, and not cut down by it either: costs are a share of the week.
        assertThat(budget.budgetPercent()).isEqualTo(9.0);
        assertThat(budget.reason()).isEqualTo("spendable amount of window claude-max.seven_day");
        assertThat(budget.windows()).extracting(PlanBudget.WindowBudget::longest).containsExactly(false, true);
        assertThat(budget.windows()).extracting(PlanBudget.WindowBudget::open).containsExactly(true, true);
        assertThat(budget.windows().get(1).forecast()).isSameAs(forecasts.get(WEEK.id()));
    }

    @Test
    void aShortWindowBelowTheMinimumClosesThePlan() {
        forecasts.put(WEEK.id(), forecast(WEEK, 9, ForecastStatus.OK, false, NOW));
        forecasts.put(FIVE_HOUR.id(), forecast(FIVE_HOUR, 9.9, ForecastStatus.OK, false, NOW));

        PlanBudget budget = budget(FIVE_HOUR, WEEK);

        assertThat(budget.budgetPercent()).isEqualTo(0.0);
        assertThat(budget.reason()).isEqualTo(
                "window claude-max.five_hour: only 9.9% spendable, below the 10% a shorter window must have");
        assertThat(budget.windows()).extracting(PlanBudget.WindowBudget::open).containsExactly(false, true);

        // Exactly the minimum is enough. The longest window itself needs no minimum.
        forecasts.put(FIVE_HOUR.id(), forecast(FIVE_HOUR, 10, ForecastStatus.OK, false, NOW));
        forecasts.put(WEEK.id(), forecast(WEEK, 2, ForecastStatus.OK, false, NOW));
        assertThat(budget(FIVE_HOUR, WEEK).budgetPercent()).isEqualTo(2.0);
    }

    @Test
    void theProtectedHoursOfTheLongestWindowCloseThePlan() {
        forecasts.put(WEEK.id(), forecast(WEEK, 0, ForecastStatus.OK, true, NOW));
        forecasts.put(FIVE_HOUR.id(), forecast(FIVE_HOUR, 60, ForecastStatus.OK, false, NOW));

        assertThat(budget(FIVE_HOUR, WEEK).budgetPercent()).isEqualTo(0.0);
        assertThat(budget(FIVE_HOUR, WEEK).reason())
                .isEqualTo("window claude-max.seven_day: inside the protected hours before its reset");
    }

    @Test
    void protectedHoursNeverApplyToAShorterWindow() {
        // A forecast from before the rule changed may still carry the flag on a short window; it is ignored.
        forecasts.put(WEEK.id(), forecast(WEEK, 9, ForecastStatus.OK, false, NOW));
        forecasts.put(FIVE_HOUR.id(), forecast(FIVE_HOUR, 60, ForecastStatus.OK, true, NOW));
        forecasts.put(SONNET.id(), forecast(SONNET, 30, ForecastStatus.OK, true, NOW));

        PlanBudget budget = budget(FIVE_HOUR, WEEK, SONNET);

        assertThat(budget.budgetPercent()).isEqualTo(9.0);
        assertThat(budget.windows()).extracting(PlanBudget.WindowBudget::open).containsExactly(true, true, true);
    }

    @Test
    void anyWindowWithoutATrustedForecastClosesThePlan() {
        forecasts.put(WEEK.id(), forecast(WEEK, 9, ForecastStatus.OK, false, NOW));
        assertThat(budget(FIVE_HOUR, WEEK).reason()).isEqualTo("window claude-max.five_hour: no forecast yet");
        assertThat(budget(FIVE_HOUR, WEEK).budgetPercent()).isEqualTo(0.0);

        forecasts.put(FIVE_HOUR.id(), forecast(FIVE_HOUR, 0, ForecastStatus.COLD_START, false, NOW));
        assertThat(budget(FIVE_HOUR, WEEK).reason()).contains("cold start");
        assertThat(budget(FIVE_HOUR, WEEK).budgetPercent()).isEqualTo(0.0);

        forecasts.put(FIVE_HOUR.id(), forecast(FIVE_HOUR, 0, ForecastStatus.STALE, false, NOW));
        assertThat(budget(FIVE_HOUR, WEEK).reason()).contains("stale");
        assertThat(budget(FIVE_HOUR, WEEK).budgetPercent()).isEqualTo(0.0);

        // A good forecast that stopped being refreshed is no better.
        forecasts.put(FIVE_HOUR.id(), forecast(FIVE_HOUR, 60, ForecastStatus.OK, false, NOW.minus(Duration.ofMinutes(45))));
        assertThat(budget(FIVE_HOUR, WEEK).reason()).contains("too old");
        assertThat(budget(FIVE_HOUR, WEEK).budgetPercent()).isEqualTo(0.0);

        // The same goes for the longest window.
        forecasts.put(FIVE_HOUR.id(), forecast(FIVE_HOUR, 60, ForecastStatus.OK, false, NOW));
        forecasts.put(WEEK.id(), forecast(WEEK, 0, ForecastStatus.COLD_START, false, NOW));
        assertThat(budget(FIVE_HOUR, WEEK).budgetPercent()).isEqualTo(0.0);
        assertThat(budget(FIVE_HOUR, WEEK).reason()).startsWith("window claude-max.seven_day: cold start");
    }

    @Test
    void aWindowOfUnknownLengthCountsAsShort() {
        forecasts.put(WEEK.id(), forecast(WEEK, 9, ForecastStatus.OK, false, NOW));
        forecasts.put(SONNET.id(), forecast(SONNET, 5, ForecastStatus.OK, false, NOW));
        assertThat(budget(WEEK, SONNET).budgetPercent()).isEqualTo(0.0);

        forecasts.put(SONNET.id(), forecast(SONNET, 30, ForecastStatus.OK, false, NOW));
        assertThat(budget(WEEK, SONNET).budgetPercent()).isEqualTo(9.0);
    }

    @Test
    void whenNoLengthIsKnownTheTightestWindowSetsTheBudget() {
        UsageWindow other = new UsageWindow("claude-max.other", "claude-max", "other", null, "percent");
        forecasts.put(SONNET.id(), forecast(SONNET, 30, ForecastStatus.OK, false, NOW));
        forecasts.put(other.id(), forecast(other, 12, ForecastStatus.OK, false, NOW));

        assertThat(budget(SONNET, other).budgetPercent()).isEqualTo(12.0);
        assertThat(budget(SONNET, other).windows()).noneMatch(PlanBudget.WindowBudget::longest);
    }

    @Test
    void aPlanWithoutWindowsHasNoBudget() {
        assertThat(budget().budgetPercent()).isEqualTo(0.0);
        assertThat(budget().reason()).isEqualTo("the plan has no usage windows");
    }

    private PlanBudget budget(UsageWindow... windows) {
        return PlanBudgetRule.budget("claude-max", List.of(windows), id -> Optional.ofNullable(forecasts.get(id)), 10,
                OLDEST_ALLOWED);
    }

    private static Forecast forecast(UsageWindow window, double spendable, ForecastStatus status, boolean inProtectedHours,
            Instant computedAt) {
        return new Forecast(1, window.id(), computedAt, NOW.plus(Duration.ofHours(3)), 40, 22.0, 33.0, 40.0, 10, 22.0, 13,
                spendable, inProtectedHours, status, "test", 100, 200, 3, null, null);
    }
}
