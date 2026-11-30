package com.gleanerdispatch.forecast;

import com.gleanerdispatch.usage.Caution;

/**
 * Turns a leftover forecast into the amount the app may spend, using the plan's caution settings:
 *
 * <pre>
 * reserve(t)   = floor + (start reserve - floor) x hours to reset / window hours
 * spendable(t) = max(0, leftover at the caution percentile - reserve(t))
 * </pre>
 *
 * and nothing is spendable inside the plan's protected last hours.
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
