package com.gleanerdispatch.dispatch;

import java.time.Instant;
import java.util.List;

import com.gleanerdispatch.runner.RunStatus;

/**
 * One attempt to do a task on an executor, as stored in the {@code run} table. A task can
 * have many runs (a retry after a failure, every run of an evergreen template).
 *
 * @param planId         the plan whose quota this run spends
 * @param createdAt      when the run was handed to the runner
 * @param startedAt      when the runner began working on it; null while it is queued
 * @param endedAt        null while the run is active
 * @param usageBefore    the plan's windows when the run was created
 * @param usageAfter     the same when it ended; null while the run is active
 * @param message        the outcome in one or two sentences; null while the run is active
 * @param resultLink     pull request URL, branch name or outbox file; null when nothing was delivered
 * @param branch         the branch that holds the work (code tasks)
 * @param worktreePath   the folder the agent worked in (code tasks). It is removed after a
 *                       successful delivery and kept after a failure; the message says which
 * @param transcriptPath the audit trail: everything the agent printed, one JSON object per line
 * @param exitCode       of the agent's process, or null when it never ran or was killed
 * @param prompt         the prompt exactly as it was sent
 * @param estimatePercent   what the run was expected to cost when it started, in percent of
 *                          {@code costWindowId}; the 1.5x stop is measured against it. Null
 *                          for runs from before this was recorded
 * @param actualCostPercent how much {@code costWindowId} rose between the reading before and
 *                          the reading after the run; null when that could not be measured
 * @param costWindowId      the plan's longest window, which both numbers are a percentage
 *                          of; null when no window of the plan has a known length
 * @param trigger           how the run was started: by the dispatcher or by hand; null for
 *                          runs from before this was recorded
 */
public record Run(
        long id,
        String taskId,
        String executorId,
        String planId,
        RunStatus status,
        Instant createdAt,
        Instant startedAt,
        Instant endedAt,
        List<WindowUsage> usageBefore,
        List<WindowUsage> usageAfter,
        String message,
        String resultLink,
        String branch,
        String worktreePath,
        String transcriptPath,
        Integer exitCode,
        String prompt,
        Double estimatePercent,
        Double actualCostPercent,
        String costWindowId,
        RunTrigger trigger) {

    /**
     * How full one usage window was, copied from its latest reading. Stored with the run so the
     * cost of a run can be worked out later, even after old readings are gone.
     *
     * @param usedPercent 0 to 100, or null when the window had no reading yet
     * @param takenAt     when that reading was taken, or null. Normally seconds before the run
     *                    started or after it ended; older when the plan has no working collector
     */
    public record WindowUsage(String windowId, Double usedPercent, Instant takenAt) {
    }
}
