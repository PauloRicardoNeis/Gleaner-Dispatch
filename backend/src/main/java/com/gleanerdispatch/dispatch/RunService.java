package com.gleanerdispatch.dispatch;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.gleanerdispatch.backlog.BacklogService;
import com.gleanerdispatch.backlog.Delivery;
import com.gleanerdispatch.backlog.EnumText;
import com.gleanerdispatch.backlog.Executor;
import com.gleanerdispatch.backlog.SpawnedTasks;
import com.gleanerdispatch.backlog.Task;
import com.gleanerdispatch.backlog.TaskConflictException;
import com.gleanerdispatch.backlog.TaskKind;
import com.gleanerdispatch.backlog.TaskNotFoundException;
import com.gleanerdispatch.dispatch.Run.WindowUsage;
import com.gleanerdispatch.runner.RunJob;
import com.gleanerdispatch.runner.RunListener;
import com.gleanerdispatch.runner.RunPaths;
import com.gleanerdispatch.runner.RunResult;
import com.gleanerdispatch.runner.RunStatus;
import com.gleanerdispatch.runner.Runner;
import com.gleanerdispatch.runner.collectors.PlanUsageReader;
import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.store.RunRepository;
import com.gleanerdispatch.usage.UsageSample;
import com.gleanerdispatch.usage.UsageService;
import com.gleanerdispatch.usage.UsageWindow;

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
 * Rules that are enforced here and nowhere else:
 * <ul>
 * <li>a plan has at most one active run;</li>
 * <li>a run left "running" by a previous process is closed on startup (the agent died with
 * that process);</li>
 * <li>the plan's usage is read right before a run starts and right after it ends, and both
 * readings are stored with the run, together with the cost they add up to ({@link RunCost});</li>
 * <li>while a run is going, the plan's usage is read every {@code overrun-check-interval};
 * a run during which the plan's longest window rose by more than {@code overrun-factor}
 * times the run's estimate is stopped ({@link #stopOverruns()});</li>
 * <li>a run stopped by a pause puts its task back to {@code ready}; every other run that does
 * not succeed leaves its task {@code failed} until the owner resumes it;</li>
 * <li>a template with {@code output.spawn_tasks} gets the YAML format added to its prompt,
 * and after a successful run its answer is read for follow-up tasks.</li>
 * </ul>
 */
@Service
public class RunService {

    /** Added to the prompt of an asset task; what is sent is what the run records. */
    static final String ASSET_INSTRUCTION = """


            ---
            Save what you make as files in the current folder. The files you leave there are what gets
            delivered; nothing outside it is. End with a short note on what the files are.
            """;

    private static final Logger log = LoggerFactory.getLogger(RunService.class);

    /** An answer larger than this is not searched for follow-up tasks. */
    private static final long MAX_ANSWER_BYTES = 1_000_000;

    private final RunRepository runs;
    private final BacklogService backlog;
    private final UsageService usage;
    private final EventRepository events;
    private final Runner runner;
    private final PlanUsageReader freshUsage;
    private final EstimateService estimates;
    private final DispatchProperties settings;
    private final TransactionTemplate transaction;
    private final Clock clock;

    /**
     * Why this service itself asked the runner to stop a run. The runner only reports
     * "cancelled"; this is where the real reason waits until that report arrives.
     *
     * @param message         replaces the runner's "Cancelled." in the run's message
     * @param taskBackToReady true: nothing is wrong with the task, put it back in the queue
     */
    private record Stop(String message, boolean taskBackToReady) {
    }

    private final Map<Long, Stop> stops = new ConcurrentHashMap<>();

    /** What the runner calls back. Both calls arrive on a runner thread. */
    private final RunListener listener = new RunListener() {

        @Override
        public void started(long runId) {
            runs.markRunning(runId, clock.instant());
        }

        @Override
        public void finished(long runId, RunResult result) {
            close(runId, result, true);
        }
    };

