package com.gleanerdispatch.dispatch;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.store.PauseRepository;
import com.gleanerdispatch.store.PlanRepository;
import com.gleanerdispatch.usage.UnknownPlanException;

/**
 * The kill switch: pause everything, or one plan. A pause does two things. It stops the
 * dispatcher from handing out new work, and it stops work that is already going: pausing
 * everything cancels every active run, pausing a plan cancels that plan's active run. The
 * tasks of those runs go back to {@code ready} and are picked up again after the pause is
 * lifted; each cancelled run writes its own {@code run_finished} event.
 *
 * <p>A pause is stored in the database, so it is still on after a restart. Each real change
 * writes a {@code pause} or {@code resume} event; pausing what is already paused only updates
 * the reason (and still stops a run that the owner started by hand in the meantime).
 */
@Service
public class PauseService {

    private final PauseRepository pauses;
    private final PlanRepository plans;
    private final EventRepository events;
    private final RunService runs;
    private final Clock clock;

    public PauseService(PauseRepository pauses, PlanRepository plans, EventRepository events, RunService runs,
            Clock clock) {
        this.pauses = pauses;
        this.plans = plans;
        this.events = events;
        this.runs = runs;
        this.clock = clock;
    }

    /**
     * Stops all dispatch until {@link #resumeAll()} and cancels every active run. Pauses of
     * single plans are kept as they are.
     */
    public Pause pauseAll(String reason) {
        return pauseAll(reason, null);
    }

    /** {@link #pauseAll(String)}, saying who asked for it in the event log (see {@link EventRepository.Event#actor()}). */
    public Pause pauseAll(String reason, String actor) {
        return pause(Pause.ALL, "everything", reason, actor);
    }

    /**
     * Lifts the "pause everything" switch. Plans that were paused one by one stay paused.
     *
     * @return false when nothing was paused
     */
    public boolean resumeAll() {
        return resumeAll(null);
    }

    /** {@link #resumeAll()}, saying who asked for it in the event log. */
    public boolean resumeAll(String actor) {
        return resume(Pause.ALL, "everything", actor);
    }

    /**
     * Stops dispatch to one plan and cancels the run that is active on it, if any.
     *
     * @throws UnknownPlanException when there is no such plan
     */
    public Pause pausePlan(String planId, String reason) {
        return pausePlan(planId, reason, null);
    }

    /** {@link #pausePlan(String, String)}, saying who asked for it in the event log. */
    public Pause pausePlan(String planId, String reason, String actor) {
        requirePlan(planId);
        return pause(planId, "plan " + planId, reason, actor);
    }

    /**
     * @return false when the plan was not paused
     * @throws UnknownPlanException when there is no such plan
     */
    public boolean resumePlan(String planId) {
        return resumePlan(planId, null);
    }

    /** {@link #resumePlan(String)}, saying who asked for it in the event log. */
    public boolean resumePlan(String planId, String actor) {
        requirePlan(planId);
        return resume(planId, "plan " + planId, actor);
    }

    /** True when this plan gets no new work: it is paused itself, or everything is. */
    public boolean isPaused(String planId) {
        return isAllPaused() || pauses.find(planId).isPresent();
    }

    public boolean isAllPaused() {
        return pauses.find(Pause.ALL).isPresent();
    }

    /** The "pause everything" switch, if it is on. */
    public Optional<Pause> allPause() {
        return pauses.find(Pause.ALL);
    }

    /** This plan's own pause, if it has one (the "pause everything" switch is not looked at). */
    public Optional<Pause> planPause(String planId) {
        return Pause.ALL.equals(planId) ? Optional.empty() : pauses.find(planId);
    }

    /** Ids of the plans that are paused one by one. */
    public Set<String> pausedPlans() {
        return pauses.findAll().stream()
                .map(Pause::scope)
                .filter(scope -> !Pause.ALL.equals(scope))
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Every active pause. */
    public List<Pause> pauses() {
        return pauses.findAll();
    }

    private Pause pause(String scope, String what, String reason, String actor) {
        String cleanReason = reason == null || reason.isBlank() ? null : reason.trim();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        boolean wasPaused = pauses.find(scope).isPresent();
        // The pause is stored first, so the dispatcher starts nothing new while the runs are being stopped.
        pauses.upsert(scope, now, cleanReason);
        int cancelled = runs.cancelBecausePaused(Pause.ALL.equals(scope) ? null : scope);
        String stopped = cancelled == 0 ? "" : "; stopped %d active run(s)".formatted(cancelled);
        if (!wasPaused) {
            events.append(now, "pause", "paused " + what + (cleanReason == null ? "" : ": " + cleanReason) + stopped,
                    EventRepository.Subject.by(actor));
        } else if (cancelled > 0) {
            events.append(now, "pause", what + " is paused" + stopped, EventRepository.Subject.by(actor));
        }
        return pauses.find(scope).orElseThrow();
    }

    private boolean resume(String scope, String what, String actor) {
        boolean wasPaused = pauses.delete(scope);
        if (wasPaused) {
            events.append(clock.instant(), "resume", "resumed " + what, EventRepository.Subject.by(actor));
        }
        return wasPaused;
    }

    private void requirePlan(String planId) {
        if (planId == null || plans.findAll().stream().noneMatch(plan -> plan.id().equals(planId))) {
            throw new UnknownPlanException(planId);
        }
    }
}
