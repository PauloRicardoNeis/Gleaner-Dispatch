package com.gleanerdispatch.dispatch;

import java.util.List;

import com.gleanerdispatch.forecast.Forecast;

/**
 * How much of one plan the dispatcher may hand out right now, and the window forecasts that
 * number rests on. Worked out by {@link PlanBudgetRule}.
 *
 * @param budgetPercent percent of the plan's longest window; 0 when the plan gets no work
 * @param reason        one plain sentence: where the number comes from, or what blocks the plan
 * @param windows       every window of the plan, by id
 */
public record PlanBudget(String planId, double budgetPercent, String reason, List<WindowBudget> windows) {

    /**
     * One window's part in the plan's budget.
     *
     * @param lengthMinutes window length, or null when unknown
     * @param longest       true for the window the budget is measured in
     * @param open          true when this window lets work through
     * @param note          why it is open or closed
     * @param forecast      the window's latest forecast, or null if it has none
     */
    public record WindowBudget(String windowId, String kind, Integer lengthMinutes, boolean longest, boolean open,
            String note, Forecast forecast) {
    }
}
