package com.gleanerdispatch.scheduler;

import java.time.Clock;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.gleanerdispatch.backlog.BacklogService;
import com.gleanerdispatch.dispatch.DispatchService;
import com.gleanerdispatch.forecast.ForecastService;
import com.gleanerdispatch.runner.collectors.UsageCollector;
import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.usage.NewUsageSample;
import com.gleanerdispatch.usage.UsageService;

/**
 * One pass of the loop, every 15 minutes (set by {@code gleaner.scheduler.tick-interval}):
 * collect usage from every provider, refresh forecasts, re-read the task files, then let the
 * dispatcher decide.
 * Steps run in order; one failing collector does not stop the others.
 */
@Component
public class MainLoop {

    private static final Logger log = LoggerFactory.getLogger(MainLoop.class);

    private final List<UsageCollector> collectors;
    private final UsageService usage;
    private final ForecastService forecast;
    private final BacklogService backlog;
    private final DispatchService dispatch;
    private final EventRepository events;
    private final Clock clock;

    public MainLoop(List<UsageCollector> collectors, UsageService usage, ForecastService forecast,
            BacklogService backlog, DispatchService dispatch, EventRepository events, Clock clock) {
        this.collectors = collectors;
        this.usage = usage;
        this.forecast = forecast;
        this.backlog = backlog;
        this.dispatch = dispatch;
        this.events = events;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${gleaner.scheduler.tick-interval}",
            initialDelayString = "${gleaner.scheduler.initial-delay}")
    public void tick() {
        int stored = 0;
        int failed = 0;
        for (UsageCollector collector : collectors) {
            try {
                for (NewUsageSample sample : collector.collect()) {
                    usage.record(sample);
                    stored++;
                }
            } catch (Exception e) {
                failed++;
                log.warn("Collector '{}' failed: {}", collector.name(), e.getMessage());
                events.append(clock.instant(), "source_failure", collector.name() + ": " + e.getMessage());
            }
        }
        forecast.refresh();
        backlog.sync();
        dispatch.dispatch();

        String summary = "%d collector(s), %d sample(s) stored, %d failure(s)".formatted(collectors.size(), stored, failed);
        events.append(clock.instant(), "tick", summary);
        log.info("Tick: {}", summary);
    }
}
