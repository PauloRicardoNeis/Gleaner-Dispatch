package com.gleanerdispatch.forecast;

/** Whether a forecast can be trusted. Stored in lower case in the database. */
public enum ForecastStatus {
    /** Enough fresh history; the spendable amount follows the caution rule. */
    OK,
    /** Too little history to know the normal burn; nothing is spendable. */
    COLD_START,
    /** The latest reading is too old, or the window has reset since; nothing is spendable. */
    STALE
}
