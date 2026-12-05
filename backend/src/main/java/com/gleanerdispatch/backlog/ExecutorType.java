package com.gleanerdispatch.backlog;

/** Which tool an executor wraps. The runner slice adds one implementation per type. */
public enum ExecutorType {
    /** Claude Code CLI in headless mode on this computer. */
    CLAUDE_CODE,
    /** Codex CLI on this computer. */
    CODEX,
    /** A Codex cloud task that opens a pull request. */
    CODEX_CLOUD,
    /** A plain API call with a model name. */
    API
}
