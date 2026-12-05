package com.gleanerdispatch.forecast;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * The normal burn rate, in percent per hour, for each hour of the week: 168 buckets, Monday
 * 00:00 to Sunday 23:00 in one time zone. Friday evening and Tuesday morning burn at very
 * different speeds, and this is how the forecast knows.
 *
 * <p>Learning: each {@link BurnSpan} is spread evenly over the clock hours it touches. A bucket's
 * rate is all the burn that landed in it divided by all the time observed in it. A bucket with
 * less than one hour of observation falls back to the overall average of the whole history.
 */
public final class BurnBaseline {

    public static final int BUCKETS = 7 * 24;

    /** A bucket needs at least this much observed time before its own rate is trusted. */
    static final double MIN_BUCKET_HOURS = 1.0;

    private final ZoneId zone;
    private final double[] burn = new double[BUCKETS];
    private final double[] hours = new double[BUCKETS];
    private double totalBurn;
    private double totalHours;

    private BurnBaseline(ZoneId zone) {
        this.zone = zone;
    }

    public static BurnBaseline learn(List<BurnSpan> spans, ZoneId zone) {
        BurnBaseline baseline = new BurnBaseline(zone);
        for (BurnSpan span : spans) {
            double spanHours = span.hours();
            if (spanHours <= 0) {
                continue;
            }
            double rate = span.burnPercent() / spanHours;
            forEachHourPiece(span.from(), span.to(), zone, (bucket, pieceHours) -> {
                baseline.burn[bucket] += rate * pieceHours;
                baseline.hours[bucket] += pieceHours;
            });
            baseline.totalBurn += span.burnPercent();
            baseline.totalHours += spanHours;
        }
        return baseline;
    }

    /** 0 = Monday 00:00-01:00, 167 = Sunday 23:00-24:00, in this baseline's time zone. */
    public static int bucketOf(ZonedDateTime time) {
        return (time.getDayOfWeek().getValue() - 1) * 24 + time.getHour();
    }

    /** Percent per hour for one hour-of-week bucket, or the overall average if that bucket is nearly empty. */
    public double ratePerHour(int bucket) {
        return hours[bucket] >= MIN_BUCKET_HOURS ? burn[bucket] / hours[bucket] : overallRatePerHour();
    }

    /** Percent per hour averaged over the whole history; 0 with no history. */
    public double overallRatePerHour() {
        return totalHours > 0 ? totalBurn / totalHours : 0;
    }

    /** The burn to expect between two moments: each hour on the way at its bucket's rate. */
    public double expectedBurn(Instant from, Instant to) {
        double[] sum = new double[1];
        forEachHourPiece(from, to, zone, (bucket, pieceHours) -> sum[0] += ratePerHour(bucket) * pieceHours);
        return sum[0];
    }

    private interface HourPiece {
        void accept(int bucket, double pieceHours);
    }

    /** Walks from {@code from} to {@code to}, cutting at every full clock hour of the zone. */
    private static void forEachHourPiece(Instant from, Instant to, ZoneId zone, HourPiece action) {
        ZonedDateTime end = to.atZone(zone);
        ZonedDateTime cursor = from.atZone(zone);
        while (cursor.isBefore(end)) {
            ZonedDateTime nextHour = cursor.truncatedTo(ChronoUnit.HOURS).plusHours(1);
            ZonedDateTime pieceEnd = nextHour.isBefore(end) ? nextHour : end;
            action.accept(bucketOf(cursor), BurnSpan.hoursBetween(cursor.toInstant(), pieceEnd.toInstant()));
            cursor = pieceEnd;
        }
    }
}
