package com.gleanerdispatch.dispatch;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.gleanerdispatch.backlog.BacklogService;
import com.gleanerdispatch.backlog.EnumText;
import com.gleanerdispatch.backlog.Executor;
import com.gleanerdispatch.backlog.Task;
import com.gleanerdispatch.backlog.TaskConflictException;
import com.gleanerdispatch.backlog.TaskNotFoundException;
import com.gleanerdispatch.dispatch.Run.WindowUsage;
import com.gleanerdispatch.runner.RunJob;
import com.gleanerdispatch.runner.RunListener;
import com.gleanerdispatch.runner.RunPaths;
import com.gleanerdispatch.runner.RunResult;
import com.gleanerdispatch.runner.RunStatus;
import com.gleanerdispatch.runner.Runner;
import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.store.RunRepository;
import com.gleanerdispatch.usage.UsageSample;
import com.gleanerdispatch.usage.UsageService;

/**
 * The control plane's side of a run: it keeps the {@code run} table and the task's status in
 * step with what the {@link Runner} reports. The runner does the work; this class only writes
 * down what was asked and what happened.
 *
 * <pre>
 * start():    task ready -> running,  run row "queued",  event run_started,  job handed to the runner
 * runner:     "started"  -> run row "running"
 * runner:     "finished" -> run row succeeded | failed | timed_out | cancelled,
 *                           task done (or failed),  event run_finished
 * </pre>
 *
 * Two rules are enforced here and nowhere else: a plan has at most one active run, and a run
 * left "running" by a previous process is closed on startup (the agent died with that process).
 */
@Service
public class RunService {

    private static final Logger log = LoggerFactory.getLogger(RunService.class);

    private final RunRepository runs;
    private final BacklogService backlog;
    private final UsageService usage;
    private final EventRepository events;
    private final Runner runner;
    private final TransactionTemplate transaction;
    private final Clock clock;

    /** What the runner calls back. Both calls arrive on a runner thread. */
    private final RunListener listener = new RunListener() {

        @Override
        public void started(long runId) {
            runs.markRunning(runId, clock.instant());
        }

        @Override
        public void finished(long runId, RunResult result) {
            close(runId, result);
        }
    };

