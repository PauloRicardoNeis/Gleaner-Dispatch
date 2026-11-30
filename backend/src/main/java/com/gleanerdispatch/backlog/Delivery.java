package com.gleanerdispatch.backlog;

/** How the result of a task reaches the owner. */
public enum Delivery {
    /** Code: a new local branch, left for review. */
    BRANCH,
    /** Code: a commit on a new local branch. */
    COMMIT,
    /** Code: a draft pull request. */
    PULL_REQUEST,
    /** Code: handed to a cloud agent, which opens the pull request itself. */
    CLOUD_AGENT,
    /** Chat and asset tasks: a file in the outbox folder. */
    FILE;

    /** True for the pathways that only make sense for {@link TaskKind#CODE}. */
    public boolean isForCode() {
        return this != FILE;
    }
}
