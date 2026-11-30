package com.gleanerdispatch.dispatch;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import com.gleanerdispatch.dispatch.PlanBudget.WindowBudget;
import com.gleanerdispatch.forecast.Forecast;
import com.gleanerdispatch.forecast.ForecastStatus;
import com.gleanerdispatch.usage.UsageWindow;

/**
 * Turns the window forecasts of one plan into one budget for the dispatcher. No database and
 * no Spring in here.
 *
 * <p>A task's estimated cost is a share of the plan's longest window (the weekly one), so the
 * budget is the spendable amount of that window. Every shorter window (the 5-hour cap) is a
 * gate: it must have a trusted forecast, be outside its protected hours and have at least
 * {@code shortWindowMinSpendable} percent spendable. A window with unknown length counts as
 * short. If any window has no forecast, or one that is cold-start, stale or too old, the
 * budget is 0. If no window has a known length there is no "longest": all are gates and the
 * budget is the smallest spendable amount among them.
 */
public final class PlanBudgetRule {

    private PlanBudgetRule() {
    }

    /**
     * @param windows                 the plan's windows
     * @param latestForecast          the newest forecast of a window id, if any
     * @param shortWindowMinSpendable the least a shorter window must have spendable, in percent
     * @param oldestAllowed           a forecast computed before this moment is too old to act on
     */
    public static PlanBudget budget(String planId, List<UsageWindow> windows,
            Function<String, Optional<Forecast>> latestForecast, double shortWindowMinSpendable, Instant oldestAllowed) {
        if (windows.isEmpty()) {
            return new PlanBudget(planId, 0, "the plan has no usage windows", List.of());
        }
        UsageWindow longest = windows.stream()
                .filter(window -> window.lengthMinutes() != null)
                .max(Comparator.comparingInt(UsageWindow::lengthMinutes)
                        // On a tie the first id wins, so the choice is the same on every tick.
                        .thenComparing(UsageWindow::id, Comparator.reverseOrder()))
                .orElse(null);

        List<WindowBudget> views = new ArrayList<>();
        String blockedBy = null;
        double smallest = Double.MAX_VALUE;
        double ofLongest = 0;
        for (UsageWindow window : windows) {
            boolean isLongest = longest != null && window.id().equals(longest.id());
            Forecast forecast = latestForecast.apply(window.id()).orElse(null);
            String problem = problem(forecast, oldestAllowed);
            if (problem == null && !isLongest && forecast.spendablePercent() < shortWindowMinSpendable) {
                problem = "only %s%% spendable, below the %s%% a shorter window must have".formatted(
                        Percent.text(forecast.spendablePercent()), Percent.text(shortWindowMinSpendable));
            }
            String note;
            if (problem != null) {
                note = problem;
                if (blockedBy == null) {
                    blockedBy = "window %s: %s".formatted(window.id(), problem);
                }
            } else {
                note = (isLongest ? "sets the budget: %s%% spendable" : "open: %s%% spendable")
                        .formatted(Percent.text(forecast.spendablePercent()));
                smallest = Math.min(smallest, forecast.spendablePercent());
                if (isLongest) {
                    ofLongest = forecast.spendablePercent();
                }
            }
            views.add(new WindowBudget(window.id(), window.kind(), window.lengthMinutes(), isLongest, problem == null,
                    note, forecast));
        }
        if (blockedBy != null) {
            return new PlanBudget(planId, 0, blockedBy, views);
        }
        if (longest == null) {
            return new PlanBudget(planId, smallest,
                    "no window has a known length, so the tightest window sets the budget", views);
        }
        return new PlanBudget(planId, ofLongest, "spendable amount of window " + longest.id(), views);
    }

    /** Why this forecast lets no work through, or null when it can be trusted. */
    private static String problem(Forecast forecast, Instant oldestAllowed) {
        if (forecast == null) {
            return "no forecast yet";
        }
        if (forecast.computedAt().isBefore(oldestAllowed)) {
            return "the latest forecast is too old";
        }
        if (forecast.status() == ForecastStatus.COLD_START) {
            return "cold start: too little history to forecast";
        }
        if (forecast.status() != ForecastStatus.OK) {
            return "the latest usage reading is stale";
        }
        if (forecast.inProtectedHours()) {
            return "inside the protected hours before its reset";
        }
        return null;
    }
}
