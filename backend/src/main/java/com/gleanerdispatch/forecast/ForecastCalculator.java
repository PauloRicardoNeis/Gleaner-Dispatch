package com.gleanerdispatch.forecast;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import com.gleanerdispatch.usage.Caution;
import com.gleanerdispatch.usage.UsageSample;
import com.gleanerdispatch.usage.UsageWindow;

/**
 * Puts the pieces together for one window: finds the next reset, learns the
 * {@link BurnBaseline}, asks {@link LeftoverProjector} for the range and {@link SpendableRule}
 * for the spendable amount, and applies the two safety rules (cold start, stale reading).
 * Plain Java with no database or Spring, so it can be tested with hand-made readings.
 */
public final class ForecastCalculator {

    private final ForecastProperties settings;
    private final Duration staleAfter;

    /**
     * @param tickInterval the scheduler's tick; a reading older than
     *                     {@code stale-after-ticks} of these is stale
     */
    public ForecastCalculator(ForecastProperties settings, Duration tickInterval) {
        this.settings = settings;
        this.staleAfter = tickInterval.multipliedBy(settings.staleAfterTicks());
    }

    /**
     * @param cycles  the window's readings cut into cycles, oldest first (see {@link Cycles#split})
     * @param history the burn spans to learn from, normally {@link Cycles#burnSpans} of those cycles
     * @return the forecast (not stored yet, id 0), or empty when there are no readings or the
     *         next reset time is neither reported nor inferable
     */
    public Optional<Forecast> calculate(UsageWindow window, Caution caution, List<Cycle> cycles,
            List<BurnSpan> history, Instant now) {
        if (cycles.isEmpty()) {
            return Optional.empty();
        }
        UsageSample latest = cycles.getLast().latest();
        Instant reported = cycles.getLast().resetsAt();
        boolean resetReported = reported != null && reported.isAfter(now);
        Instant resetsAt = resetReported ? reported : inferReset(cycles, window.lengthMinutes(), now);
        if (resetsAt == null) {
            return Optional.empty();
        }

        double hoursToReset = BurnSpan.hoursBetween(now, resetsAt);
        Double windowHours = window.lengthMinutes() != null ? window.lengthMinutes() / 60.0 : null;
        double historyHours = history.stream().mapToDouble(BurnSpan::hours).sum();
        double minHistoryHours = settings.minHistory().toMillis() / 3_600_000.0;

        boolean coldStart = historyHours < minHistoryHours || history.size() < settings.minPairs();
        Duration age = Duration.between(latest.takenAt(), now);
        boolean resetPassed = reported != null && !reported.isAfter(now);
        boolean stale = age.compareTo(staleAfter) > 0 || resetPassed;

        LeftoverRange range = history.isEmpty() ? null : LeftoverProjector.project(
                BurnBaseline.learn(history, settings.zoneId()), history, latest.usedPercent(), now, resetsAt,
                caution.percentile());

        boolean inProtectedHours = SpendableRule.inProtectedHours(caution, hoursToReset);
        double reserve = SpendableRule.reserve(caution, hoursToReset, windowHours);
        double spendable = coldStart || stale || range == null
                ? 0
                : SpendableRule.spendable(caution, range.atCaution(), hoursToReset, windowHours);

        String basis;
        if (coldStart) {
            basis = "cold start: %s h of history in %d sample pair(s), need %s h and %d pairs"
                    .formatted(oneDecimal(historyHours), history.size(), oneDecimal(minHistoryHours), settings.minPairs());
        } else if (resetPassed) {
            basis = "stale: the window has reset since the latest reading";
        } else if (stale) {
            basis = "stale: latest reading is %d min old, limit %d min".formatted(age.toMinutes(), staleAfter.toMinutes());
        } else {
            basis = "baseline from %d sample pairs over %s h in %d cycle(s); range from %d past span(s) of %d h"
                    .formatted(history.size(), oneDecimal(historyHours), cycles.size(), range.pastSpans(), range.spanHours());
        }
        if (!resetReported) {
            basis += "; reset time inferred from the window length";
        }

        ForecastStatus status = coldStart ? ForecastStatus.COLD_START : stale ? ForecastStatus.STALE : ForecastStatus.OK;
        return Optional.of(new Forecast(0, window.id(), now, resetsAt, latest.usedPercent(),
                range != null ? round(range.p10()) : null,
                range != null ? round(range.p50()) : null,
                range != null ? round(range.p90()) : null,
                caution.percentile(),
                range != null ? round(range.atCaution()) : null,
                round(reserve), round(spendable), inProtectedHours, status, basis,
                history.size(), round(historyHours), cycles.size(), null, null));
    }

    /**
     * When the provider did not report a future reset: take the last reset time any reading
     * did report and step forward by the window length until it lies ahead. Right for windows
     * that reset on a fixed schedule, a best guess for rolling ones. Null if there is nothing
     * to go on.
     */
    private static Instant inferReset(List<Cycle> cycles, Integer lengthMinutes, Instant now) {
        if (lengthMinutes == null || lengthMinutes <= 0) {
            return null;
        }
        for (int i = cycles.size() - 1; i >= 0; i--) {
            Instant known = cycles.get(i).resetsAt();
            if (known != null && known.isAfter(now)) {
                return known;
            }
            if (known != null) {
                Duration length = Duration.ofMinutes(lengthMinutes);
                long steps = Math.max(0, Duration.between(known, now).dividedBy(length) + 1);
                Instant next = known.plus(length.multipliedBy(steps));
                return next.isAfter(now) ? next : next.plus(length);
            }
        }
        return null;
    }

    private static double round(double value) {
        return Math.round(value * 100) / 100.0;
    }

    private static String oneDecimal(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
