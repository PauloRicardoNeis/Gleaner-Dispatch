package com.gleanerdispatch.runner;

/**
 * What the runner reports back when a run ends.
 *
 * @param status     succeeded, failed, timed_out or cancelled
 * @param message    the outcome in one or two sentences, for the owner
 * @param resultLink pull request URL, branch name or outbox file; null when nothing was delivered
 * @param branch     the branch that holds the work, when one exists
 * @param exitCode   exit code of the agent's process, or null when it never ran or was killed
 */
public record RunResult(RunStatus status, String message, String resultLink, String branch, Integer exitCode) {

    public static RunResult succeeded(String message, String resultLink, String branch, Integer exitCode) {
        return new RunResult(RunStatus.SUCCEEDED, message, resultLink, branch, exitCode);
    }

    public static RunResult failed(String message) {
        return new RunResult(RunStatus.FAILED, message, null, null, null);
    }

    public static RunResult failed(String message, String branch, Integer exitCode) {
        return new RunResult(RunStatus.FAILED, message, null, branch, exitCode);
    }
}
