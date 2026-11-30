package com.gleanerdispatch.backlog;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;

/**
 * The rules that decide which ready task the dispatcher should try first. Kept apart from
 * the database so the rules can be read (and tested) on their own.
 *
 * <ol>
 * <li>Scheduled tasks whose deadline is near or already passed, earliest deadline first.</li>
 * <li>Then by tier: scheduled, backlog, evergreen.</li>
 * <li>Within a tier by rank, lowest first; ties go to the task created first.</li>
 * </ol>
 */
public final class CandidateOrder {

    private CandidateOrder() {
    }

    /** True for a scheduled task whose deadline is at most {@code promotion} away (or already passed). */
    public static boolean isPromoted(Task task, Instant now, Duration promotion) {
        return task.tier() == Tier.SCHEDULED
                && task.deadline() != null
                && !task.deadline().isAfter(now.plus(promotion));
    }

    /**
     * False only for an evergreen template that ran less than {@code every} ago.
     * A template without {@code every} is always due.
     */
    public static boolean isDue(Task task, Instant now) {
        if (task.tier() != Tier.EVERGREEN || task.every() == null || task.lastRunAt() == null) {
            return true;
        }
        return !now.isBefore(task.lastRunAt().plus(task.every()));
    }

    /** Sorts tasks into dispatch order, first to run first. */
    public static Comparator<Task> comparator(Instant now, Duration promotion) {
        return Comparator
                .comparing((Task t) -> !isPromoted(t, now, promotion))
                .thenComparing(t -> isPromoted(t, now, promotion) ? t.deadline() : Instant.MIN)
                .thenComparing(Task::tier)
                .thenComparingInt(Task::rank)
                .thenComparing(Task::createdAt)
                .thenComparing(Task::id);
    }
}
