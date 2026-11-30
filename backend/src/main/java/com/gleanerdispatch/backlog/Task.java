package com.gleanerdispatch.backlog;

import java.time.Duration;
import java.time.Instant;

/**
 * A unit of work waiting for leftover quota, as stored in the database. The fields up to
 * {@code file} are the definition, copied from the task's YAML file; status, lastRunAt,
 * createdAt and updatedAt are runtime fields that live only in the database.
 *
 * @param rank         lower runs first within the tier
 * @param workspace    the repository to work in; null for tasks that need none
 * @param routeId      which executors may take it, see {@link Route}
 * @param parentTaskId the evergreen task that filed this one, or null
 * @param needsReview  true when the task had to start as {@code needs_review}; {@code status} says whether it still waits
 * @param enabled      false means "never dispatch" (the {@code enabled: false} switch in the file)
 * @param deadline     soft deadline, or null
 * @param every        evergreen only: the shortest time between two runs, or null
 * @param spawn        how follow-up tasks filed by this task are created, or null if it files none
 * @param file         file name inside config/tasks
 * @param lastRunAt    evergreen only: when it last ran, or null
 */
public record Task(
        String id,
        String title,
        Tier tier,
        int rank,
        TaskKind kind,
        String prompt,
        Workspace workspace,
        Delivery delivery,
        Estimate estimate,
        String routeId,
        String parentTaskId,
        boolean needsReview,
        boolean enabled,
        Instant deadline,
        Duration every,
        Spawn spawn,
        TaskSource source,
        String file,
        TaskStatus status,
        Instant lastRunAt,
        Instant createdAt,
        Instant updatedAt) {

    /** Where a task works: a git repository and the branch new work starts from. */
    public record Workspace(String repo, String baseBranch) {
    }

    /**
     * The owner's guess of what one run costs.
     *
     * @param costPercent share of a weekly window, above 0 and at most 100
     * @param maxMinutes  wall-clock limit for one run
     */
    public record Estimate(double costPercent, int maxMinutes) {
    }

    /** Settings for tasks filed by this task ({@code output.spawn_tasks} in the file). */
    public record Spawn(Tier tier, String routeId, boolean needsReview) {
    }

    /** The definition part of this task, to compare with what the YAML file says now. */
    public TaskDefinition definition() {
        return new TaskDefinition(id, title, tier, rank, kind, prompt, workspace, delivery, estimate, routeId,
                parentTaskId, needsReview, enabled, deadline, every, spawn, source, file);
    }
}