    public RunService(RunRepository runs, BacklogService backlog, UsageService usage, EventRepository events,
            Runner runner, PlanUsageReader freshUsage, EstimateService estimates, DispatchProperties settings,
            TransactionTemplate transaction, Clock clock) {
        this.runs = runs;
        this.backlog = backlog;
        this.usage = usage;
        this.events = events;
        this.runner = runner;
        this.freshUsage = freshUsage;
        this.estimates = estimates;
        this.settings = settings;
        this.transaction = transaction;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- starting

    /**
     * The dispatcher's way in: starts a run of the task on the executor (recorded as
     * {@link RunTrigger#DISPATCHED}) and returns at once; the work goes on in the background. Whether the plan has quota to spare is the caller's business, not checked here.
     *
     * @throws RunConflictException  when the executor's plan already has an active run
     * @throws TaskConflictException when the task is not {@code ready}
     */
    public Run start(Task task, Executor executor) {
        return start(task, executor, RunTrigger.DISPATCHED);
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
        return start(task, executor, RunTrigger.RUN_NOW);
    }

    private synchronized Run start(Task queued, Executor executor, RunTrigger trigger) {
        List<Run> busy = runs.findActiveByPlan(executor.planId());
        if (!busy.isEmpty()) {
            throw new RunConflictException("Plan '%s' already has an active run (run %d, task '%s'). One run per plan at a time."
                    .formatted(executor.planId(), busy.get(0).id(), busy.get(0).taskId()));
        }
        String costWindow = UsageWindow.longest(windowsOf(executor.planId())).map(UsageWindow::id).orElse(null);
        // Read the meter first, then note the time: the reading is the last thing before the run.
        List<WindowUsage> usageBefore = freshUsageOf(executor.planId());
        Instant now = clock.instant();
        // One transaction: either the task is running and has its run row, or nothing changed.
        RunJob job = transaction.execute(status -> {
            // The run is built from the task as it is once it is marked running: an edit that
            // was saved after the caller read the task is in, and none can land from now on.
            Task task = backlog.markRunning(queued.id());
            // A template that files follow-up tasks is told the exact YAML to write them in.
            String prompt = task.spawn() != null
                    ? task.prompt() + SpawnedTasks.promptInstruction(task, settings.maxSpawnedTasks())
                    : task.prompt();
            if (task.kind() == TaskKind.ASSET) {
                // The files it leaves in its folder are the delivery; it has to know that.
                prompt += ASSET_INSTRUCTION;
            }
            TaskEstimate estimate = estimates.estimateFor(task);
            long id = runs.insert(task.id(), executor.id(), executor.planId(), now, usageBefore, prompt,
                    estimate.percent(), costWindow, trigger);
            RunPaths paths = runner.pathsFor(id, task.id());
            boolean code = task.workspace() != null && task.delivery().isForCode();
            String branch = code ? "gleaner/" + task.id() + "-" + id : null;
            runs.setWorkplace(id, branch, code ? paths.worktree().toString() : null, paths.transcript().toString());
            events.append(now, "run_started", "Run %d: task '%s' on %s (plan %s), %s"
                    .formatted(id, task.id(), executor.id(), executor.planId(), eventWord(trigger)),
                    EventRepository.Subject.run(id, task.id()));
            return new RunJob(id, task.id(), task.title(), task.kind(), prompt,
                    task.workspace() != null ? task.workspace().repo() : null,
                    task.workspace() != null ? task.workspace().baseBranch() : null,
                    task.delivery(), branch, Duration.ofMinutes(task.estimate().maxMinutes()),
                    executor.id(), executor.type(), executor.model(), paths);
        });
        log.info("Run {} started: task '{}' on {} ({})", job.runId(), job.taskId(), executor.id(), eventWord(trigger));
        try {
            runner.submit(job, listener);
        } catch (RuntimeException e) {
            close(job.runId(), RunResult.failed("The runner did not accept the job: " + e.getMessage()), false);
        }
        return runs.findById(job.runId()).orElseThrow();
    }

    /** How the run_started event says who started the run. */
    private static String eventWord(RunTrigger trigger) {
        return trigger == RunTrigger.RUN_NOW ? "run-now" : "dispatched";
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
     * The run's row changes a moment later, when the runner reports back. This is the owner's
     * "cancel" button: the task becomes {@code failed}, so it is not started again on the next
     * tick; {@code resume} puts it back in the queue.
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
            close(id, new RunResult(RunStatus.CANCELLED, "Cancelled.", null, null, null), false);
        }
        return true;
    }

    /**
     * The kill switch reaching running work: stops the active run of one plan, or every active
     * run. Unlike {@link #cancel} the tasks go back to {@code ready}, because nothing is wrong
     * with them; they are picked up again when the pause is lifted.
     *
     * @param planId the paused plan, or null when everything was paused
     * @return how many runs were stopped
     */
    public int cancelBecausePaused(String planId) {
        List<Run> active = planId == null ? runs.findActive() : runs.findActiveByPlan(planId);
        String what = planId == null ? "everything" : "plan " + planId;
        int cancelled = 0;
        for (Run run : active) {
            stops.put(run.id(), new Stop("Cancelled: %s was paused. The task is ready again and will be picked up "
                    .formatted(what) + "after the pause is lifted.", true));
            if (cancel(run.id())) {
                cancelled++;
            } else {
                stops.remove(run.id());
            }
        }
        return cancelled;
    }

