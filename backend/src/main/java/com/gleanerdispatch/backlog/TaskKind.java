package com.gleanerdispatch.backlog;

/** What a task produces. */
public enum TaskKind {
    /** Changes to a repository, delivered as a branch, commit, pull request or cloud agent session. */
    CODE,
    /** A text answer, saved as a file in the outbox. */
    CHAT,
    /** A single file such as an image, a texture or a 3D model. */
    ASSET
}
