package com.gleanerdispatch.runner;

import java.time.Duration;

import com.gleanerdispatch.backlog.Delivery;
import com.gleanerdispatch.backlog.ExecutorType;
import com.gleanerdispatch.backlog.TaskKind;

/**
 * Everything the runner needs to do one run, and nothing else. This is the message that
 * crosses from the control plane to the runner: plain values only, so it could be sent as
 * JSON to a runner on another machine later.
 *
 * @param runId      the control plane's id for this attempt
 * @param taskTitle  used in commit messages and pull request titles
 * @param prompt     sent to the agent exactly as it is
 * @param repo       code tasks: the owner's repository ({@code ~} allowed); null for tasks without one
 * @param baseBranch code tasks: the branch new work starts from; the agent never works on it
 * @param branch     code tasks: the new branch for this run, e.g. {@code gleaner/<task>-<run>}
 * @param timeout    wall-clock limit; the runner stops the run when it is exceeded
 * @param model      model name to ask for, or null for the tool's default
 * @param paths      where this run may write
 */
public record RunJob(
        long runId,
        String taskId,
        String taskTitle,
        TaskKind kind,
        String prompt,
        String repo,
        String baseBranch,
        Delivery delivery,
        String branch,
        Duration timeout,
        String executorId,
        ExecutorType executorType,
        String model,
        RunPaths paths) {
}
