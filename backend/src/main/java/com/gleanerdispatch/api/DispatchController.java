package com.gleanerdispatch.api;

import java.time.Instant;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gleanerdispatch.dispatch.DispatchDecision;
import com.gleanerdispatch.dispatch.DispatchService;
import com.gleanerdispatch.dispatch.DispatchStatus;
import com.gleanerdispatch.dispatch.PauseService;
import com.gleanerdispatch.dispatch.UnknownPlanException;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * The dispatcher's view and the kill switch: what it would run (or ran) and why, plus pause
 * and resume for everything or for one plan.
 */
@RestController
@Validated
public class DispatchController {

    /**
     * Body of pause and resume. The whole body may be left out.
     *
     * @param planId the plan to pause or resume; null or blank means everything
     * @param reason free text shown next to the pause; ignored on resume
     */
    public record PauseRequest(String planId, String reason) {
    }

    private final DispatchService dispatch;
    private final PauseService pauses;

    public DispatchController(DispatchService dispatch, PauseService pauses) {
        this.dispatch = dispatch;
        this.pauses = pauses;
    }

    /** Mode, pauses, each plan's budget with the forecasts behind it, and the latest pass's decisions. */
    @GetMapping("/api/dispatch")
    public DispatchStatus status() {
        return dispatch.status();
    }

    /** Pauses one plan, or everything when no plan is named. Returns the new state. */
    @PostMapping("/api/dispatch/pause")
    public DispatchStatus pause(@RequestBody(required = false) PauseRequest request,
            @RequestHeader(name = Client.HEADER, required = false) String client) {
        String reason = request == null ? null : request.reason();
        if (names(request)) {
            pauses.pausePlan(request.planId().trim(), reason, Client.name(client));
        } else {
            pauses.pauseAll(reason, Client.name(client));
        }
        return dispatch.status();
    }

    /**
     * Resumes one plan, or lifts "pause everything" when no plan is named (plans paused one by
     * one stay paused). Resuming what is not paused changes nothing. Returns the new state.
     */
    @PostMapping("/api/dispatch/resume")
    public DispatchStatus resume(@RequestBody(required = false) PauseRequest request,
            @RequestHeader(name = Client.HEADER, required = false) String client) {
        if (names(request)) {
            pauses.resumePlan(request.planId().trim(), Client.name(client));
        } else {
            pauses.resumeAll(Client.name(client));
        }
        return dispatch.status();
    }

    /**
     * Past decisions, newest first, optionally only those made at or after {@code since}.
     * With {@code runId}, only the decision that started that run: one entry, or none for a run
     * started by hand, before decisions recorded their run, or whose decision is too old to keep.
     */
    @GetMapping("/api/dispatch/decisions")
    public List<DispatchDecision> decisions(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant since,
            @RequestParam(required = false) Long runId,
            @RequestParam(defaultValue = "200") @Min(1) @Max(5000) int limit) {
        return dispatch.decisions(since, runId, limit);
    }

    private static boolean names(PauseRequest request) {
        return request != null && request.planId() != null && !request.planId().isBlank();
    }

    @ExceptionHandler(UnknownPlanException.class)
    ProblemDetail unknownPlan(UnknownPlanException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }
}
