package com.gleanerdispatch.api;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.gleanerdispatch.backlog.BacklogService;
import com.gleanerdispatch.dispatch.EstimateService;
import com.gleanerdispatch.dispatch.TaskEstimate;

/**
 * What the dispatcher expects each task to cost, over HTTP. The task itself
 * ({@code GET /api/tasks/{id}}) shows the owner's guess from the task's file; these two calls
 * show the estimate that is really used, which past runs may have moved, and say where it
 * comes from.
 */
@RestController
public class EstimateController {

    private final BacklogService backlog;
    private final EstimateService estimates;

    public EstimateController(BacklogService backlog, EstimateService estimates) {
        this.backlog = backlog;
        this.estimates = estimates;
    }

    /** The estimate of every task that is not removed, in the order of {@code GET /api/tasks}. */
    @GetMapping("/api/estimates")
    public List<TaskEstimate> all() {
        return backlog.tasks(null, null).stream().map(estimates::estimateFor).toList();
    }

    /** The estimate of one task. 404 when there is no such task. */
    @GetMapping("/api/tasks/{id}/estimate")
    public TaskEstimate one(@PathVariable String id) {
        return estimates.estimateFor(backlog.get(id));
    }
}
