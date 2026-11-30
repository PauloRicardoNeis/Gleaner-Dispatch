package com.gleanerdispatch.forecast;

import java.util.List;

import com.gleanerdispatch.usage.Caution;
import com.gleanerdispatch.usage.UsageWindow;

/**
 * Turns a leftover forecast into the amount the app may spend, using the plan's caution settings:
 *
 * <pre>
 * reserve(t)   = floor + (start reserve - floor) x hours to reset / window hours
 * spendable(t) = max(0, leftover at the caution percentile - reserve(t))
 * </pre>
 *
 * and nothing is spendable inside the plan's protected last hours. Those hours are about the
 * plan's longest window only ("no dispatch in the last 6 h of the week"): see {@link #forWindow}.
 */
public final class SpendableRule {

    private SpendableRule() {
    }

    /**
     * The percent kept back for the owner: the start reserve at the beginning of a window,
     * sliding down to the floor at the reset.
     *
     * @param windowHours the window's length, or null if unknown; then the full start reserve
     *                    is kept the whole time, the careful choice
     */
    public static double reserve(Caution caution, double hoursToReset, Double windowHours) {
        double shareLeft = windowHours == null || windowHours <= 0
                ? 1
                : Math.min(1, Math.max(0, hoursToReset / windowHours));
        return caution.floor() + (caution.startReserve() - caution.floor()) * shareLeft;
    }

    /**
     * The plan's caution as it applies to one of its windows: unchanged for the plan's longest
     * window, and with the protected hours switched off for every other one. Without this a
     * 5-hour window with {@code protected-hours: 6} would be protected all the time and the
     * plan could never spend. A window with unknown length is never the longest, so it is
     * never protected.
     */
    public static Caution forWindow(Caution planCaution, UsageWindow window, List<UsageWindow> planWindows) {
        boolean longest = UsageWindow.longest(planWindows).map(w -> w.id().equals(window.id())).orElse(false);
        return longest || planCaution.protectedHours() == 0
                ? planCaution
                : new Caution(planCaution.percentile(), planCaution.startReserve(), planCaution.floor(), 0);
    }

    /** True in the last {@code protected-hours} before the reset, when the plan is left to its owner. */
    public static boolean inProtectedHours(Caution caution, double hoursToReset) {
        return caution.protectedHours() > 0 && hoursToReset <= caution.protectedHours();
    }

    public static double spendable(Caution caution, double leftoverAtCaution, double hoursToReset, Double windowHours) {
        if (inProtectedHours(caution, hoursToReset)) {
            return 0;
        }
        return Math.max(0, leftoverAtCaution - reserve(caution, hoursToReset, windowHours));
    }
}
