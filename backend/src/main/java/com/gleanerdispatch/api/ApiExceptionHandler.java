package com.gleanerdispatch.api;

import java.util.ArrayList;
import java.util.List;

import org.springframework.context.MessageSourceResolvable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import com.gleanerdispatch.backlog.TaskConflictException;
import com.gleanerdispatch.backlog.TaskNotFoundException;
import com.gleanerdispatch.backlog.UnknownExecutorException;
import com.gleanerdispatch.backlog.UnknownRouteException;
import com.gleanerdispatch.config.ConfigConflictException;
import com.gleanerdispatch.runner.collectors.UnknownCollectorException;
import com.gleanerdispatch.usage.UnknownPlanException;
import com.gleanerdispatch.usage.UnknownWindowException;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.ElementKind;
import jakarta.validation.Path;

/**
 * Turns errors into standard JSON error bodies (RFC 9457 problem details). Every body has a
 * {@code detail} written for a person: domain errors carry their own message, and a request
 * that fails validation gets a sentence that names the field, such as
 * "title must not be blank" or "limit must be at most 5000".
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler({ UnknownWindowException.class, UnknownPlanException.class, UnknownCollectorException.class })
    ProblemDetail usageNotFound(RuntimeException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    /** A config file that has a mistake, or cannot be changed safely: nothing was written. */
    @ExceptionHandler(ConfigConflictException.class)
    ProblemDetail configConflict(ConfigConflictException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler({ TaskNotFoundException.class, UnknownRouteException.class, UnknownExecutorException.class })
    ProblemDetail backlogNotFound(RuntimeException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    /** The request is fine but does not fit the task's state, e.g. approving a task that is running. */
    @ExceptionHandler(TaskConflictException.class)
    ProblemDetail backlogConflict(TaskConflictException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }

    // ---------------------------------------------------------------- requests that fail validation

    /** A JSON body with a field that breaks a rule, e.g. POST /api/tasks with a blank title. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail invalidBody(MethodArgumentNotValidException e) {
        List<String> problems = new ArrayList<>();
        for (FieldError error : e.getBindingResult().getFieldErrors()) {
            problems.add(error.getField() + " " + phrase(error.getCode(), limitOf(error), error.getDefaultMessage()));
        }
        for (ObjectError error : e.getBindingResult().getGlobalErrors()) {
            problems.add(error.getDefaultMessage());
        }
        return invalid(problems);
    }

    /**
     * A query or path parameter that breaks a rule, e.g. {@code limit=0}, on a controller marked
     * {@code @Validated}; or a body a controller checked itself, e.g. a task after an edit.
     */
    @ExceptionHandler(ConstraintViolationException.class)
    ProblemDetail invalidParameter(ConstraintViolationException e) {
        List<String> problems = new ArrayList<>();
        for (ConstraintViolation<?> violation : e.getConstraintViolations()) {
            String name = nameOf(violation.getPropertyPath());
            String rule = violation.getConstraintDescriptor().getAnnotation().annotationType().getSimpleName();
            Object limit = violation.getConstraintDescriptor().getAttributes().get("value");
            problems.add((name != null ? name + " " : "") + phrase(rule, limit, violation.getMessage()));
        }
        return invalid(problems);
    }

    /** The same kind of mistake, reported by Spring's own check of controller method parameters. */
    @ExceptionHandler(HandlerMethodValidationException.class)
    ProblemDetail invalidParameter(HandlerMethodValidationException e) {
        List<String> problems = new ArrayList<>();
        for (ParameterValidationResult result : e.getParameterValidationResults()) {
            String name = result.getMethodParameter().getParameterName();
            for (MessageSourceResolvable error : result.getResolvableErrors()) {
                String field = error instanceof FieldError fieldError ? fieldError.getField() : name;
                String[] codes = error.getCodes();
                String rule = codes == null || codes.length == 0 ? null : codes[codes.length - 1];
                problems.add((field != null ? field + " " : "") + phrase(rule, limitOf(error), error.getDefaultMessage()));
            }
        }
        return invalid(problems);
    }

    /** A parameter of the wrong type, e.g. {@code limit=many} or a {@code since} that is not a time. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ProblemDetail wrongType(MethodArgumentTypeMismatchException e) {
        Class<?> wanted = e.getRequiredType();
        String kind = wanted == null ? "value"
                : wanted == int.class || wanted == Integer.class || wanted == long.class || wanted == Long.class ? "whole number"
                : wanted == java.time.Instant.class ? "time such as 2026-11-30T12:00:00Z"
                : wanted.getSimpleName();
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "%s must be a %s, got '%s'".formatted(e.getName(), kind, e.getValue()));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    ProblemDetail missingParameter(MissingServletRequestParameterException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getParameterName() + " is required");
    }

    /** A body that is not JSON at all, or has a value of the wrong type. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ProblemDetail unreadableBody(HttpMessageNotReadableException e) {
        Throwable cause = e.getMostSpecificCause();
        String why = cause.getMessage() == null ? "" : ": " + cause.getMessage().lines().findFirst().orElse("");
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "The request body could not be read as JSON" + why);
    }

    /**
     * What a broken rule means, in the same English whatever language this computer is set to
     * (Bean Validation's own messages follow the system language).
     *
     * @param rule     the name of the constraint annotation: NotBlank, Min, ...
     * @param limit    the number in {@code @Min} or {@code @Max}, when there is one
     * @param fallback the validator's own message, used for rules not listed here
     */
    private static String phrase(String rule, Object limit, String fallback) {
        if (rule == null) {
            return fallback;
        }
        return switch (rule) {
            case "NotBlank" -> "must not be blank";
            case "NotNull" -> "is required";
            case "NotEmpty" -> "must not be empty";
            case "Min" -> limit != null ? "must be at least " + limit : fallback;
            case "Max" -> limit != null ? "must be at most " + limit : fallback;
            default -> fallback;
        };
    }

    /**
     * What the caller wrote. For a method parameter the path is "methodName.parameterName" and
     * the last part is the name; for a checked object it is the field, such as "workspace.repo".
     */
    private static String nameOf(Path path) {
        String last = null;
        boolean parameter = false;
        for (Path.Node node : path) {
            parameter |= node.getKind() == ElementKind.METHOD;
            last = node.getName();
        }
        String whole = path.toString();
        return parameter || whole.isEmpty() ? last : whole;
    }

    /** The number of a {@code @Min} or {@code @Max} rule: Spring keeps it as the error's second argument. */
    private static Object limitOf(MessageSourceResolvable error) {
        Object[] arguments = error.getArguments();
        return arguments != null && arguments.length > 1 && arguments[1] instanceof Number ? arguments[1] : null;
    }

    private static ProblemDetail invalid(List<String> problems) {
        List<String> sorted = problems.stream().sorted().toList();
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                sorted.isEmpty() ? "The request is not valid." : String.join("; ", sorted));
    }
}
