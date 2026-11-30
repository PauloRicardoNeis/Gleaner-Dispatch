package com.gleanerdispatch.backlog;

/** Priority tier of a task. The dispatcher takes tiers in this order. */
public enum Tier {
    /** Finite tasks with a soft deadline. They run first, and jump the queue when the deadline is near. */
    SCHEDULED,
    /** Finite tasks with no deadline, ordered by rank. */
    BACKLOG,
    /** Templates that can run again and again; the last-resort sink for leftover quota. */
    EVERGREEN
}
