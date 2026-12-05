package com.gleanerdispatch.usage;

/** Where a usage reading came from. Stored in lower case in the database. */
public enum SampleSource {
    /** A provider's usage endpoint, e.g. the Claude OAuth usage API. */
    OAUTH_USAGE,
    /** Output of a provider's CLI, e.g. Codex rate limits. */
    CLI,
    /** Parsed from local log files. */
    LOGS,
    /** Measured before and after one of this app's own runs. */
    OWN_RUNS,
    /** Typed in by a person. */
    MANUAL
}
