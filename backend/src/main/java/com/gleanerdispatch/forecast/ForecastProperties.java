package com.gleanerdispatch.forecast;

import java.time.Duration;
import java.time.ZoneId;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The {@code gleaner.forecast} block of application.yaml. Every setting has a default, so the
 * block can be left out entirely.
 *
 * @param zone                time zone for the hour-of-week baseline, e.g. {@code America/Sao_Paulo};
 *                            empty means this computer's zone
 * @param historyDays         how far back the baseline looks
 * @param minHistory          cold start: nothing is spendable until the sample pairs cover this much time ...
 * @param minPairs            ... and there are at least this many pairs
 * @param staleAfterTicks     nothing is spendable when the latest reading is older than this many scheduler ticks
 * @param resetDropPercent    a drop in used percent of more than this between two readings counts as a reset
 * @param resetShiftTolerance a reported reset time that moves by more than this counts as a new cycle
 * @param scoreMaxGap         a forecast is only scored when a reading exists this close before its reset
 */
@ConfigurationProperties("gleaner.forecast")
public record ForecastProperties(
        @DefaultValue("") String zone,
        @DefaultValue("56") int historyDays,
        @DefaultValue("PT24H") Duration minHistory,
        @DefaultValue("12") int minPairs,
        @DefaultValue("2") int staleAfterTicks,
        @DefaultValue("5") double resetDropPercent,
        @DefaultValue("PT10M") Duration resetShiftTolerance,
        @DefaultValue("PT1H") Duration scoreMaxGap) {

    /** The defaults, for tests and other code that runs without Spring. */
    public static ForecastProperties defaults(ZoneId zone) {
        return new ForecastProperties(zone.getId(), 56, Duration.ofHours(24), 12, 2, 5,
                Duration.ofMinutes(10), Duration.ofHours(1));
    }

    public ZoneId zoneId() {
        return zone == null || zone.isBlank() ? ZoneId.systemDefault() : ZoneId.of(zone.trim());
    }
}
