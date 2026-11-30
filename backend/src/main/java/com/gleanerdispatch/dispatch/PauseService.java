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

/**
 * The kill switch: pause everything, or one plan. A pause stops the dispatcher from handing
 * out new work; it is stored in the database, so it is still on after a restart. Each real
 * change writes a {@code pause} or {@code resume} event; pausing what is already paused only
 * updates the reason.
 */
@Service
public class PauseService {

    private final PauseRepository pauses;
    private final PlanRepository plans;
    private final EventRepository events;
    private final Clock clock;

    public PauseService(PauseRepository pauses, PlanRepository plans, EventRepository events, Clock clock) {
        this.pauses = pauses;
        this.plans = plans;
        this.events = events;
        this.clock = clock;
    }

    /** Stops all dispatch until {@link #resumeAll()}. Pauses of single plans are kept as they are. */
    public Pause pauseAll(String reason) {
        return pause(Pause.ALL, "everything", reason);
    }

    /**
     * Lifts the "pause everything" switch. Plans that were paused one by one stay paused.
     *
     * @return false when nothing was paused
     */
    public boolean resumeAll() {
        return resume(Pause.ALL, "everything");
    }

    /** @throws UnknownPlanException when there is no such plan */
    public Pause pausePlan(String planId, String reason) {
        requirePlan(planId);
        return pause(planId, "plan " + planId, reason);
    }

    /**
     * @return false when the plan was not paused
     * @throws UnknownPlanException when there is no such plan
     */
    public boolean resumePlan(String planId) {
        requirePlan(planId);
        return resume(planId, "plan " + planId);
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

    private Pause pause(String scope, String what, String reason) {
        String cleanReason = reason == null || reason.isBlank() ? null : reason.trim();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        boolean wasPaused = pauses.find(scope).isPresent();
        pauses.upsert(scope, now, cleanReason);
        if (!wasPaused) {
            events.append(now, "pause", "paused " + what + (cleanReason == null ? "" : ": " + cleanReason));
        }
        return pauses.find(scope).orElseThrow();
    }

    private boolean resume(String scope, String what) {
        boolean wasPaused = pauses.delete(scope);
        if (wasPaused) {
            events.append(clock.instant(), "resume", "resumed " + what);
        }
        return wasPaused;
    }

    private void requirePlan(String planId) {
        if (planId == null || plans.findAll().stream().noneMatch(plan -> plan.id().equals(planId))) {
            throw new UnknownPlanException(planId);
        }
    }
}
