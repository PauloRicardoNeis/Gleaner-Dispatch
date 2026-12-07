package com.gleanerdispatch.dispatch;

import java.time.Instant;

/**
 * One row of the {@code dispatch_decision} table: what the dispatcher decided about one task
 * in one tick, and why.
 *
 * @param id              database id; 0 until stored
 * @param tick            counts dispatcher passes; all decisions of one pass share it
 * @param taskId          null on an {@link DispatchOutcome#IDLE} row
 * @param taskTitle       the task's title at the time
 * @param executorId      the executor picked for the task; null when no executor had room
 * @param planId          that executor's plan; null when no executor had room
 * @param reason          one plain sentence: why this executor, or why none
 * @param spendableBefore the plan's budget left in this tick just before this task, in percent;
 *                        null when no executor was picked
 * @param estimatePercent the task's estimated cost, in percent of the plan's longest window
 * @param runId           the run this decision started: set on a {@link DispatchOutcome#LAUNCHED}
 *                        row, null on every other row and on rows stored before runs were recorded
 */
public record DispatchDecision(
        long id,
        long tick,
        Instant at,
        DispatchMode mode,
        String taskId,
        String taskTitle,
        String executorId,
        String planId,
        DispatchOutcome decision,
        String reason,
        Double spendableBefore,
        Double estimatePercent,
        Long runId) {

    /** True when the decider picked an executor for the task, whatever happened next. */
    public boolean hasExecutor() {
        return executorId != null;
    }
}
