package com.gleanerdispatch.cli;

import java.io.PrintStream;

import tools.jackson.databind.JsonNode;

/**
 * What every command needs to do its work: the backend to ask, where to print, and how to
 * word times and unknown JSON.
 *
 * @param api    the running backend
 * @param out    where results are printed
 * @param format times, durations and percentages as text
 * @param text   prints JSON of any shape as text
 */
record CliContext(ApiClient api, PrintStream out, Format format, JsonText text) {

    /**
     * Prints the answer as the backend sent it when the user asked for {@code --json}.
     * Returns true when it did, so the command can stop there.
     */
    boolean printedRaw(CliArgs args, String body) {
        if (!args.flag("json")) {
            return false;
        }
        out.println(body == null || body.isBlank() ? "{}" : body.strip());
        return true;
    }

    /** Prints text that already ends with a line break. */
    void print(String block) {
        out.print(block);
    }

    /** One confirmation line, then whatever the backend answered (nothing for an empty answer). */
    void printResult(String headline, JsonNode answer) {
        out.println(headline);
        if (answer != null && !answer.isNull() && !answer.isEmpty()) {
            out.print(text.describe(answer, "  "));
        }
    }
}
