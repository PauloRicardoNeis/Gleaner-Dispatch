package com.gleanerdispatch.forecast;

import java.time.Instant;

/**
 * One prediction for one window: how much is likely to be left when it next resets, and how
 * much of that the app may spend. A new one is stored on every scheduler tick; old ones are
 * kept and scored after their reset. All amounts are percent of the window.
 *
 * @param id                database id; 0 until stored
 * @param resetsAt          the reset this forecast is about
 * @param usedPercent       the latest reading when the forecast was made
 * @param leftoverP10       pessimistic leftover (9 times out of 10 the real one should be at least
 *                          this); null when there was no history at all
 * @param leftoverP50       the middle guess; null like p10
 * @param leftoverP90       optimistic leftover; null like p10
 * @param cautionPercentile the plan's caution percentile at the time
 * @param leftoverAtCaution the leftover at that percentile; null like p10
 * @param reservePercent    kept back for the owner at this point of the window
 * @param spendablePercent  what the app may spend now; 0 unless {@code status} is OK and the
 *                          window is outside its protected hours
 * @param inProtectedHours  true inside the plan's protected last hours before the reset
 * @param basis             one plain sentence: what the numbers rest on, or why nothing is spendable
 * @param basisPairs        sample pairs the baseline learned from
 * @param basisHours        hours of history those pairs cover
 * @param basisCycles       window cycles seen in that history
 * @param actualLeftover    filled in after the reset: 100 minus the last reading before it; null
 *                          if not scored yet or no reading was close enough to the reset
 * @param scoredAt          when the forecast was looked at after its reset; null before
 */
public record Forecast(
        long id,
        String windowId,
        Instant computedAt,
        Instant resetsAt,
        double usedPercent,
        Double leftoverP10,
        Double leftoverP50,
        Double leftoverP90,
        double cautionPercentile,
        Double leftoverAtCaution,
        double reservePercent,
        double spendablePercent,
        boolean inProtectedHours,
        ForecastStatus status,
        String basis,
        int basisPairs,
        double basisHours,
        int basisCycles,
        Double actualLeftover,
        Instant scoredAt) {

    public Forecast withId(long newId) {
        return new Forecast(newId, windowId, computedAt, resetsAt, usedPercent, leftoverP10, leftoverP50, leftoverP90,
                cautionPercentile, leftoverAtCaution, reservePercent, spendablePercent, inProtectedHours, status,
                basis, basisPairs, basisHours, basisCycles, actualLeftover, scoredAt);
    }
}
