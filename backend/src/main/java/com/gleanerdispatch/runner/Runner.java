package com.gleanerdispatch.runner;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import com.gleanerdispatch.backlog.ExecutorType;
import com.gleanerdispatch.runner.executors.AgentExecutor;

import jakarta.annotation.PreDestroy;

/**
 * The runner's front door: takes jobs from the control plane, runs each on a background
 * thread with the matching {@link AgentExecutor}, and reports back through a
 * {@link RunListener}. The control plane uses only the public methods of this class, with
 * {@link RunJob} going in and {@link RunResult} coming out; that is the whole boundary, and
 * it is small on purpose so it can become a network call when runners move to other machines.
 *
 * <p>What the runner guarantees, whatever the executor does:
 * <ul>
 * <li>a job that runs longer than {@link RunJob#timeout()} is stopped and reported as {@code timed_out};</li>
 * <li>{@link #cancel} stops a job and reports it as {@code cancelled};</li>
 * <li>stopping means killing the agent's whole process tree, not only the first process;</li>
 * <li>a job for a tool with no executor fails cleanly instead of hanging.</li>
 * </ul>
 */
@Component
@EnableConfigurationProperties(RunnerProperties.class)
public class Runner {

    private static final Logger log = LoggerFactory.getLogger(Runner.class);

    private final Map<ExecutorType, AgentExecutor> executors = new EnumMap<>(ExecutorType.class);
    private final RunnerProperties properties;
    private final Path dataDir;
    private final Map<Long, ActiveRun> active = new ConcurrentHashMap<>();
    private final ExecutorService workers;
    private final ScheduledExecutorService timers;
    private volatile boolean shuttingDown;

    public Runner(List<AgentExecutor> executors, RunnerProperties properties,
            @Value("${gleaner.data-dir}") String dataDir) {
        for (AgentExecutor executor : executors) {
            this.executors.put(executor.type(), executor);
        }
        this.properties = properties;
        // Absolute, because agents and git run in other folders than the daemon.
        this.dataDir = Path.of(dataDir).toAbsolutePath().normalize();
        this.workers = Executors.newFixedThreadPool(Math.max(1, properties.maxConcurrentRuns()), daemonThreads("runner-"));
        this.timers = Executors.newSingleThreadScheduledExecutor(daemonThreads("runner-timer-"));
    }

    /**
     * Where a run may write. Everything is inside the data folder:
     * {@code worktrees/run-<id>}, {@code scratch/run-<id>}, {@code transcripts/run-<id>.jsonl}
     * and {@code outbox/<task-id>-run-<id>.md}.
     */
    public RunPaths pathsFor(long runId, String taskId) {
        String run = "run-" + runId;
        return new RunPaths(
                dataDir.resolve("worktrees").resolve(run),
                dataDir.resolve("scratch").resolve(run),
                dataDir.resolve("transcripts").resolve(run + ".jsonl"),
                dataDir.resolve("outbox").resolve(taskId + "-" + run + ".md"));
    }

    /**
     * Queues a job and returns at once. The listener hears {@code started} when a worker picks
     * the job up and {@code finished} when it is over.
     */
    public void submit(RunJob job, RunListener listener) {
        ActiveRun run = new ActiveRun(job, listener);
        if (active.putIfAbsent(job.runId(), run) != null) {
            throw new IllegalStateException("Run " + job.runId() + " was already submitted.");
        }
        try {
            workers.execute(() -> work(run));
        } catch (RuntimeException e) {
            active.remove(job.runId());
            throw e;
        }
    }

    /**
     * Stops a job: kills the agent's process tree and reports the run as {@code cancelled}.
     * The report arrives through the listener, usually a moment after this method returns.
     *
     * @return false when the runner has no such job (it is over, or was never submitted)
     */
    public boolean cancel(long runId) {
        ActiveRun run = active.get(runId);
        return run != null && run.stop(RunStatus.CANCELLED);
    }

    /** True from {@link #submit} until the listener has heard {@code finished}. */
    public boolean isActive(long runId) {
        return active.containsKey(runId);
    }

    /**
     * App shutdown: kills every running agent, so none keeps working (and spending) without
     * the daemon. These runs are not reported as finished, because the database may already be
     * closed; the control plane marks them "interrupted by restart" on the next start.
     */
    @PreDestroy
    public void shutdown() {
        shuttingDown = true;
        List.copyOf(active.values()).forEach(run -> run.stop(RunStatus.CANCELLED));
        workers.shutdownNow();
        timers.shutdownNow();
    }

