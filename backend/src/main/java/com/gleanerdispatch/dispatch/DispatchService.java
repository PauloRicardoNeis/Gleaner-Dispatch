package com.gleanerdispatch.dispatch;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

import com.gleanerdispatch.backlog.BacklogService;
import com.gleanerdispatch.backlog.Executor;
import com.gleanerdispatch.backlog.Task;
import com.gleanerdispatch.backlog.UnknownRouteException;
import com.gleanerdispatch.forecast.ForecastProperties;
import com.gleanerdispatch.forecast.ForecastService;
import com.gleanerdispatch.store.DispatchDecisionRepository;
import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.store.PlanRepository;
import com.gleanerdispatch.store.UsageWindowRepository;
import com.gleanerdispatch.usage.Plan;

/**
 * Matches spendable capacity with backlog tasks. The scheduler calls {@link #dispatch()} at
 * the end of every tick: it works out each plan's budget from the forecasts
 * ({@link PlanBudgetRule}), asks the backlog for candidates, lets {@link DispatchDecider}
 * pick, and stores every decision. In dry-run mode (the default) that is all; in live mode
 * the picked tasks go to the {@link RunLauncher}, which starts a run on the runner. The mode is
 * read at the start of every pass, so a switch on the Settings page ({@link ModeSwitch}) counts
 * from the next pass on. A task's
 * cost is the estimate from {@link EstimateService}: the owner's guess, refined from what
 * past runs really cost. docs/dispatch.md explains the rules.
 */
@Service
@EnableConfigurationProperties(DispatchProperties.class)
public class DispatchService {

    private static final Logger log = LoggerFactory.getLogger(DispatchService.class);

    private static final String EVENT_TYPE = "dispatch";

    private final DispatchProperties settings;
    private final ModeSwitch modeSwitch;
    private final PauseService pauses;
    private final BacklogService backlog;
    private final ForecastService forecasts;
    private final PlanRepository plans;
    private final UsageWindowRepository windows;
    private final DispatchDecisionRepository decisions;
    private final EventRepository events;
    private final ObjectProvider<RunLauncher> launcher;
    private final EstimateService estimates;
    private final Duration forecastFreshFor;
    private final Clock clock;

    public DispatchService(DispatchProperties settings, ModeSwitch modeSwitch, PauseService pauses, BacklogService backlog,
            ForecastService forecasts, PlanRepository plans, UsageWindowRepository windows,
            DispatchDecisionRepository decisions, EventRepository events, ObjectProvider<RunLauncher> launcher,
            EstimateService estimates, ForecastProperties forecastSettings,
            @Value("${gleaner.scheduler.tick-interval}") Duration tickInterval, Clock clock) {
        this.settings = settings;
        this.modeSwitch = modeSwitch;
        this.pauses = pauses;
        this.backlog = backlog;
        this.forecasts = forecasts;
        this.plans = plans;
        this.windows = windows;
        this.decisions = decisions;
        this.events = events;
        // Looked up on first use, so a launcher that itself needs this service can still be built.
        this.launcher = launcher;
        this.estimates = estimates;
        this.forecastFreshFor = tickInterval.multipliedBy(forecastSettings.staleAfterTicks());
        this.clock = clock;
    }

    /**
     * One dispatcher pass. Never throws: a failure is logged and the pass counts as not done,
     * so the scheduler tick still finishes.
     *
     * @return the decisions of this pass as stored; empty if the pass failed
     */
    public synchronized List<DispatchDecision> dispatch() {
        try {
            return runPass();
        } catch (RuntimeException e) {
            log.error("Dispatch failed; nothing was started in this tick", e);
            return List.of();
        }
    }

