package com.gleanerdispatch.api;

import java.net.URI;
import java.time.Instant;
import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gleanerdispatch.backlog.BacklogService;
import com.gleanerdispatch.backlog.Delivery;
import com.gleanerdispatch.backlog.EnumText;
import com.gleanerdispatch.backlog.Intervals;
import com.gleanerdispatch.backlog.NewTask;
import com.gleanerdispatch.backlog.Task;
import com.gleanerdispatch.backlog.TaskKind;
import com.gleanerdispatch.backlog.TaskSource;
import com.gleanerdispatch.backlog.TaskStatus;
import com.gleanerdispatch.backlog.Tier;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * The backlog over HTTP: list tasks, file a new one (this is how other agents add work),
 * and the owner's buttons: approve, cancel, pause, resume, change rank.
 */
@RestController
@RequestMapping("/api/tasks")
public class TaskController {

    /**
     * Body of POST /api/tasks. Only title, kind and prompt are required (and workspace.repo
     * for a code task). Words such as tier and delivery are written as in the YAML files
     * ({@code backlog}, {@code pull_request}); upper case works too.
     *
     * @param id          optional slug; made from the title when left out
     * @param every       evergreen interval such as {@code 7d} or {@code 12h}
     * @param needsReview defaults to true: the task waits for approval before it can run
     */
    public record TaskRequest(
            String id,
            @NotBlank String title,
            String tier,
            Integer rank,
            @NotBlank String kind,
            @NotBlank String prompt,
            @Valid WorkspaceRequest workspace,
            String delivery,
            @Valid EstimateRequest estimate,
            String routeId,
            Instant deadline,
            String every,
            SpawnRequest spawn,
            Boolean needsReview,
            String parentTaskId) {
    }

    public record WorkspaceRequest(@NotBlank String repo, String baseBranch) {
    }

    public record EstimateRequest(Double costPercent, Integer maxMinutes) {
    }

    /** Settings for follow-up tasks an evergreen template files. needsReview defaults to true. */
    public record SpawnRequest(String tier, String routeId, Boolean needsReview) {
    }

    /** Body of PATCH /api/tasks/{id}. */
    public record TaskPatch(@NotNull Integer rank) {
    }

    private final BacklogService backlog;

    public TaskController(BacklogService backlog) {
        this.backlog = backlog;
    }

    /**
     * Tasks in tier, rank and creation order. Without {@code status}, every task except removed
     * ones; filters are written in lower case, for example {@code ?status=needs_review&tier=backlog}.
     */
    @GetMapping
    public List<Task> list(@RequestParam(required = false) String status, @RequestParam(required = false) String tier) {
        return backlog.tasks(EnumText.parse(TaskStatus.class, status, "status"), EnumText.parse(Tier.class, tier, "tier"));
    }

    @GetMapping("/{id}")
    public Task one(@PathVariable String id) {
        return backlog.get(id);
    }

    /** Files a task: writes config/tasks/&lt;id&gt;.yaml. It starts as needs_review unless needsReview is false. */
    @PostMapping
    public ResponseEntity<Task> create(@Valid @RequestBody TaskRequest request) {
        WorkspaceRequest workspace = request.workspace();
        EstimateRequest estimate = request.estimate();
        SpawnRequest spawn = request.spawn();
        Task created = backlog.create(new NewTask(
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
                request.parentTaskId(),
                TaskSource.API));
        return ResponseEntity.created(URI.create("/api/tasks/" + created.id())).body(created);
    }

    /** needs_review to ready. */
    @PostMapping("/{id}/approve")
    public Task approve(@PathVariable String id) {
        return backlog.approve(id);
    }

    /** Takes the task out of the queue for good. */
    @PostMapping("/{id}/cancel")
    public Task cancel(@PathVariable String id) {
        return backlog.cancel(id);
    }

    /** ready to paused. */
    @PostMapping("/{id}/pause")
    public Task pause(@PathVariable String id) {
        return backlog.pause(id);
    }

    /** paused (or failed) back to ready. */
    @PostMapping("/{id}/resume")
    public Task resume(@PathVariable String id) {
        return backlog.resume(id);
    }

    /** Changes the rank. The new rank is written into the task's YAML file. */
    @PatchMapping("/{id}")
    public Task patch(@PathVariable String id, @Valid @RequestBody TaskPatch patch) {
        return backlog.setRank(id, patch.rank());
    }
}
