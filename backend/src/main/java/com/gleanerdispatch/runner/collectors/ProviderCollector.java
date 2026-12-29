package com.gleanerdispatch.runner.collectors;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.store.PlanRepository;
import com.gleanerdispatch.store.UsageWindowRepository;
import com.gleanerdispatch.usage.NewUsageSample;
import com.gleanerdispatch.usage.Plan;
import com.gleanerdispatch.usage.UsageWindow;

/**
 * The collector for one provider. It holds that provider's sources in priority order and,
 * on each tick, uses the first one that gives a reading:
 *
 * <ol>
 *   <li>a source the owner switched off on the Settings page is skipped ({@link CollectorSwitches});
 *       when the whole collector is switched off, nothing is tried at all;</li>
 *   <li>a source that cannot work on this computer (no sign-in, no CLI) is skipped quietly,
 *       with one info line in the log;</li>
 *   <li>a source that throws is marked broken and the next one is tried;</li>
 *   <li>the first source with readings wins, and its readings become samples for the
 *       windows of every plan in config/plans.yaml with this provider.</li>
 * </ol>
 *
 * <p>It never throws to the scheduler. Instead it remembers whether each source worked last
 * time and writes one {@code source_failure} event when a source goes from working to
 * broken, and one {@code source_recovered} event when it works again. A source that stays
 * broken for a week therefore leaves two events, not 672. The state is kept in memory, so
 * after a restart a source that is still broken is reported once more; so is one that is
 * switched off and on again.
 *
 * <p>The beans are created in {@link CollectorsConfiguration}.
 */
public class ProviderCollector implements UsageCollector {

    private static final Logger log = LoggerFactory.getLogger(ProviderCollector.class);

    /**
     * What the collector remembers about one source between ticks. Shown by {@code GET /api/collectors}.
     *
     * @param enabled          the source's own switch: false when the owner switched it off
     * @param collectorEnabled the switch of the whole collector, the same for each of its sources
     */
    public record SourceStatus(String collector, String source, State state, Instant lastGoodAt,
            Instant brokenSince, int failedAttempts, String lastError, boolean enabled, boolean collectorEnabled) {
    }

    public enum State {
        /** Switched off by the owner: the source itself, or its whole collector. */
        OFF,
        /** Not tried yet since the app started. */
        UNKNOWN,
        /** No sign-in or CLI for this source on this computer. */
        ABSENT,
        /** The last attempt worked. */
        WORKING,
        /** The last attempt failed. */
        BROKEN
    }

    /** Mutable per-source memory; only touched inside the synchronized methods below. */
    private static final class Memory {
        State state = State.UNKNOWN;
        Instant lastGoodAt;
        Instant brokenSince;
        int failedAttempts;
        String lastError;

        /** A source that is switched off was not tried: what was known about it no longer holds. */
        void forget() {
            state = State.UNKNOWN;
            brokenSince = null;
            failedAttempts = 0;
            lastError = null;
        }
    }

    private final String name;
    private final String provider;
    private final List<UsageSource> sources;
    private final PlanRepository plans;
    private final UsageWindowRepository windows;
    private final EventRepository events;
    private final CollectorSwitches switches;
    private final Clock clock;

    private final Map<UsageSource, Memory> memory = new LinkedHashMap<>();
    /**
     * Window id to the time of the last dated sample we produced for it (readings with a
     * {@code takenAt}), so an unchanged log entry or status line reading is not stored twice.
     */
    private final Map<String, Instant> lastTakenAt = new HashMap<>();
    private boolean noPlanLogged;

