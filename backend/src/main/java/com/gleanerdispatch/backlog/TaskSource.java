package com.gleanerdispatch.backlog;

/** Who wrote a task's YAML file. */
public enum TaskSource {
    /** Written by hand in config/tasks. */
    YAML,
    /** Filed through {@code POST /api/tasks} (an agent, the CLI or the dashboard). */
    API
}
