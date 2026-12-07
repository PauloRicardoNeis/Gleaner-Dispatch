package com.gleanerdispatch.api;

import java.util.List;

import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gleanerdispatch.store.EventRepository;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/** The event log: what the app did and what went wrong. */
@RestController
@Validated
public class EventController {

    private final EventRepository events;

    public EventController(EventRepository events) {
        this.events = events;
    }

    /**
     * Without {@code after}: the newest events, newest first (the dashboard's view).
     *
     * <p>With {@code after}: the events that came after event {@code after}, oldest first, at most
     * {@code limit} of them. This is how a client follows the log without missing or repeating
     * anything: remember the id of the last event it handled and ask again with that. Ids only grow.
     * To start from now, ask once without {@code after} and {@code limit=1}, and keep that id.
     */
    @GetMapping("/api/events")
    public List<EventRepository.Event> events(@RequestParam(required = false) @Min(0) Long after,
            @RequestParam(defaultValue = "100") @Min(1) @Max(500) int limit) {
        return after == null ? events.recent(limit) : events.after(after, limit);
    }
}