    private List<DispatchDecision> runPass() {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        DispatchMode mode = modeSwitch.current();
        List<DispatchDecision> previous = decisions.findLatestTick();
        long tick = decisions.nextTick();

        List<DispatchDecision> made = new ArrayList<>();
        if (pauses.isAllPaused()) {
            made.add(idle(tick, now, mode, "everything is paused"));
        } else {
            List<Task> candidates = backlog.candidates(now);
            if (candidates.isEmpty()) {
                made.add(idle(tick, now, mode, "no ready tasks"));
            }
            // What each task is expected to cost: the owner's guess, refined from past runs.
            Map<String, TaskEstimate> costs = new HashMap<>();
            candidates.forEach(task -> costs.put(task.id(), estimates.estimateFor(task)));
            for (DispatchDecider.Choice choice : decide(candidates, costs)) {
                made.add(act(choice, costs.get(choice.task().id()), tick, now, mode));
            }
        }
        made.forEach(decisions::insert);
        writeEvents(previous, made, now, mode);
        decisions.deleteOlderThan(now.minus(settings.keepDecisions()));
        log.debug("Dispatch ({}): {} task(s) looked at, {} picked", mode, made.stream().filter(d -> d.taskId() != null).count(),
                made.stream().filter(DispatchDecision::hasExecutor).count());
        return decisions.findLatestTick();
    }

    private List<DispatchDecider.Choice> decide(List<Task> candidates, Map<String, TaskEstimate> costs) {
        Map<String, List<Executor>> routes = new HashMap<>();
        for (Task task : candidates) {
            if (!routes.containsKey(task.routeId())) {
                try {
                    routes.put(task.routeId(), backlog.route(task.routeId()).executors());
                } catch (UnknownRouteException e) {
                    // Left out of the map: the decider skips the task with "route does not exist".
                }
            }
        }
        Set<String> planIds = new HashSet<>();
        plans.findAll().forEach(plan -> planIds.add(plan.id()));
        routes.values().forEach(executors -> executors.forEach(executor -> planIds.add(executor.planId())));

        Map<String, Double> budgets = new HashMap<>();
        Set<String> busy = new HashSet<>();
        for (String planId : planIds) {
            budgets.put(planId, budget(planId).budgetPercent());
            if (isPlanBusy(planId)) {
                busy.add(planId);
            }
        }
        // One run per plan at a time holds in both modes: live mode would otherwise start two
        // runs on one plan in the same tick, and dry-run should show what live would do.
        return DispatchDecider.decide(candidates, routes, budgets, pauses.pausedPlans(), busy, true,
                task -> costs.get(task.id()).percent());
    }

    /**
     * Dry-run: only write the choice down. Live: hand a picked task to the launcher and keep the
     * id of the run it started on the decision. When past runs changed the task's estimate, the
     * reason says so.
     */
    private DispatchDecision act(DispatchDecider.Choice choice, TaskEstimate estimate, long tick, Instant now,
            DispatchMode mode) {
        Task task = choice.task();
        Executor executor = choice.executor();
        DispatchOutcome outcome;
        Long runId = null;
        String reason = choice.reason();
        if (estimate.learned()) {
            reason += "; estimate %s%%: %s".formatted(Percent.text(estimate.percent()), estimate.source());
        }
        if (executor == null) {
            outcome = DispatchOutcome.SKIPPED;
        } else if (mode == DispatchMode.DRY_RUN) {
            outcome = DispatchOutcome.WOULD_RUN;
        } else if (pauses.isPaused(executor.planId())) {
            // The owner hit the kill switch while this pass was under way.
            outcome = DispatchOutcome.SKIPPED;
            reason = "paused while this tick was deciding";
        } else {
            try {
                runId = launcher.getObject().launch(task, executor);
                outcome = DispatchOutcome.LAUNCHED;
            } catch (RuntimeException e) {
                outcome = DispatchOutcome.SKIPPED;
                reason = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                log.warn("Task '{}' was not started on '{}': {}", task.id(), executor.id(), reason);
            }
        }
        return new DispatchDecision(0, tick, now, mode, task.id(), task.title(),
                executor == null ? null : executor.id(), executor == null ? null : executor.planId(),
                outcome, reason, choice.spendableBefore(), estimate.percent(), runId);
    }

    private static DispatchDecision idle(long tick, Instant now, DispatchMode mode, String reason) {
        return new DispatchDecision(0, tick, now, mode, null, null, null, null, DispatchOutcome.IDLE, reason, null, null, null);
    }

