package com.gleanerdispatch.api;

import com.gleanerdispatch.api.TaskController.EstimateRequest;
import com.gleanerdispatch.api.TaskController.SpawnRequest;
import com.gleanerdispatch.api.TaskController.TaskRequest;
import com.gleanerdispatch.api.TaskController.WorkspaceRequest;
import com.gleanerdispatch.backlog.Delivery;
import com.gleanerdispatch.backlog.EnumText;
import com.gleanerdispatch.backlog.Intervals;
import com.gleanerdispatch.backlog.NewTask;
import com.gleanerdispatch.backlog.Task;
import com.gleanerdispatch.backlog.TaskDefinition;
import com.gleanerdispatch.backlog.TaskKind;
import com.gleanerdispatch.backlog.TaskSource;
import com.gleanerdispatch.backlog.Tier;

/**
 * Converts between the task body of the API ({@link TaskRequest}, words written as in the
 * YAML files) and the backlog's own types. Both ways, so an edit can start from what a task
 * is now, take the changes, and be read back exactly like a new task.
 */
final class TaskRequests {

    private TaskRequests() {
    }

    /**
     * The definition a request describes. Words are checked here (an unknown tier or kind is a
     * 400 that names the field); everything else is checked when the file text is read back.
     */
    static NewTask toNewTask(TaskRequest request) {
        WorkspaceRequest workspace = request.workspace();
        EstimateRequest estimate = request.estimate();
        SpawnRequest spawn = request.spawn();
        return new NewTask(
                request.id(),
                request.title(),
                EnumText.parse(Tier.class, request.tier(), "tier"),
                request.rank(),
                EnumText.parse(TaskKind.class, request.kind(), "kind"),
                request.prompt(),
                workspace != null ? new Task.Workspace(workspace.repo(), workspace.baseBranch()) : null,
                EnumText.parse(Delivery.class, request.delivery(), "delivery"),
                estimate != null ? estimate.costPercent() : null,
                estimate != null ? estimate.maxMinutes() : null,
                request.routeId(),
                request.deadline(),
                request.every() != null ? Intervals.parse(request.every()) : null,
                spawn != null
                        ? new Task.Spawn(EnumText.parse(Tier.class, spawn.tier(), "spawn.tier"), spawn.routeId(),
                                spawn.needsReview() == null || spawn.needsReview())
                        : null,
                request.needsReview(),
                request.enabled(),
                request.parentTaskId(),
                TaskSource.API);
    }

    /**
     * What a task file says, as the request that would file it again. Every field is spelled out
     * (the defaults the file left out included), so a merge patch on top of it is a complete task.
     */
    static TaskRequest fromDefinition(TaskDefinition task) {
        Task.Workspace workspace = task.workspace();
        Task.Estimate estimate = task.estimate();
        Task.Spawn spawn = task.spawn();
        return new TaskRequest(
                task.id(),
                task.title(),
                EnumText.of(task.tier()),
                task.rank(),
                EnumText.of(task.kind()),
                task.prompt(),
                workspace != null ? new WorkspaceRequest(workspace.repo(), workspace.baseBranch()) : null,
                EnumText.of(task.delivery()),
                estimate != null ? new EstimateRequest(estimate.costPercent(), estimate.maxMinutes()) : null,
                task.routeId(),
                task.deadline(),
                task.every() != null ? Intervals.format(task.every()) : null,
                spawn != null ? new SpawnRequest(EnumText.of(spawn.tier()), spawn.routeId(), spawn.needsReview()) : null,
                task.needsReview(),
                task.enabled(),
                task.parentTaskId());
    }
}