    /** Runs {@link #stopOverruns()} every {@code gleaner.dispatch.overrun-check-interval}. */
    @Scheduled(fixedDelayString = "${gleaner.dispatch.overrun-check-interval:PT2M}",
            initialDelayString = "${gleaner.dispatch.overrun-check-interval:PT2M}")
    public void watchActiveRuns() {
        try {
            stopOverruns();
        } catch (RuntimeException e) {
            log.error("Could not check the active runs for overruns", e);
        }
    }

    /**
     * The "stop at 1.5 times the estimate" guardrail. For every active run: read the plan's
     * usage now and compare the plan's longest window with the reading from the start of the
     * run. If it rose by more than {@code overrun-factor} times the run's estimate, the run is
     * stopped, with a {@code run_stopped} event, and its task is left {@code failed}.
     *
     * <p>The meter cannot tell who spent what: the owner's own use of the plan during the run
     * counts as well. That errs on the safe side, towards stopping. A run is not checked when
     * the rise cannot be measured (see {@link RunCost}), for example on a plan with no working
     * collector; the time limit still applies to it. A plan with no window of known length is
     * measured by whichever of its windows rose most.
     *
     * @return how many runs were stopped
     */
    public int stopOverruns() {
        int stopped = 0;
        for (Run run : runs.findActive()) {
            if (run.estimatePercent() == null || stops.containsKey(run.id())) {
                continue;
            }
            freshUsage.refresh(run.planId());
            Instant now = clock.instant();
            List<WindowUsage> current = usageOf(run.planId());
            List<String> measured = run.costWindowId() != null
                    ? List.of(run.costWindowId())
                    : current.stream().map(WindowUsage::windowId).toList();
            double rise = 0;
            String window = null;
            for (String windowId : measured) {
                OptionalDouble windowRise = RunCost.rise(run.usageBefore(), current, windowId, run.createdAt(), now);
                if (windowRise.isPresent() && windowRise.getAsDouble() > rise) {
                    rise = windowRise.getAsDouble();
                    window = windowId;
                }
            }
            double limit = settings.overrunFactor() * run.estimatePercent();
            if (window == null || rise <= limit + 1e-9) {
                continue;
            }
            String numbers = "used %s%%, estimate was %s%%".formatted(Percent.text(rise), Percent.text(run.estimatePercent()));
            stops.put(run.id(), new Stop(("Stopped: %s. Window %s rose by more than %s times the estimate while the run "
                    + "was going; your own use of the plan in that time counts too.")
                            .formatted(numbers, window, Percent.text(settings.overrunFactor())), false));
            if (cancel(run.id())) {
                stopped++;
                events.append(now, "run_stopped", "Run %d (task '%s' on plan %s): %s on window %s, the limit is %s times the estimate"
                        .formatted(run.id(), run.taskId(), run.planId(), numbers, window, Percent.text(settings.overrunFactor())),
                        EventRepository.Subject.run(run.id(), run.taskId()));
            } else {
                stops.remove(run.id());
            }
        }
        return stopped;
    }

