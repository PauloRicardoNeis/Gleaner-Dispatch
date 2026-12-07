package com.gleanerdispatch.api;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.springframework.http.MediaType;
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
import com.gleanerdispatch.backlog.EnumText;
import com.gleanerdispatch.backlog.Task;
import com.gleanerdispatch.backlog.TaskDefinition;
import com.gleanerdispatch.backlog.TaskStatus;
import com.gleanerdispatch.backlog.Tier;

import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.NotBlank;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The backlog over HTTP: list tasks, file a new one (this is how other agents add work),
 * and the owner's buttons: approve, cancel, pause, resume, edit.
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
     * @param enabled     defaults to true; false keeps the task from being dispatched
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
            Boolean enabled,
            String parentTaskId) {
    }

    public record WorkspaceRequest(@NotBlank String repo, String baseBranch) {
    }

    public record EstimateRequest(Double costPercent, Integer maxMinutes) {
    }

    /** Settings for follow-up tasks an evergreen template files. needsReview defaults to true. */
    public record SpawnRequest(String tier, String routeId, Boolean needsReview) {
    }

    /**
     * Body of PATCH /api/tasks/{id}, a JSON Merge Patch: only the fields to change. A field set
     * to null goes back to its default (a deadline or an interval goes away); a nested object
     * such as workspace is merged field by field. The id, the parent and the source cannot be
     * changed. This record only describes the body for the API documentation; the patch is
     * applied to the task as it is and the result is checked as a {@link TaskRequest}.
     */
    @Schema(description = "Fields to change (JSON Merge Patch). null resets a field to its default.")
    public record TaskChanges(
            @Schema(types = { "string", "null" }) String title,
            @Schema(types = { "string", "null" }) String tier,
            @Schema(types = { "integer", "null" }, format = "int32") Integer rank,
            @Schema(types = { "string", "null" }) String kind,
            @Schema(types = { "string", "null" }) String prompt,
            @Schema(types = { "object", "null" }) WorkspaceChanges workspace,
            @Schema(types = { "string", "null" }) String delivery,
            @Schema(types = { "object", "null" }) EstimateChanges estimate,
            @Schema(types = { "string", "null" }) String routeId,
            @Schema(types = { "string", "null" }, format = "date-time") Instant deadline,
            @Schema(types = { "string", "null" }) String every,
            @Schema(types = { "object", "null" }) SpawnRequest spawn,
            @Schema(types = { "boolean", "null" }) Boolean needsReview,
            @Schema(types = { "boolean", "null" }) Boolean enabled) {
    }

    public record WorkspaceChanges(
            @Schema(types = { "string", "null" }) String repo,
            @Schema(types = { "string", "null" }) String baseBranch) {
    }

    public record EstimateChanges(
            @Schema(types = { "number", "null" }, format = "double") Double costPercent,
            @Schema(types = { "integer", "null" }, format = "int32") Integer maxMinutes) {
    }

    /** The media type of RFC 7396; plain application/json is accepted too. */
    static final String MERGE_PATCH_JSON = "application/merge-patch+json";

    private final BacklogService backlog;
    private final JsonMapper json;
    private final Validator validator;

    public TaskController(BacklogService backlog, JsonMapper json, Validator validator) {
        this.backlog = backlog;
        this.json = json;
        this.validator = validator;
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
        Task created = backlog.create(TaskRequests.toNewTask(request));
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

    /**
     * Edits a task. The body holds only the fields to change (see {@link TaskChanges}). The
     * backlog hands over what the task's file says at that moment; the changes are merged into
     * that, and the result is checked like a new task and written to the task's file. A change
     * of the rank alone rewrites just the rank line of the file. 400 for a bad or unknown field
     * or an attempt to change the id or parent, 409 while the task runs or when its file is gone
     * or does not read.
     */
    @PatchMapping(path = "/{id}", consumes = { MediaType.APPLICATION_JSON_VALUE, MERGE_PATCH_JSON })
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = TaskChanges.class)))
    public Task patch(@PathVariable String id, @RequestBody JsonNode changes) {
        if (!changes.isObject()) {
            throw new IllegalArgumentException("The request body must be a JSON object with the fields to change");
        }
        return backlog.update(id, current -> TaskRequests.toNewTask(merge(current, changes)));
    }

    /** The task in its file with the changes on top, read and checked like the body of {@code POST}. */
    private TaskRequest merge(TaskDefinition current, JsonNode changes) {
        JsonNode merged = JsonMergePatch.apply(json.valueToTree(TaskRequests.fromDefinition(current)), changes);
        TaskRequest edited;
        try {
            edited = json.readerFor(TaskRequest.class)
                    .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(merged);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("The request body could not be read: "
                    + e.getOriginalMessage().lines().findFirst().orElse(""));
        }
        Set<ConstraintViolation<TaskRequest>> problems = validator.validate(edited);
        if (!problems.isEmpty()) {
            throw new ConstraintViolationException(problems);
        }
        return edited;
    }
}