    /**
     * Keeps the event log readable: a tick that picks the same task and executor pairs as the
     * tick before writes nothing. A run that really started is always written.
     */
    private void writeEvents(List<DispatchDecision> previous, List<DispatchDecision> made, Instant now, DispatchMode mode) {
        Set<String> before = previous.stream()
                // After a switch between dry-run and live, say again what is picked.
                .filter(decision -> decision.mode() == mode)
                .filter(DispatchDecision::hasExecutor)
                .map(DispatchService::pair)
                .collect(Collectors.toCollection(TreeSet::new));
        Set<String> picked = made.stream().filter(DispatchDecision::hasExecutor).map(DispatchService::pair)
                .collect(Collectors.toCollection(TreeSet::new));
        boolean changed = !picked.equals(before);
        for (DispatchDecision decision : made) {
            if (!decision.hasExecutor()) {
                continue;
            }
            String onWhat = "'%s' on %s".formatted(decision.taskTitle(), decision.executorId());
            String numbers = "(est. %s%%, spendable %s%%)".formatted(
                    Percent.text(decision.estimatePercent()), Percent.text(decision.spendableBefore()));
            if (decision.decision() == DispatchOutcome.LAUNCHED) {
                events.append(now, EVENT_TYPE, "launched %s %s".formatted(onWhat, numbers));
            } else if (changed && decision.decision() == DispatchOutcome.WOULD_RUN) {
                events.append(now, EVENT_TYPE, "would run %s %s".formatted(onWhat, numbers));
            } else if (changed) {
                events.append(now, EVENT_TYPE, "could not start %s: %s".formatted(onWhat, decision.reason()));
            }
        }
        if (changed && picked.isEmpty() && mode == DispatchMode.DRY_RUN) {
            String why = made.stream().filter(decision -> decision.decision() == DispatchOutcome.IDLE)
                    .map(DispatchDecision::reason).findFirst().orElse("no ready task fits the spendable amount");
            events.append(now, EVENT_TYPE, "would run nothing now: " + why);
        }
    }

    private static String pair(DispatchDecision decision) {
        return decision.taskId() + " -> " + decision.executorId();
    }

    // ---------------------------------------------------------------- reading

    public DispatchMode mode() {
        return modeSwitch.current();
    }

    /**
     * What the dispatcher may hand out on this plan right now, with the window forecasts behind
     * it. Pauses and running work are not part of this number.
     */
    public PlanBudget budget(String planId) {
        return PlanBudgetRule.budget(planId, windows.findByPlan(planId), forecasts::latest,
                settings.shortWindowMinSpendable(), clock.instant().minus(forecastFreshFor));
    }

    /** True while the runner has a run going on this plan. */
    public boolean isPlanBusy(String planId) {
        return launcher.getObject().isPlanBusy(planId);
    }

    /** The decisions of the newest pass, in the order tasks were looked at. */
    public List<DispatchDecision> latestDecisions() {
        return decisions.findLatestTick();
    }

    /**
     * Decisions newest first: made at or after {@code since} (null means all), and only the one
     * that started run {@code runId} when that is given.
     */
    public List<DispatchDecision> decisions(Instant since, Long runId, int limit) {
        return decisions.find(since, runId, limit);
    }

    /** Everything the dashboard shows about the dispatcher, in one call. */
    public DispatchStatus status() {
        List<DispatchDecision> latest = latestDecisions();
        boolean allPaused = pauses.isAllPaused();
        List<DispatchStatus.PlanDispatch> planViews = new ArrayList<>();
        for (Plan plan : plans.findAll()) {
            PlanBudget budget = budget(plan.id());
            Pause own = pauses.planPause(plan.id()).orElse(null);
            planViews.add(new DispatchStatus.PlanDispatch(plan.id(), plan.name(), allPaused || own != null, own,
                    isPlanBusy(plan.id()), budget.budgetPercent(), budget.reason(), budget.windows()));
        }
        return new DispatchStatus(mode(), allPaused, pauses.allPause().orElse(null),
                latest.isEmpty() ? null : latest.get(0).at(), planViews, latest);
    }
}
