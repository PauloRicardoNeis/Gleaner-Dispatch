package com.gleanerdispatch.cli;

/**
 * A problem the command line reports in one line and then stops: a mistyped command
 * (exit code 2), or a backend that is not running or said no (exit code 1).
 */
final class CliException extends RuntimeException {

    private final int exitCode;
    private final boolean missingFeature;

    private CliException(int exitCode, String message, boolean missingFeature) {
        super(message);
        this.exitCode = exitCode;
        this.missingFeature = missingFeature;
    }

    /** The command was typed wrongly: unknown option, missing argument, not a number. */
    static CliException usage(String message) {
        return new CliException(2, message, false);
    }

    /** The command was fine but could not be carried out. */
    static CliException failed(String message) {
        return new CliException(1, message, false);
    }

    /** The backend answered "no such endpoint": it is older than this command. */
    static CliException missingFeature(String message) {
        return new CliException(1, message, true);
    }

    int exitCode() {
        return exitCode;
    }

    boolean missingFeature() {
        return missingFeature;
    }
}
