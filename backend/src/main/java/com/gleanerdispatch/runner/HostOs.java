package com.gleanerdispatch.runner;

import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * The kind of operating system the runner is on. Starting and stopping programs differs between
 * Windows and everything else (Linux, macOS); this is the one place that tells them apart.
 */
public enum HostOs {

    WINDOWS,
    UNIX;

    private static final HostOs CURRENT =
            System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? WINDOWS : UNIX;

    public static HostOs current() {
        return CURRENT;
    }

    public boolean isWindows() {
        return this == WINDOWS;
    }

    /**
     * A copy of environment variables that finds names the way this system does. Windows ignores
     * case and really calls its search path {@code Path}, so there {@code get("PATH")} finds it too.
     */
    public Map<String, String> environment(Map<String, String> variables) {
        if (!isWindows()) {
            return Map.copyOf(variables);
        }
        Map<String, String> copy = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        copy.putAll(variables);
        return copy;
    }
}