    /**
     * @param name     short name for logs and events, e.g. {@code claude}
     * @param provider the {@code provider} value in plans.yaml this collector feeds, e.g. {@code anthropic}
     * @param sources  best source first
     * @param switches says whether the owner switched this collector, or one of its sources, off
     */
    public ProviderCollector(String name, String provider, List<UsageSource> sources, PlanRepository plans,
            UsageWindowRepository windows, EventRepository events, CollectorSwitches switches, Clock clock) {
        this.name = name;
        this.provider = provider;
        this.sources = List.copyOf(sources);
        this.plans = plans;
        this.windows = windows;
        this.events = events;
        this.switches = switches;
        this.clock = clock;
        for (UsageSource source : this.sources) {
            memory.put(source, new Memory());
        }
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public boolean readsProvider(String provider) {
        return this.provider.equals(provider);
    }

    @Override
    public synchronized List<NewUsageSample> collect() {
        if (!switches.isOn(name)) {
            memory.values().forEach(Memory::forget);
            return List.of();
        }
        List<UsageWindow> targets = providerWindows();
        if (targets.isEmpty()) {
            if (!noPlanLogged) {
                log.info("Collector '{}': no plan with provider '{}' in plans.yaml, nothing to collect", name, provider);
                noPlanLogged = true;
            }
            return List.of();
        }
        noPlanLogged = false;

        for (UsageSource source : sources) {
            Memory m = memory.get(source);
            if (!switches.isOn(name, source.name())) {
                m.forget();
                continue;
            }
            List<WindowReading> readings;
            try {
                if (!source.available()) {
                    if (m.state != State.ABSENT) {
                        log.info("Collector '{}': source '{}' is not set up on this computer, skipping it",
                                name, source.name());
                        m.state = State.ABSENT;
                    }
                    continue;
                }
                readings = source.read();
            } catch (Exception e) {
                markBroken(source, m, e);
                continue;
            }
            markWorking(source, m);
            if (!readings.isEmpty()) {
                m.lastGoodAt = clock.instant();
                // The source answered, so stop here even if every reading is a repeat of the last one.
                return toSamples(source, readings, targets);
            }
        }
        return List.of();
    }

    /** One line per source, in priority order. A source that is switched off shows as {@link State#OFF} at once. */
    public synchronized List<SourceStatus> status() {
        boolean collectorOn = switches.isOn(name);
        List<SourceStatus> result = new ArrayList<>();
        memory.forEach((source, m) -> {
            boolean sourceOn = switches.isOn(name, source.name());
            result.add(collectorOn && sourceOn
                    ? new SourceStatus(name, source.name(), m.state, m.lastGoodAt, m.brokenSince, m.failedAttempts,
                            m.lastError, true, true)
                    : new SourceStatus(name, source.name(), State.OFF, m.lastGoodAt, null, 0, null, sourceOn, collectorOn));
        });
        return result;
    }

    /** Switches the whole collector on or off, for the Settings page. */
    public void setEnabled(boolean on, String actor) {
        switches.set(name, on, actor);
    }

    /**
     * Switches one source on or off, for the Settings page.
     *
     * @throws UnknownCollectorException when this collector has no source of that name
     */
    public void setSourceEnabled(String source, boolean on, String actor) {
        if (sources.stream().noneMatch(candidate -> candidate.name().equals(source))) {
            throw new UnknownCollectorException(name, source);
        }
        switches.set(name, source, on, actor);
    }

    private void markBroken(UsageSource source, Memory m, Exception e) {
        // Exceptions without a message (e.g. a NullPointerException) still need to say something useful.
        String error = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
        m.failedAttempts++;
        m.lastError = error;
        if (m.state == State.BROKEN) {
            log.debug("Collector '{}': source '{}' still failing: {}", name, source.name(), error);
            return;
        }
        m.state = State.BROKEN;
        m.brokenSince = clock.instant();
        String lastGood = m.lastGoodAt != null ? m.lastGoodAt.toString() : "never";
        log.warn("Collector '{}': source '{}' failed: {}", name, source.name(), error);
        events.append(clock.instant(), "source_failure",
                "%s/%s: %s (last good reading: %s)".formatted(name, source.name(), error, lastGood));
    }

    private void markWorking(UsageSource source, Memory m) {
        if (m.state == State.BROKEN) {
            log.info("Collector '{}': source '{}' works again", name, source.name());
            events.append(clock.instant(), "source_recovered",
                    "%s/%s: working again after %d failed attempt(s), broken since %s"
                            .formatted(name, source.name(), m.failedAttempts, m.brokenSince));
        }
        m.state = State.WORKING;
        m.brokenSince = null;
        m.failedAttempts = 0;
        m.lastError = null;
    }

    /** Every window of every plan in plans.yaml whose provider is ours. */
    private List<UsageWindow> providerWindows() {
        List<UsageWindow> result = new ArrayList<>();
        for (Plan plan : plans.findAll()) {
            if (provider.equals(plan.provider())) {
                result.addAll(windows.findByPlan(plan.id()));
            }
        }
        return result;
    }

    /** Matches readings to windows. Readings for windows the plan does not list are dropped. */
    private List<NewUsageSample> toSamples(UsageSource source, List<WindowReading> readings, List<UsageWindow> targets) {
        List<NewUsageSample> samples = new ArrayList<>();
        for (UsageWindow window : targets) {
            for (WindowReading reading : readings) {
                if (!matches(reading, window)) {
                    continue;
                }
                boolean repeat = reading.takenAt() != null && reading.takenAt().equals(lastTakenAt.get(window.id()));
                if (!repeat) {
                    // A reading of "now" (takenAt null) says nothing about a dated reading's age, so it
                    // must not erase the date a fallback's repeat is recognised by.
                    if (reading.takenAt() != null) {
                        lastTakenAt.put(window.id(), reading.takenAt());
                    }
                    double percent = Math.max(0, Math.min(100, reading.usedPercent()));
                    samples.add(new NewUsageSample(window.id(), reading.takenAt(), percent, reading.resetsAt(),
                            source.sampleSource(), null));
                }
                break;
            }
        }
        return samples;
    }

    /** By kind when both sides name one, otherwise by window length. */
    private static boolean matches(WindowReading reading, UsageWindow window) {
        if (reading.kind() != null && reading.kind().equals(window.kind())) {
            return true;
        }
        return reading.lengthMinutes() != null && reading.lengthMinutes().equals(window.lengthMinutes());
    }
}
