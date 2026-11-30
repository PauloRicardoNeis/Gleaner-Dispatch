package com.gleanerdispatch.api;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.gleanerdispatch.backlog.TaskConflictException;
import com.gleanerdispatch.backlog.TaskNotFoundException;
import com.gleanerdispatch.backlog.UnknownRouteException;
import com.gleanerdispatch.usage.UnknownWindowException;

/** Turns domain errors into standard JSON error bodies (RFC 9457 problem details). */
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(UnknownWindowException.class)
    ProblemDetail unknownWindow(UnknownWindowException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler({ TaskNotFoundException.class, UnknownRouteException.class })
    ProblemDetail backlogNotFound(RuntimeException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    /** The request is fine but does not fit the task's state, e.g. approving a task that is running. */
    @ExceptionHandler(TaskConflictException.class)
    ProblemDetail backlogConflict(TaskConflictException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }
}
