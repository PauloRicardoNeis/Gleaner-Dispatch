package com.gleanerdispatch.runner.executors;

import java.util.List;

/**
 * One start of a CLI agent, as its executor sees it: the command line to run, a listener for
 * what the agent prints, and at the end the reading of how it went. A session is used for one
 * process and then closed; anything it set aside for that process (a file the agent writes
 * its answer to, say) is removed on close.
 */
interface AgentSession extends AutoCloseable {

    /** The exact command line, without the prompt (which goes to the process's standard input). */
    List<String> command();

    /**
     * Called for every line the agent prints to standard output, on the thread that reads it.
     * The line is already in the transcript; this is the session's chance to pick out what it
     * needs for {@link #outcome}.
     */
    void onOutput(String line);

    /**
     * Called once, after the process has ended and all its output was read.
     *
     * @param lastErrors the last few lines of the agent's error output, joined with {@code " | "}; may be empty
     */
    AgentOutcome outcome(int exitCode, String lastErrors);

    @Override
    void close();
}
