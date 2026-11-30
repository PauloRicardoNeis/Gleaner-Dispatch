/**
 * Leftover forecast per window, caution settings, and the spendable amount.
 *
 * <p>Reading order: {@link com.gleanerdispatch.forecast.ForecastService} (what happens on each
 * tick) calls {@link com.gleanerdispatch.forecast.ForecastCalculator}, which uses
 * {@link com.gleanerdispatch.forecast.Cycles} (cut readings at resets),
 * {@link com.gleanerdispatch.forecast.BurnBaseline} (normal burn per hour of the week),
 * {@link com.gleanerdispatch.forecast.LeftoverProjector} (the p10/p50/p90 range) and
 * {@link com.gleanerdispatch.forecast.SpendableRule} (reserve and spendable amount).
 * docs/forecast.md explains the method in prose.
 */
package com.gleanerdispatch.forecast;
