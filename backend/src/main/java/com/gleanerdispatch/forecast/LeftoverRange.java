package com.gleanerdispatch.forecast;

/**
 * The predicted leftover at the next reset, in percent of the window, as a range.
 * "p10" reads: 9 times out of 10 the real leftover should be at least this big.
 *
 * @param p10          pessimistic
 * @param p50          the middle guess
 * @param p90          optimistic
 * @param atCaution    the leftover at the plan's own caution percentile
 * @param expectedBurn percent the baseline expects to be burned between now and the reset
 * @param pastSpans    how many past stretches of history the range was measured on
 * @param spanHours    the length of those stretches, in hours
 */
public record LeftoverRange(double p10, double p50, double p90, double atCaution, double expectedBurn,
        int pastSpans, int spanHours) {
}
