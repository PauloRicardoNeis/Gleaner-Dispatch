package com.gleanerdispatch.api;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gleanerdispatch.backlog.EnumText;
import com.gleanerdispatch.dispatch.Run;
import com.gleanerdispatch.dispatch.RunConflictException;
import com.gleanerdispatch.dispatch.RunNotFoundException;
import com.gleanerdispatch.dispatch.RunService;

/**
 * Runs over HTTP: the list, one run, its transcript, the cancel button, and "run now", the
 * owner's manual trigger that starts a task without waiting for the forecast.
 */
@RestController
public class RunController {

    private static final int MAX_LIMIT = 200;

    /**
     * Optional body of POST /api/tasks/{id}/run-now.
     *
     * @param executorId the executor to try; left out, the first executor of the task's route is used
     */
    public record RunNowRequest(String executorId) {
    }

    private final RunService runs;

    public RunController(RunService runs) {
        this.runs = runs;
    }

    /** The latest runs, newest first. {@code limit} is 1 to 200, 20 when left out. */
    @GetMapping("/api/runs")
    public List<Run> list(@RequestParam(defaultValue = "20") int limit) {
        return runs.recent(Math.max(1, Math.min(limit, MAX_LIMIT)));
    }

    @GetMapping("/api/runs/{id}")
    public Run one(@PathVariable long id) {
        return runs.find(id).orElseThrow(() -> new RunNotFoundException(id));
    }

    /**
     * The run's audit trail as plain text: one JSON object per line, written while the run
     * happens, so this also works as a live view of a run in progress.
     */
    @GetMapping(value = "/api/runs/{id}/transcript", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<Resource> transcript(@PathVariable long id) {
        Run run = one(id);
        if (run.transcriptPath() == null || !Files.isRegularFile(Path.of(run.transcriptPath()))) {
            throw new RunNotFoundException("Run " + id + " has no transcript (yet).");
        }
        return ResponseEntity.ok()
                .contentType(new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8))
                .body(new FileSystemResource(run.transcriptPath()));
    }

    /**
     * Stops an active run. The agent's processes are killed; the answer shows the run as it is
     * right now, and a moment later its status is {@code CANCELLED}. 409 when the run is already over.
     */
    @PostMapping("/api/runs/{id}/cancel")
    public Run cancel(@PathVariable long id) {
        Run run = one(id);
        if (!runs.cancel(id)) {
            throw new RunConflictException("Run %d is already over (%s).".formatted(id, EnumText.of(run.status())));
        }
        return one(id);
    }

    /**
     * Starts the task now, skipping the forecast: a way to try an executor by hand. The task
     * must be {@code ready} and its plan must have no active run (409 otherwise). Answers at
     * once with the new run; follow it with GET /api/runs/{id}.
     */
    @PostMapping("/api/tasks/{id}/run-now")
    public ResponseEntity<Run> runNow(@PathVariable String id, @RequestBody(required = false) RunNowRequest request) {
        Run run = runs.runNow(id, request != null ? request.executorId() : null);
        return ResponseEntity.created(URI.create("/api/runs/" + run.id())).body(run);
    }

    @ExceptionHandler(RunNotFoundException.class)
    ProblemDetail runNotFound(RunNotFoundException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(RunConflictException.class)
    ProblemDetail runConflict(RunConflictException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }
}
