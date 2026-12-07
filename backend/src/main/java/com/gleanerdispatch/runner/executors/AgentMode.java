package com.gleanerdispatch.runner.executors;

/** What an agent is started for, which decides what it is allowed to do. */
public enum AgentMode {
    /** Works in a git worktree and may change files there. */
    CODE,
    /** Works in an empty folder and must not be able to change anything; its final answer is the result. */
    CHAT,
    /** Works in an empty folder and may write files only there; the files it leaves are the result. */
    ASSET
}
