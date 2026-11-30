package com.gleanerdispatch;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import com.gleanerdispatch.usage.NewUsageSample;
import com.gleanerdispatch.usage.SampleSource;
import com.gleanerdispatch.usage.UsageService;

/**
 * Shared by the dispatcher tests: a clock that stands still, and enough usage history for both
 * windows of the test plan to get a trusted forecast on the next tick.
 */
final class DispatchTestData {

    static final String FIVE_HOUR = "test-plan.five_hour";
    static final String SEVEN_DAY = "test-plan.seven_day";
    static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");

    private DispatchTestData() {
    }

    /** A clock the test can move. */
    static class TestClock extends Clock {
        Instant now = NOW;

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    /**
     * Thirty hours of readings every 30 minutes on both windows (the same numbers as
     * ForecastApiTest). After a tick at NOW the five-hour window has 84.8% spendable and the
     * weekly one 35%. The five-hour window is the only one with a known length, so it sets the
     * plan's budget (84.8%) and the weekly one only has to be open.
     */
    static void recordHistory(UsageService usage) {
        Instant fiveHourReset = NOW.plus(Duration.ofHours(1));
        for (Instant t = NOW.minus(Duration.ofHours(30)); !t.isAfter(NOW); t = t.plus(Duration.ofMinutes(30))) {
            long minutesToReset = Math.floorMod(Duration.between(t, fiveHourReset).toMinutes(), 300);
            if (minutesToReset == 0) {
                minutesToReset = 300;
            }
            double used = 2.0 * (300 - minutesToReset) / 60.0;
            usage.record(new NewUsageSample(FIVE_HOUR, t, used, t.plus(Duration.ofMinutes(minutesToReset)),
                    SampleSource.MANUAL, null));
        }
        Instant weeklyReset = NOW.plus(Duration.ofHours(10));
        for (int i = 60; i >= 0; i--) {
            usage.record(new NewUsageSample(SEVEN_DAY, NOW.minus(Duration.ofMinutes(30L * i)), 50 - 0.25 * i, weeklyReset,
                    SampleSource.MANUAL, null));
        }
    }
}