    public RunService(RunRepository runs, BacklogService backlog, UsageService usage, EventRepository events,
            Runner runner, TransactionTemplate transaction, Clock clock) {
        this.runs = runs;
        this.backlog = backlog;
        this.usage = usage;
        this.events = events;
        this.runner = runner;
        this.transaction = transaction;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- starting

    /**
     * Starts a run of the task on the executor and returns at once; the work goes on in the
     * background. Whether the plan has quota to spare is the caller's business, not checked here.
     *
     * @throws RunConflictException  when the executor's plan already has an active run
     * @throws TaskConflictException when the task is not {@code ready}
     */
    public Run start(Task task, Executor executor) {
        return start(task, executor, "dispatched");
    }

    /**
     * The owner's manual trigger: runs a task now, without asking the forecast. The task must
     * still be {@code ready} and the plan free.
     *
     * @param executorId the executor to use, or null for the first one in the task's route
     * @throws TaskNotFoundException    when there is no such task
     * @throws IllegalArgumentException when there is no such executor
     * @throws RunConflictException     when the route has no executor or the plan is busy
     * @throws TaskConflictException    when the task is not {@code ready}
     */
    public Run runNow(String taskId, String executorId) {
        Task task = backlog.get(taskId);
        Executor executor;
        if (executorId != null && !executorId.isBlank()) {
            executor = backlog.executors().stream()
                    .filter(e -> e.id().equals(executorId))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Unknown executor '%s'. Known executors: %s."
                            .formatted(executorId, backlog.executors().stream().map(Executor::id).toList())));
        } else {
            executor = backlog.route(task.routeId()).executors().stream()
                    .findFirst()
                    .orElseThrow(() -> new RunConflictException(
                            "Route '%s' has no executor to run task '%s' on.".formatted(task.routeId(), taskId)));
        }
        return start(task, executor, "run-now");
    }

    private synchronized Run start(Task task, Executor executor, String trigger) {
        List<Run> busy = runs.findActiveByPlan(executor.planId());
        if (!busy.isEmpty()) {
            throw new RunConflictException("Plan '%s' already has an active run (run %d, task '%s'). One run per plan at a time."
                    .formatted(executor.planId(), busy.get(0).id(), busy.get(0).taskId()));
        }
        Instant now = clock.instant();
        // One transaction: either the task is running and has its run row, or nothing changed.
        RunJob job = transaction.execute(status -> {
            backlog.markRunning(task.id());
            long id = runs.insert(task.id(), executor.id(), executor.planId(), now, usageOf(executor.planId()), task.prompt());
            RunPaths paths = runner.pathsFor(id, task.id());
            boolean code = task.workspace() != null && task.delivery().isForCode();
            String branch = code ? "gleaner/" + task.id() + "-" + id : null;
            runs.setWorkplace(id, branch, code ? paths.worktree().toString() : null, paths.transcript().toString());
            events.append(now, "run_started", "Run %d: task '%s' on %s (plan %s), %s"
                    .formatted(id, task.id(), executor.id(), executor.planId(), trigger));
            return new RunJob(id, task.id(), task.title(), task.kind(), task.prompt(),
                    task.workspace() != null ? task.workspace().repo() : null,
                    task.workspace() != null ? task.workspace().baseBranch() : null,
                    task.delivery(), branch, Duration.ofMinutes(task.estimate().maxMinutes()),
                    executor.id(), executor.type(), executor.model(), paths);
        });
        log.info("Run {} started: task '{}' on {} ({})", job.runId(), task.id(), executor.id(), trigger);
        try {
            runner.submit(job, listener);
        } catch (RuntimeException e) {
            close(job.runId(), RunResult.failed("The runner did not accept the job: " + e.getMessage()));
        }
        return runs.findById(job.runId()).orElseThrow();
    }

    // ---------------------------------------------------------------- reading

    /** True while the plan has a run that is queued or running. The dispatcher starts nothing on such a plan. */
    public boolean hasActiveRun(String planId) {
        return !runs.findActiveByPlan(planId).isEmpty();
    }

    /** The latest runs, newest first. */
    public List<Run> recent(int limit) {
        return runs.findRecent(limit);
    }

    public Optional<Run> find(long id) {
        return runs.findById(id);
    }

    // ---------------------------------------------------------------- stopping

    /**
     * Stops an active run: the agent's processes are killed and the run ends as {@code cancelled}.
     * The run's row changes a moment later, when the runner reports back.
     *
     * @return false when there is no such run or it is already over
     */
    public boolean cancel(long id) {
        Optional<Run> run = runs.findById(id);
        if (run.isEmpty() || !run.get().status().isActive()) {
            return false;
        }
        if (!runner.cancel(id) && !runner.isActive(id)) {
            // The runner does not know this run (it should not happen); close it here so it cannot block its plan.
            close(id, new RunResult(RunStatus.CANCELLED, "Cancelled.", null, null, null));
        }
        return true;
    }

    /** Stops every active run. This is what "pause everything" calls. Returns how many were stopped. */
    public int cancelAll() {
        int cancelled = 0;
        for (Run run : runs.findActive()) {
            if (cancel(run.id())) {
                cancelled++;
            }
        }
        return cancelled;
    }

    /** Runs {@link #recoverInterruptedRuns()} once the app has started. */
    @EventListener(ApplicationReadyEvent.class)
    public void recoverOnStartup() {
        recoverInterruptedRuns();
    }

    /**
     * A run still {@code queued} or {@code running} that the runner knows nothing about belongs
     * to a process that is gone, and its agent with it. Such runs are marked failed and their
     * tasks go back through {@code markFailed}, so the owner can see them and resume the tasks.
     *
     * @return how many runs were closed
     */
    public int recoverInterruptedRuns() {
        int recovered = 0;
        for (Run run : runs.findActive()) {
            if (runner.isActive(run.id())) {
                continue; // started by this process a moment ago
            }
            String message = "Failed: interrupted by restart (the app stopped while this run was in progress)."
                    + (run.worktreePath() != null ? " Its worktree may still be at " + run.worktreePath() + "." : "");
            close(run.id(), RunResult.failed(message, run.branch(), null));
            recovered++;
        }
        if (recovered > 0) {
            log.warn("{} run(s) were interrupted by the last shutdown and are now marked failed", recovered);
        }
        return recovered;
    }

    // ---------------------------------------------------------------- finishing

    /** Writes the outcome of a run down, moves its task on, and logs the event. Does nothing if the run is already closed. */
    private void close(long runId, RunResult result) {
        Instant now = clock.instant();
        transaction.executeWithoutResult(status -> {
            Run run = runs.findById(runId).orElse(null);
            if (run == null || !runs.finish(runId, result.status(), now, usageOf(run.planId()), result.message(),
                    result.resultLink(), result.branch(), result.exitCode())) {
                return;
            }
            try {
                if (result.status() == RunStatus.SUCCEEDED) {
                    backlog.markDone(run.taskId());
                } else {
                    backlog.markFailed(run.taskId());
                }
            } catch (TaskConflictException | TaskNotFoundException e) {
                // The task is not "running" any more (its file was removed, say). The run is still recorded.
                log.warn("Run {} ended, but its task could not be updated: {}", runId, e.getMessage());
            }
            events.append(now, "run_finished", "Run %d %s: task '%s' on %s. %s".formatted(
                    runId, EnumText.of(result.status()), run.taskId(), run.executorId(),
                    result.message() != null ? result.message() : ""));
            log.info("Run {} {}: {}", runId, EnumText.of(result.status()), result.message());
        });
    }

    /** The latest reading of every window of the plan. */
    private List<WindowUsage> usageOf(String planId) {
        return usage.windows().stream()
                .filter(window -> window.planId().equals(planId))
                .map(window -> {
                    UsageSample latest = usage.latest(window.id()).orElse(null);
                    return new WindowUsage(window.id(),
                            latest != null ? latest.usedPercent() : null,
                            latest != null ? latest.takenAt() : null);
                })
                .toList();
    }
}
