package com.gleanerdispatch.backlog;

import java.time.Duration;
import java.time.Instant;

/**
 * A task that has not been filed yet: the input of {@link BacklogService#create(NewTask)}.
 * Only title, kind and prompt are required (plus a workspace for code tasks). Every null
 * field gets the same default as a field left out of a task file, with one exception:
 * {@code needsReview} null means true, because tasks filed by agents wait for approval.
 *
 * @param id           slug used as id and file name; null makes one from the title
 * @param costPercent  estimated share of a weekly window
 * @param routeId      null picks the default route for the kind
 * @param parentTaskId the evergreen task that spawned this one, or null
 * @param source       null means {@link TaskSource#API}
 */
public record NewTask(
        String id,
        String title,
        Tier tier,
        Integer rank,
        TaskKind kind,
        String prompt,
        Task.Workspace workspace,
        Delivery delivery,
        Double costPercent,
        Integer maxMinutes,
        String routeId,
        Instant deadline,
        Duration every,
        Task.Spawn spawn,
        Boolean needsReview,
        String parentTaskId,
        TaskSource source) {
}
