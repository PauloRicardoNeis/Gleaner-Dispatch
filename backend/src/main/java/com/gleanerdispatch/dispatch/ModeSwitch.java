package com.gleanerdispatch.dispatch;

import java.time.Clock;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.gleanerdispatch.backlog.EnumText;
import com.gleanerdispatch.backlog.InvalidConfigException;
import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.store.SettingRepository;

/**
 * Dry run or live, switchable while the app runs. The app starts in the mode of
 * {@code gleaner.dispatch.mode} (dry run unless set otherwise); once the owner has switched
 * on the Settings page, that choice is stored in the database and wins from then on, also
 * after a restart.
 *
 * <p>A switch takes effect at the next dispatcher pass. Switching to dry run only stops new
 * runs from starting; runs that are going carry on. To stop those, pause (see {@link PauseService}).
 */
@Component
public class ModeSwitch {

    private static final Logger log = LoggerFactory.getLogger(ModeSwitch.class);
    private static final String KEY = "dispatch.mode";

    private final DispatchProperties properties;
    private final SettingRepository settings;
    private final EventRepository events;
    private final Clock clock;

    public ModeSwitch(DispatchProperties properties, SettingRepository settings, EventRepository events, Clock clock) {
        this.properties = properties;
        this.settings = settings;
        this.events = events;
        this.clock = clock;
    }

    /** The mode the dispatcher works in now: the owner's stored choice, or else the configured one. */
    public DispatchMode current() {
        return settings.find(KEY).flatMap(ModeSwitch::read).orElse(properties.mode());
    }

    /**
     * Stores the owner's choice. Writes a {@code mode} event when the mode really changes.
     *
     * @param actor who asked for it, for the event log
     */
    public synchronized DispatchMode change(DispatchMode mode, String actor) {
        DispatchMode old = current();
        settings.put(KEY, EnumText.of(mode), clock.instant());
        if (old != mode) {
            String what = mode == DispatchMode.LIVE
                    ? "switched to live: the dispatcher now starts real runs"
                    : "switched to dry run: nothing new is started; runs that are going carry on";
            log.info("Dispatch mode: {}", what);
            events.append(clock.instant(), "mode", what, EventRepository.Subject.by(actor));
        }
        return mode;
    }

    /** A stored value this version does not know is ignored, so the configured mode applies. */
    private static Optional<DispatchMode> read(String stored) {
        try {
            return Optional.ofNullable(EnumText.parse(DispatchMode.class, stored, KEY));
        } catch (InvalidConfigException e) {
            log.warn("Ignoring the stored dispatch mode '{}'", stored);
            return Optional.empty();
        }
    }
}
