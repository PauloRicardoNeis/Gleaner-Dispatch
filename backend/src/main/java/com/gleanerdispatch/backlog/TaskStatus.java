package com.gleanerdispatch.backlog;

/**
 * Where a task is in its life. Stored only in the database (lower case), never in the YAML file.
 *
 * <pre>
 * needs_review --approve--> ready --dispatcher--> running --> done | failed
 *                           ready --pause--> paused --resume--> ready
 * </pre>
 */
public enum TaskStatus {
    /** Waiting for the owner's approval. Tasks filed by agents and spawned tasks start here. */
    NEEDS_REVIEW,
    /** May be dispatched. */
    READY,
    /** A run is in progress. */
    RUNNING,
    /** Finished. Evergreen templates never get here; they go back to {@link #READY}. */
    DONE,
    /** The last run failed. {@code resume} puts it back in the queue. */
    FAILED,
    /** The owner said no. */
    CANCELLED,
    /** Set aside by the owner; {@code resume} puts it back in the queue. */
    PAUSED,
    /** Its YAML file disappeared. The row stays because runs point at it. */
    REMOVED
}
