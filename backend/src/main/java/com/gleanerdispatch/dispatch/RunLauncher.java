package com.gleanerdispatch.dispatch;

import com.gleanerdispatch.backlog.Executor;
import com.gleanerdispatch.backlog.Task;

/**
 * The dispatcher's door to the runner. The dispatcher decides which task goes to which
 * executor; whoever implements this starts the run. The app's implementation is
 * {@link RunnerRunLauncher}, which hands the task to {@link RunService}. If no bean implemented
 * it, a fallback that starts nothing would be used (see {@link RunLauncherFallbackConfiguration}).
 *
 * <p>An implementation must not depend on {@link DispatchService}: the dispatcher looks its
 * launcher up on first use, and a launcher that needs the dispatcher would close a circle.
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
     * @return the id of the run that was started; the dispatcher stores it on its decision
     * @throws RuntimeException when nothing was started; the dispatcher then records the task
     *                          as skipped with the exception's message as the reason
     */
    long launch(Task task, Executor executor);
}
