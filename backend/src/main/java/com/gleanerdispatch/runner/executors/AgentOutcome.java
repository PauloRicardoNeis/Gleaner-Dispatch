package com.gleanerdispatch.runner.executors;

/**
 * How the agent's process ended, in the words the run's message is built from. Each CLI agent
 * reads its own output format and fills this in; the shared flow in {@link CliAgentExecutor}
 * never looks at that format.
 *
 * @param exitCode exit code of the agent's process
 * @param failure  null when the agent finished its work; otherwise a whole sentence saying what went wrong
 * @param answer   the agent's final answer, or an empty string when it gave none
 * @param effort   added after "finished" in the summary, for example {@code " in 3 turn(s)"}; may be empty
 * @param warning  a sentence added to the run's message, starting with a space, for example about
 *                 refused tool calls; may be empty
 */
record AgentOutcome(int exitCode, String failure, String answer, String effort, String warning) {

    static AgentOutcome finished(int exitCode, String answer, String effort, String warning) {
        return new AgentOutcome(exitCode, null, answer, effort, warning);
    }

    static AgentOutcome failed(int exitCode, String failure) {
        return new AgentOutcome(exitCode, failure, "", "", "");
    }

    boolean ok() {
        return failure == null;
    }

    /**
     * The text as one short line without a final full stop, to be put inside a sentence that
     * adds its own.
     */
    static String shorten(String text) {
        String oneLine = text.strip().replaceAll("\\s+", " ").replaceAll("\\.+$", "");
        return oneLine.length() > 300 ? oneLine.substring(0, 300) + "…" : oneLine;
    }
}
