package com.gleanerdispatch.backlog;

import java.time.Duration;
import java.time.Instant;

/**
 * What one task file says, after defaults are filled in and every field is checked.
 * {@link TaskFileReader} produces it; {@link BacklogService#sync()} copies it into the database.
 * The fields mean the same as in {@link Task}.
 */
public record TaskDefinition(
        String id,
        String title,
        Tier tier,
        int rank,
        TaskKind kind,
        String prompt,
        Task.Workspace workspace,
        Delivery delivery,
        Task.Estimate estimate,
        String routeId,
        String parentTaskId,
        boolean needsReview,
        boolean enabled,
        Instant deadline,
        Duration every,
        Task.Spawn spawn,
        TaskSource source,
        String file) {

    /** The status a task gets the first time it is seen (or when its file comes back). */
    public TaskStatus initialStatus() {
        return needsReview ? TaskStatus.NEEDS_REVIEW : TaskStatus.READY;
    }
}
