package com.gleanerdispatch.dispatch;

/**
 * Whether the dispatcher really starts runs. {@code gleaner.dispatch.mode} sets the mode the app
 * starts in; the Settings page switches it while the app runs (see {@link ModeSwitch}).
 */
public enum DispatchMode {
    /** Decide and write down "would run X on Y", start nothing. The default. */
    DRY_RUN,
    /** Hand the chosen tasks to the {@link RunLauncher}. */
    LIVE
}