    /** Stops every active run, as {@link #cancel} does for one. Returns how many were stopped. */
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
            // No fresh reading: the run ended some time ago, so a reading now says nothing about its cost.
            close(run.id(), RunResult.failed(message, run.branch(), null), false);
            recovered++;
        }
        if (recovered > 0) {
            log.warn("{} run(s) were interrupted by the last shutdown and are now marked failed", recovered);
        }
        return recovered;
    }

    // ---------------------------------------------------------------- finishing

    /**
     * Writes the outcome of a run down, moves its task on, and logs the event. Does nothing if
     * the run is already closed.
     *
     * @param readUsage true to ask the plan's collector for a reading now, so the run's cost
     *                  can be measured; false when the run did not end just now
     */
    private void close(long runId, RunResult result, boolean readUsage) {
        Run run = runs.findById(runId).orElse(null);
        if (run == null || !run.status().isActive()) {
            stops.remove(runId);
            return;
        }
        // Note the time first, then read the meter: the reading is the first thing after the run.
        Instant now = clock.instant();
        if (readUsage) {
            freshUsage.refresh(run.planId());
        }
        List<WindowUsage> usageAfter = usageOf(run.planId());
        OptionalDouble rise = RunCost.rise(run.usageBefore(), usageAfter, run.costWindowId(), run.createdAt(), now);
        // "No rise" is not a measurement of a free run: meters are coarse. Only a real rise is recorded.
        Double actualCost = rise.isPresent() && round(rise.getAsDouble()) > 0 ? round(rise.getAsDouble()) : null;

        Stop stop = stops.remove(runId);
        boolean stoppedByUs = stop != null && result.status() == RunStatus.CANCELLED;
        String message = stoppedByUs ? stop.message() + afterCancelled(result.message()) : result.message();
        boolean taskBackToReady = stoppedByUs && stop.taskBackToReady();

        boolean closed = Boolean.TRUE.equals(transaction.execute(status -> {
            if (!runs.finish(runId, result.status(), now, usageAfter, message, result.resultLink(), result.branch(),
                    result.exitCode(), actualCost)) {
                return false;
            }
            try {
                if (result.status() == RunStatus.SUCCEEDED) {
                    backlog.markDone(run.taskId());
                } else if (taskBackToReady) {
                    backlog.markInterrupted(run.taskId());
                } else {
                    backlog.markFailed(run.taskId());
                }
            } catch (TaskConflictException | TaskNotFoundException e) {
                // The task is not "running" any more (its file was removed, say). The run is still recorded.
                log.warn("Run {} ended, but its task could not be updated: {}", runId, e.getMessage());
            }
            events.append(now, "run_finished", "Run %d %s: task '%s' on %s. %s".formatted(
                    runId, EnumText.of(result.status()), run.taskId(), run.executorId(), message != null ? message : ""),
                    EventRepository.Subject.run(runId, run.taskId()));
            log.info("Run {} {}: {}", runId, EnumText.of(result.status()), message);
            return true;
        }));
        if (closed && result.status() == RunStatus.SUCCEEDED) {
            fileSpawnedTasks(run);
        }
    }

    /** What the runner wrote after "Cancelled." (where the worktree was kept), with a space in front. */
    private static String afterCancelled(String runnerMessage) {
        String prefix = "Cancelled.";
        return runnerMessage != null && runnerMessage.startsWith(prefix) ? runnerMessage.substring(prefix.length()) : "";
    }

    /**
     * After a successful run of a task with {@code output.spawn_tasks}: reads the answer from
     * the outbox and files the tasks it lists. Never throws; what goes wrong becomes a
     * {@code spawn_error} event, and the run stays succeeded.
     */
    private void fileSpawnedTasks(Run run) {
        try {
            Task task = backlog.find(run.taskId()).orElse(null);
            if (task == null || task.spawn() == null) {
                return;
            }
            Path answer = runner.pathsFor(run.id(), run.taskId()).outboxFile();
            if (task.delivery() != Delivery.FILE || !Files.isRegularFile(answer)) {
                events.append(clock.instant(), "spawn_error", ("Run %d of '%s' filed no tasks: follow-up tasks are read from "
                        + "a written answer (delivery: file), and this run left none").formatted(run.id(), task.id()));
                return;
            }
            if (Files.size(answer) > MAX_ANSWER_BYTES) {
                events.append(clock.instant(), "spawn_error", "Run %d of '%s' filed no tasks: its answer is over %d kB"
                        .formatted(run.id(), task.id(), MAX_ANSWER_BYTES / 1000));
                return;
            }
            backlog.fileSpawnedTasks(task, Files.readString(answer), run.id(), settings.maxSpawnedTasks());
        } catch (IOException | RuntimeException e) {
            log.warn("Could not file the follow-up tasks of run {}", run.id(), e);
            events.append(clock.instant(), "spawn_error", "Run %d of '%s' filed no tasks: %s"
                    .formatted(run.id(), run.taskId(), e.getMessage() != null ? e.getMessage() : e.toString()));
        }
    }

    /** Asks the plan's collector for a reading now, then returns the latest reading of every window. */
    private List<WindowUsage> freshUsageOf(String planId) {
        freshUsage.refresh(planId);
        return usageOf(planId);
    }

    /** The latest stored reading of every window of the plan. */
    private List<WindowUsage> usageOf(String planId) {
        return windowsOf(planId).stream()
                .map(window -> {
                    UsageSample latest = usage.latest(window.id()).orElse(null);
                    return new WindowUsage(window.id(),
                            latest != null ? latest.usedPercent() : null,
                            latest != null ? latest.takenAt() : null);
                })
                .toList();
    }

    private List<UsageWindow> windowsOf(String planId) {
        return usage.windows().stream().filter(window -> window.planId().equals(planId)).toList();
    }

    private static double round(double value) {
        return Math.round(value * 100) / 100.0;
    }
}
