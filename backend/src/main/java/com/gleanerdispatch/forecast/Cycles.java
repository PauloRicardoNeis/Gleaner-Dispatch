package com.gleanerdispatch.forecast;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.gleanerdispatch.usage.UsageSample;

/**
 * Cuts a window's readings into cycles (the stretches between resets), so that burn is never
 * measured across a reset.
 */
public final class Cycles {

    private Cycles() {
    }

    /**
     * A new cycle starts at a reading when any of these is true:
     * <ul>
     * <li>the reset time known so far has passed;</li>
     * <li>the reading reports a reset time that differs from the known one by more than
     *     {@code resetShiftTolerance} (providers wobble by seconds, a real reset jumps by hours);</li>
     * <li>used percent fell by more than {@code resetDropPercent} points since the reading before.</li>
     * </ul>
     *
     * @param samples one window's readings, oldest first
     */
    public static List<Cycle> split(List<UsageSample> samples, double resetDropPercent, Duration resetShiftTolerance) {
        List<Cycle> cycles = new ArrayList<>();
        List<UsageSample> current = new ArrayList<>();
        Instant knownReset = null;
        UsageSample previous = null;
        for (UsageSample sample : samples) {
            if (previous != null && startsNewCycle(previous, sample, knownReset, resetDropPercent, resetShiftTolerance)) {
                cycles.add(new Cycle(List.copyOf(current)));
                current.clear();
                knownReset = null;
            }
            current.add(sample);
            if (sample.resetsAt() != null) {
                knownReset = sample.resetsAt();
            }
            previous = sample;
        }
        if (!current.isEmpty()) {
            cycles.add(new Cycle(List.copyOf(current)));
        }
        return cycles;
    }

    private static boolean startsNewCycle(UsageSample previous, UsageSample sample, Instant knownReset,
            double resetDropPercent, Duration resetShiftTolerance) {
        if (sample.usedPercent() < previous.usedPercent() - resetDropPercent) {
            return true;
        }
        if (knownReset == null) {
            return false;
        }
        if (!sample.takenAt().isBefore(knownReset)) {
            return true;
        }
        return sample.resetsAt() != null
                && Duration.between(knownReset, sample.resetsAt()).abs().compareTo(resetShiftTolerance) > 0;
    }

    /** Every cycle's burn spans in one list, oldest first. */
    public static List<BurnSpan> burnSpans(List<Cycle> cycles) {
        List<BurnSpan> spans = new ArrayList<>();
        for (Cycle cycle : cycles) {
            spans.addAll(cycle.burnSpans());
        }
        return spans;
    }
}
