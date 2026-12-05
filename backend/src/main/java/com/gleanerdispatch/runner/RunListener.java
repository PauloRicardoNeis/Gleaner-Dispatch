package com.gleanerdispatch.runner;

/**
 * How the runner tells the control plane what happened to a job. Both methods are called from
 * a runner thread: {@code started} at most once, then {@code finished} exactly once. The one
 * exception is a shutdown of the app, see {@link Runner#shutdown()}.
 */
public interface RunListener {

    /** A worker picked the job up; the agent is about to start. */
    void started(long runId);

    /** The job is over, successfully or not. */
    void finished(long runId, RunResult result);
}
