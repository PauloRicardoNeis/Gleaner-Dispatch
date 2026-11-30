package com.gleanerdispatch.dispatch;

import java.time.Instant;
import java.util.List;

/**
 * The dispatcher at a glance, for {@code GET /api/dispatch}.
 *
 * @param paused         true when the "pause everything" switch is on
 * @param pause          that switch's details, or null when it is off
 * @param lastDecisionAt when the dispatcher last ran, or null if it never has
 * @param decisions      what it decided in that last pass, in the order tasks were looked at
 */
public record DispatchStatus(DispatchMode mode, boolean paused, Pause pause, Instant lastDecisionAt,
        List<PlanDispatch> plans, List<DispatchDecision> decisions) {

    /**
     * One plan as the dispatcher sees it right now.
     *
     * @param paused        true when the plan gets no new work: its own pause, or "pause everything"
     * @param pause         the plan's own pause, or null
     * @param busy          true while a run on this plan is in progress
     * @param budgetPercent what the dispatcher may hand out on this plan now, before looking at pauses
     * @param budgetReason  where that number comes from, or what blocks the plan
     * @param windows       the window forecasts behind the budget
     */
    public record PlanDispatch(String planId, String name, boolean paused, Pause pause, boolean busy,
            double budgetPercent, String budgetReason, List<PlanBudget.WindowBudget> windows) {
    }
}
