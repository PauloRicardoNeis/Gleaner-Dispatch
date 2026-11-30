package com.gleanerdispatch.api;

import java.time.Instant;
import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.gleanerdispatch.forecast.Forecast;
import com.gleanerdispatch.forecast.ForecastService;
import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.store.PlanRepository;
import com.gleanerdispatch.store.UsageWindowRepository;
import com.gleanerdispatch.usage.Plan;
import com.gleanerdispatch.usage.UsageSample;
import com.gleanerdispatch.usage.UsageService;

/** A one-call overview: every plan, its windows, and the latest reading and forecast of each. */
@RestController
public class StatusController {

    public record Status(Instant lastTickAt, List<PlanStatus> plans) {
    }

    public record PlanStatus(Plan plan, List<WindowStatus> windows) {
    }

    public record WindowStatus(String windowId, String kind, UsageSample latest, Forecast forecast) {
    }

    private final PlanRepository plans;
    private final UsageWindowRepository windows;
    private final UsageService usage;
    private final EventRepository events;
    private final ForecastService forecasts;

    public StatusController(PlanRepository plans, UsageWindowRepository windows, UsageService usage,
            EventRepository events, ForecastService forecasts) {
        this.plans = plans;
        this.windows = windows;
        this.usage = usage;
        this.events = events;
        this.forecasts = forecasts;
    }

    @GetMapping("/api/status")
    public Status status() {
        List<PlanStatus> planStatuses = plans.findAll().stream()
                .map(plan -> new PlanStatus(plan, windows.findByPlan(plan.id()).stream()
                        .map(w -> new WindowStatus(w.id(), w.kind(), usage.latest(w.id()).orElse(null),
                                forecasts.latest(w.id()).orElse(null)))
                        .toList()))
                .toList();
        Instant lastTick = events.latestOfType("tick").map(EventRepository.Event::at).orElse(null);
        return new Status(lastTick, planStatuses);
    }

    @GetMapping("/api/events")
    public List<EventRepository.Event> events() {
        return events.recent(100);
    }
}