    /** One job from start to finish, on a worker thread. */
    private void work(ActiveRun run) {
        if (!run.begin()) {
            return; // cancelled while it waited; stop() has already reported it
        }
        RunJob job = run.job;
        RunResult result = null;
        notifyStarted(run);
        ScheduledFuture<?> timer = timers.schedule(() -> run.stop(RunStatus.TIMED_OUT),
                job.timeout().toMillis(), TimeUnit.MILLISECONDS);
        try {
            AgentExecutor executor = executors.get(job.executorType());
            if (executor == null) {
                result = RunResult.failed("no executor for type " + job.executorType() + " yet");
            } else {
                result = executor.execute(job, run);
                if (result == null) {
                    result = RunResult.failed("The executor returned no result.");
                }
            }
        } catch (RunStoppedException | InterruptedException e) {
            // the stop reason below says why
        } catch (Throwable e) {
            log.warn("Run {} failed", job.runId(), e);
            result = RunResult.failed(e.getMessage() != null ? e.getMessage() : e.toString());
        } finally {
            timer.cancel(false);
        }
        RunStatus stopReason = run.close();
        // A stop interrupts this thread; clear the flag so the listener's database work is not disturbed.
        Thread.interrupted();
        if (stopReason != null && (result == null || result.status() != RunStatus.SUCCEEDED)) {
            result = stopped(job, stopReason);
        } else if (result == null) {
            result = RunResult.failed("The run was interrupted.");
        }
        report(run, result);
    }

    private void report(ActiveRun run, RunResult result) {
        long runId = run.job.runId();
        try {
            if (shuttingDown) {
                log.info("Run {} ended during shutdown ({}); it will be marked interrupted on the next start",
                        runId, result.status());
            } else {
                run.listener.finished(runId, result);
            }
        } catch (RuntimeException e) {
            log.error("Could not report the end of run {}", runId, e);
        } finally {
            active.remove(runId);
        }
    }

    private void notifyStarted(ActiveRun run) {
        try {
            run.listener.started(run.job.runId());
        } catch (RuntimeException e) {
            log.error("Could not report the start of run {}", run.job.runId(), e);
        }
    }

    /** The result of a run that was cancelled or ran out of time. Says where half-done work was left. */
    private static RunResult stopped(RunJob job, RunStatus reason) {
        String message = reason == RunStatus.TIMED_OUT
                ? "Stopped: the run went over its time limit of " + describe(job.timeout()) + "."
                : "Cancelled.";
        Path worktree = job.paths() != null ? job.paths().worktree() : null;
        boolean kept = worktree != null && Files.isDirectory(worktree);
        if (kept) {
            message += " The worktree is kept at %s (branch %s) for inspection.".formatted(worktree, job.branch());
        }
        // An executor removes its scratch folder unless it holds files that were not delivered (asset tasks).
        Path scratch = job.paths() != null ? job.paths().scratch() : null;
        if (scratch != null && Files.isDirectory(scratch)) {
            message += " What the agent made is kept in %s.".formatted(scratch);
        }
        return new RunResult(reason, message, null, kept ? job.branch() : null, null);
    }

    private static String describe(Duration duration) {
        return duration.toSeconds() >= 60 && duration.toSeconds() % 60 == 0
                ? duration.toMinutes() + " min"
                : duration.toSeconds() + " s";
    }

    private static ThreadFactory daemonThreads(String prefix) {
        AtomicInteger count = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + count.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }

    /** One job's state while the runner holds it. Also the {@link RunContext} its executor sees. */
    private final class ActiveRun implements RunContext {

        private final RunJob job;
        private final RunListener listener;
        private final List<Process> processes = new ArrayList<>();
        private RunStatus stopReason;
        private Thread thread;
        private boolean closed;

        ActiveRun(RunJob job, RunListener listener) {
            this.job = job;
            this.listener = listener;
        }

        /** Called by the worker before anything else. False when the job was cancelled while it waited. */
        synchronized boolean begin() {
            if (closed) {
                return false;
            }
            thread = Thread.currentThread();
            return true;
        }

        @Override
        public synchronized Process start(ProcessBuilder builder) throws IOException {
            if (stopReason != null) {
                throw new RunStoppedException(stopReason);
            }
            Process process = builder.start();
            processes.add(process);
            return process;
        }

        @Override
        public synchronized RunStatus stopReason() {
            return stopReason;
        }

        /** The executor is done; from here on a stop request changes nothing. Returns why the run was stopped, if it was. */
        synchronized RunStatus close() {
            closed = true;
            thread = null;
            return stopReason;
        }

        /**
         * Marks the run as stopped, wakes its thread and kills its processes.
         *
         * @return false when the run was already stopped or is already over
         */
        boolean stop(RunStatus reason) {
            List<Process> toKill;
            boolean stillQueued;
            synchronized (this) {
                if (closed || stopReason != null) {
                    return false;
                }
                stopReason = reason;
                toKill = List.copyOf(processes);
                stillQueued = thread == null;
                if (stillQueued) {
                    closed = true;
                } else {
                    thread.interrupt();
                }
            }
            if (stillQueued) {
                // No worker has it yet, so nobody else will report it.
                report(this, stopped(job, reason));
                return true;
            }
            log.info("Stopping run {} ({})", job.runId(), reason);
            toKill.forEach(process -> ProcessTree.kill(process, properties.killGrace()));
            return true;
        }
    }
}
