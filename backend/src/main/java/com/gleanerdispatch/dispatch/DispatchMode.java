package com.gleanerdispatch.dispatch;

/** Whether the dispatcher really starts runs. Set by {@code gleaner.dispatch.mode}. */
public enum DispatchMode {
    /** Decide and write down "would run X on Y", start nothing. The default. */
    DRY_RUN,
    /** Hand the chosen tasks to the {@link RunLauncher}. */
    LIVE
}
