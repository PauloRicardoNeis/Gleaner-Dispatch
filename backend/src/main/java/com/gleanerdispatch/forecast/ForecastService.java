package com.gleanerdispatch.forecast;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

import com.gleanerdispatch.store.ForecastRepository;
import com.gleanerdispatch.store.PlanRepository;
import com.gleanerdispatch.store.RunRepository;
import com.gleanerdispatch.store.UsageSampleRepository;
import com.gleanerdispatch.store.UsageWindowRepository;
import com.gleanerdispatch.usage.Caution;
import com.gleanerdispatch.usage.Plan;
import com.gleanerdispatch.usage.UnknownWindowException;
import com.gleanerdispatch.usage.UsageSample;
import com.gleanerdispatch.usage.UsageWindow;

/**
 * Predicts, for each window, how much is likely to be left at the next reset and how much of
 * that the app may spend. The scheduler calls {@link #refresh()} on every tick; the
 * dispatcher and the API read the results. The maths is in {@link ForecastCalculator} and
 * the classes it uses; docs/forecast.md explains the method.
 */
@Service
@EnableConfigurationProperties(ForecastProperties.class)
public class ForecastService {

    private static final Logger log = LoggerFactory.getLogger(ForecastService.class);

    /** Far more readings than the history can hold at one every few minutes; just a safety cap. */
    private static final int MAX_SAMPLES = 200_000;

    private final PlanRepository plans;
    private final UsageWindowRepository windows;
    private final UsageSampleRepository samples;
    private final ForecastRepository forecasts;
    private final RunRepository runs;
    private final ForecastProperties settings;
    private final ForecastCalculator calculator;
    private final Duration freshFor;
    private final Clock clock;

    public ForecastService(PlanRepository plans, UsageWindowRepository windows, UsageSampleRepository samples,
            ForecastRepository forecasts, RunRepository runs, ForecastProperties settings,
            @Value("${gleaner.scheduler.tick-interval}") Duration tickInterval, Clock clock) {
        this.plans = plans;
        this.windows = windows;
        this.samples = samples;
        this.forecasts = forecasts;
        this.runs = runs;
        this.settings = settings;
        this.calculator = new ForecastCalculator(settings, tickInterval);
        this.freshFor = tickInterval.multipliedBy(settings.staleAfterTicks());
        this.clock = clock;
    }

    /**
     * One pass: store a new forecast for every window that has readings, then score older
     * forecasts whose reset has passed. A window that fails is logged and skipped, so one bad
     * window cannot stop the tick.
     */
    public void refresh() {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        Map<String, Caution> cautionByPlan = plans.findAll().stream().collect(Collectors.toMap(Plan::id, Plan::caution));
        List<UsageWindow> allWindows = windows.findAll();
        Map<String, List<UsageWindow>> windowsByPlan = allWindows.stream().collect(Collectors.groupingBy(UsageWindow::planId));
        int stored = 0;
        for (UsageWindow window : allWindows) {
            try {
                // The protected last hours count for the plan's longest window only.
                Caution caution = SpendableRule.forWindow(cautionByPlan.getOrDefault(window.planId(), Caution.DEFAULT),
                        window, windowsByPlan.get(window.planId()));
                if (forecastWindow(window, caution, now).isPresent()) {
                    stored++;
                }
            } catch (RuntimeException e) {
                log.warn("Forecast for window '{}' failed: {}", window.id(), e.toString());
            }
        }
        int scored = scoreFinished(now);
        log.debug("Forecast: {} stored, {} scored", stored, scored);
    }

