package com.gleanerdispatch.runner.collectors;

import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.store.SettingRepository;

/**
 * The on/off switches of the usage collectors and of each of their sources, flipped on the
 * Settings page while the app runs. application.yaml decides which collectors and sources
 * exist at all ({@link CollectorsConfiguration}); every one that exists is on until the owner
 * switches it off here. A switch is stored in the database, so it holds after a restart.
 *
 * <p>A collector that is off reads nothing, on the scheduler's tick and around runs alike. A
 * source that is off is skipped, and its collector goes on to the next one.
 */
@Component
public class CollectorSwitches {

    private static final Logger log = LoggerFactory.getLogger(CollectorSwitches.class);
    private static final String ON = "on";
    private static final String OFF = "off";

    private final SettingRepository settings;
    private final EventRepository events;
    private final Clock clock;

    public CollectorSwitches(SettingRepository settings, EventRepository events, Clock clock) {
        this.settings = settings;
        this.events = events;
        this.clock = clock;
    }

    /** True unless the owner switched this collector off. */
    public boolean isOn(String collector) {
        return isOnKey(key(collector));
    }

    /** True unless the owner switched this source off. The collector's own switch is not looked at. */
    public boolean isOn(String collector, String source) {
        return isOnKey(key(collector, source));
    }

    /** Switches a whole collector. Writes a {@code settings} event when the switch really moves. */
    public void set(String collector, boolean on, String actor) {
        store(key(collector), "collector " + collector, on, actor);
    }

    /** Switches one source of a collector. Writes a {@code settings} event when the switch really moves. */
    public void set(String collector, String source, boolean on, String actor) {
        store(key(collector, source), "usage source %s/%s".formatted(collector, source), on, actor);
    }

    private synchronized void store(String key, String what, boolean on, String actor) {
        boolean was = isOnKey(key);
        settings.put(key, on ? ON : OFF, clock.instant());
        if (was != on) {
            String summary = "%s switched %s".formatted(what, on ? ON : OFF);
            log.info("{}", summary);
            events.append(clock.instant(), "settings", summary, EventRepository.Subject.by(actor));
        }
    }

    private boolean isOnKey(String key) {
        return settings.find(key).map(value -> !OFF.equals(value)).orElse(true);
    }

    private static String key(String collector) {
        return "collector." + collector;
    }

    private static String key(String collector, String source) {
        return "collector.%s.%s".formatted(collector, source);
    }
}
