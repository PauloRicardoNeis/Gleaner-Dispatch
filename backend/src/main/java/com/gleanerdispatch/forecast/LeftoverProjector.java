package com.gleanerdispatch.forecast;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;

/**
 * Projects a window from now to its reset:
 * {@code leftover = 100 - used now - expected burn over the remaining hours}.
 *
 * <p>The range around that number answers "how wrong has the baseline been before, over a
 * stretch this long?". If 54 hours remain, the projector slides a 54-hour frame over the
 * history, one hour at a time, and for each position notes the error: what was really burned
 * in that frame minus what the baseline would have predicted for it. Adding the spread of
 * those errors to the expected burn gives a spread of likely burns, and so of leftovers. A
 * high burn means a low leftover, so the 10th-percentile leftover uses the 90th-percentile
 * error.
 *
 * <p>The range narrows as the reset nears because shorter frames collect less error, and with
 * zero hours left it collapses onto {@code 100 - used}. When the history is shorter than
 * twice the remaining time, the frame is shortened to half the history and its errors are
 * scaled up in proportion, which errs on the wide (careful) side.
 *
 * <p>Every leftover is clamped to between 0 and {@code 100 - used}.
 */
public final class LeftoverProjector {

    /** A frame only counts if at least this share of it is covered by readings. */
    static final double MIN_COVERAGE = 0.8;

    private LeftoverProjector() {
    }

    /**
     * @param history           past burn spans, oldest first (the same ones the baseline learned from)
     * @param cautionPercentile the plan's percentile, 0 to 100
     */
    public static LeftoverRange project(BurnBaseline baseline, List<BurnSpan> history, double usedNow,
            Instant now, Instant resetsAt, double cautionPercentile) {
        double hoursLeft = Math.max(0, BurnSpan.hoursBetween(now, resetsAt));
        double expectedBurn = hoursLeft > 0 ? baseline.expectedBurn(now, resetsAt) : 0;

        int frameHours = frameHours(history, hoursLeft);
        double[] errors = hoursLeft > 0 ? frameErrors(baseline, history, frameHours) : new double[0];
        // A frame may be shorter than the time left (short history) or longer (the last, partial hour).
        double scale = frameHours > 0 ? hoursLeft / frameHours : 0;

        double p10 = leftover(usedNow, expectedBurn + scale * quantile(errors, 90));
        double p50 = leftover(usedNow, expectedBurn + scale * quantile(errors, 50));
        double p90 = leftover(usedNow, expectedBurn + scale * quantile(errors, 10));
        double atCaution = leftover(usedNow, expectedBurn + scale * quantile(errors, 100 - cautionPercentile));
        return new LeftoverRange(p10, p50, p90, atCaution, expectedBurn, errors.length, frameHours);
    }

    private static double leftover(double usedNow, double burn) {
        double room = Math.max(0, 100 - usedNow);
        return Math.min(room, Math.max(0, room - Math.max(0, burn)));
    }

    /** The time left rounded up to whole hours, but never more than half the history. */
    private static int frameHours(List<BurnSpan> history, double hoursLeft) {
        if (history.isEmpty() || hoursLeft <= 0) {
            return 0;
        }
        long historyHours = hourIndex(history.getLast().to()) - hourIndex(history.getFirst().from()) + 1;
        return (int) Math.max(1, Math.min(Math.ceil(hoursLeft), historyHours / 2));
    }

    /**
     * Slides a frame of {@code frameHours} over the history and returns, for each position,
     * actual burn minus baseline burn inside the frame. Works on a grid of whole hours with
     * running totals, so each frame is one subtraction.
     */
    private static double[] frameErrors(BurnBaseline baseline, List<BurnSpan> history, int frameHours) {
        if (history.isEmpty() || frameHours <= 0) {
            return new double[0];
        }
        long firstHour = hourIndex(history.getFirst().from());
        int slots = (int) (hourIndex(history.getLast().to()) - firstHour) + 1;
        double[] error = new double[slots];    // actual minus expected burn that fell in each hour
        double[] covered = new double[slots];  // how much of each hour the readings cover, 0 to 1
        for (BurnSpan span : history) {
            double spanHours = span.hours();
            if (spanHours <= 0) {
                continue;
            }
            Instant cursor = span.from();
            while (cursor.isBefore(span.to())) {
                Instant nextHour = cursor.truncatedTo(ChronoUnit.HOURS).plus(1, ChronoUnit.HOURS);
                Instant pieceEnd = nextHour.isBefore(span.to()) ? nextHour : span.to();
                double pieceHours = BurnSpan.hoursBetween(cursor, pieceEnd);
                int slot = (int) (hourIndex(cursor) - firstHour);
                error[slot] += span.burnPercent() * pieceHours / spanHours - baseline.expectedBurn(cursor, pieceEnd);
                covered[slot] += pieceHours;
                cursor = pieceEnd;
            }
        }

        double[] errorSum = new double[slots + 1];
        double[] coveredSum = new double[slots + 1];
        for (int i = 0; i < slots; i++) {
            errorSum[i + 1] = errorSum[i] + error[i];
            coveredSum[i + 1] = coveredSum[i] + covered[i];
        }
        double[] result = new double[Math.max(0, slots - frameHours + 1)];
        int count = 0;
        for (int start = 0; start + frameHours <= slots; start++) {
            double coveredHours = coveredSum[start + frameHours] - coveredSum[start];
            if (coveredHours >= MIN_COVERAGE * frameHours) {
                // Small holes (a missed tick, the gap at a reset) are filled in proportion.
                result[count++] = (errorSum[start + frameHours] - errorSum[start]) * frameHours / coveredHours;
            }
        }
        return Arrays.copyOf(result, count);
    }

    private static long hourIndex(Instant instant) {
        return Math.floorDiv(instant.getEpochSecond(), 3600L);
    }

    /** The value below which {@code percent} percent of the numbers fall; 0 for an empty list. */
    static double quantile(double[] values, double percent) {
        if (values.length == 0) {
            return 0;
        }
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        double position = Math.min(100, Math.max(0, percent)) / 100.0 * (sorted.length - 1);
        int below = (int) Math.floor(position);
        int above = Math.min(sorted.length - 1, below + 1);
        return sorted[below] + (position - below) * (sorted[above] - sorted[below]);
    }
}