    private Optional<Forecast> forecastWindow(UsageWindow window, Caution caution, Instant now) {
        Instant since = now.minus(Duration.ofDays(settings.historyDays()));
        List<UsageSample> history = samples.findByWindow(window.id(), since, MAX_SAMPLES).stream()
                .filter(sample -> !sample.takenAt().isAfter(now))
                .toList();
        if (history.isEmpty()) {
            return Optional.empty();
        }
        List<Cycle> cycles = Cycles.split(history, settings.resetDropPercent(), settings.resetShiftTolerance());
        List<BurnSpan> spans = excludeOwnRuns(window, Cycles.burnSpans(cycles), since);
        return calculator.calculate(window, caution, cycles, spans, now)
                .map(forecast -> forecast.withId(forecasts.insert(forecast)));
    }

    /**
     * The baseline should describe the owner's own burn, not work this app dispatched:
     * otherwise every run makes the plan look busier and the app talks itself out of spending.
     * So every span that overlaps one of the app's runs on this window's plan is left out
     * ({@link OwnRuns}). A run that is still going counts up to now.
     */
    private List<BurnSpan> excludeOwnRuns(UsageWindow window, List<BurnSpan> spans, Instant since) {
        return OwnRuns.exclude(spans, runs.findIntervalsByPlan(window.planId(), since));
    }

    /**
     * Fills in {@code actual_leftover} for forecasts whose reset has passed: 100 minus the last
     * reading before that reset. If no reading exists within {@code score-max-gap} before the
     * reset (the app was off), the forecast is marked as looked at with no score.
     */
    private int scoreFinished(Instant now) {
        Map<String, OptionalDouble> lastUsedByReset = new HashMap<>();
        List<Forecast> due = forecasts.findUnscoredResetBy(now);
        for (Forecast forecast : due) {
            OptionalDouble lastUsed = lastUsedByReset.computeIfAbsent(
                    forecast.windowId() + "@" + forecast.resetsAt(),
                    key -> forecasts.lastUsedPercentBetween(forecast.windowId(),
                            forecast.resetsAt().minus(settings.scoreMaxGap()), forecast.resetsAt()));
            Double actualLeftover = lastUsed.isPresent() ? Math.max(0, 100 - lastUsed.getAsDouble()) : null;
            forecasts.markScored(forecast.id(), actualLeftover, now);
        }
        return due.size();
    }

    /** The newest forecast for one window, if any was ever made. */
    public Optional<Forecast> latest(String windowId) {
        return forecasts.findLatest(windowId);
    }

    /** The newest forecast of each of the plan's windows; windows without one are left out. */
    public List<Forecast> latestForPlan(String planId) {
        return windows.findByPlan(planId).stream()
                .flatMap(window -> forecasts.findLatest(window.id()).stream())
                .toList();
    }

    /** The newest forecast of every window that has one, ordered by window id. */
    public List<Forecast> latestForAllWindows() {
        return windows.findAll().stream()
                .flatMap(window -> forecasts.findLatest(window.id()).stream())
                .toList();
    }

    /** One window's forecast history, oldest first. */
    public List<Forecast> history(String windowId, Instant since, int limit) {
        if (windows.findById(windowId).isEmpty()) {
            throw new UnknownWindowException(windowId);
        }
        return forecasts.findByWindow(windowId, since, limit);
    }

    /**
     * How much of this plan the app may spend right now, in percent: the smallest spendable
     * amount across the plan's windows, because every window must have room and the tightest
     * one wins. 0 if the plan has no windows, or if any window has no forecast or only one
     * from more than {@code stale-after-ticks} ticks ago (the forecast stopped being refreshed).
     */
    public double spendablePercent(String planId) {
        List<UsageWindow> planWindows = windows.findByPlan(planId);
        if (planWindows.isEmpty()) {
            return 0;
        }
        Instant oldestAllowed = clock.instant().minus(freshFor);
        double tightest = Double.MAX_VALUE;
        for (UsageWindow window : planWindows) {
            Optional<Forecast> forecast = forecasts.findLatest(window.id());
            if (forecast.isEmpty() || forecast.get().computedAt().isBefore(oldestAllowed)) {
                return 0;
            }
            tightest = Math.min(tightest, forecast.get().spendablePercent());
        }
        return tightest;
    }
}
