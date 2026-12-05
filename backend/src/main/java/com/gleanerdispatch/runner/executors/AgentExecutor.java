package com.gleanerdispatch.runner.executors;

import com.gleanerdispatch.backlog.ExecutorType;
import com.gleanerdispatch.runner.RunContext;
import com.gleanerdispatch.runner.RunJob;
import com.gleanerdispatch.runner.RunResult;

/**
 * One tool that can do a job, for example the Claude Code CLI. The
 * {@link com.gleanerdispatch.runner.Runner} picks the implementation whose {@link #type()}
 * matches the job, calls {@link #execute} on a worker thread, and takes care of the time limit
 * and of cancelling.
 *
 * <p>To add a tool: implement this interface as a Spring bean. Nothing else needs to change.
 */
public interface AgentExecutor {

    /** The executor type from config/routes.yaml that this class handles. */
    ExecutorType type();

    /**
     * Does the whole job: prepare a place to work, run the agent, deliver the result. Blocks
     * until it is over. Start every child process with {@link RunContext#start}, so the runner
     * can stop it.
     *
     * @return how it ended; a thrown exception is reported as a failed run with the exception's message
     */
    RunResult execute(RunJob job, RunContext context) throws Exception;
}
