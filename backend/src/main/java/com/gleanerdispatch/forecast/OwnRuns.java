package com.gleanerdispatch.forecast;

import java.util.List;

/**
 * Keeps the app's own work out of the baseline. The baseline should describe the owner's
 * normal burn; if runs the app dispatched were learned too, every run would make the plan
 * look busier and the app would talk itself out of spending.
 *
 * <p>The rule is simple: a burn span that overlaps one of the app's runs on the same plan is
 * dropped. It is dropped whole, not trimmed, because nobody can say which part of the burn
 * inside it was the owner's. Both its burn and its time leave the baseline, so the hour is
 * simply "not observed" instead of "observed as quiet". Little is lost: a usage reading is
 * taken right before a run starts and right after it ends, so the dropped spans fit the run
 * closely.
 */
public final class OwnRuns {

    private OwnRuns() {
    }

    /**
     * @param spans the burn spans of one window, in any order
     * @param runs  the app's runs on that window's plan
     * @return the spans that touch no run, in the same order
     */
    public static List<BurnSpan> exclude(List<BurnSpan> spans, List<RunInterval> runs) {
        if (runs.isEmpty()) {
            return spans;
        }
        return spans.stream()
                .filter(span -> runs.stream().noneMatch(run -> overlaps(span, run)))
                .toList();
    }

    /** True when the span and the run share more than a single instant. */
    static boolean overlaps(BurnSpan span, RunInterval run) {
        boolean runStartsBeforeSpanEnds = run.from().isBefore(span.to());
        boolean runEndsAfterSpanStarts = run.to() == null || run.to().isAfter(span.from());
        return runStartsBeforeSpanEnds && runEndsAfterSpanStarts;
    }
}
