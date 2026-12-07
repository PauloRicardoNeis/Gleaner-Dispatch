package com.gleanerdispatch.dispatch;

import org.springframework.stereotype.Component;

import com.gleanerdispatch.backlog.Executor;
import com.gleanerdispatch.backlog.Task;

/**
 * The real {@link RunLauncher}: what the dispatcher picks in live mode is handed to
 * {@link RunService}, which starts the run on the runner. Because this bean exists, the
 * "runner not connected" fallback in {@link RunLauncherFallbackConfiguration} is not created.
 *
 * <p>{@code RunService.start} refuses with an exception when the plan already has an active
 * run or the task is no longer {@code ready}; the dispatcher records that message as the
 * reason the task was skipped.
 *
 * <p>This class depends on {@link RunService} only, never on {@link DispatchService}, so there
 * is no circle between the dispatcher and its launcher.
 */
@Component
public class RunnerRunLauncher implements RunLauncher {

    private final RunService runs;

    public RunnerRunLauncher(RunService runs) {
        this.runs = runs;
    }

    @Override
    public boolean isPlanBusy(String planId) {
        return runs.hasActiveRun(planId);
    }

    @Override
    public long launch(Task task, Executor executor) {
        return runs.start(task, executor).id();
    }
}
