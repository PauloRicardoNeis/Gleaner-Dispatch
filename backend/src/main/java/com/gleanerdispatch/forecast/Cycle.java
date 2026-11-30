package com.gleanerdispatch.forecast;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.gleanerdispatch.usage.UsageSample;

/**
 * The readings of one window between two resets, oldest first. Usage only goes up inside a
 * cycle. Built by {@link Cycles#split}.
 */
public record Cycle(List<UsageSample> samples) {

    public UsageSample latest() {
        return samples.getLast();
    }

    /** The reset time the provider last reported in this cycle, or null if it never said. */
    public Instant resetsAt() {
        for (int i = samples.size() - 1; i >= 0; i--) {
            if (samples.get(i).resetsAt() != null) {
                return samples.get(i).resetsAt();
            }
        }
        return null;
    }

    /**
     * One span per pair of consecutive readings. A small drop between two readings (rounding
     * by the provider) counts as zero burn, and pairs with the same timestamp are skipped.
     */
    public List<BurnSpan> burnSpans() {
        List<BurnSpan> spans = new ArrayList<>();
        for (int i = 1; i < samples.size(); i++) {
            UsageSample a = samples.get(i - 1);
            UsageSample b = samples.get(i);
            if (b.takenAt().isAfter(a.takenAt())) {
                spans.add(new BurnSpan(a.takenAt(), b.takenAt(), Math.max(0, b.usedPercent() - a.usedPercent())));
            }
        }
        return spans;
    }
}
