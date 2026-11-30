package com.gleanerdispatch.dispatch;

import com.gleanerdispatch.backlog.Executor;
import com.gleanerdispatch.backlog.Task;

/**
 * The dispatcher's door to the runner. The dispatcher decides which task goes to which
 * executor; whoever implements this starts the run. If no bean implements it, a fallback that
 * starts nothing is used (see {@link RunLauncherFallbackConfiguration}).
 */
public interface RunLauncher {

    /**
     * True while a run that spends this plan's quota is in progress. The dispatcher asks on
     * every tick, in both modes, and gives a busy plan no new task (one run per plan at a time).
     */
    boolean isPlanBusy(String planId);

    /**
     * Starts a run of the task on the executor and returns without waiting for it to finish.
     * Only called in live mode, at most once per plan per tick, for a task that is
     * {@code ready}. The launcher marks the task {@code running}
     * ({@code BacklogService.markRunning}) and reports the plan as busy until the run ends.
     *
     * @throws RuntimeException when nothing was started; the dispatcher then records the task
     *                          as skipped with the exception's message as the reason
     */
    void launch(Task task, Executor executor);
}
