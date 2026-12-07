package com.gleanerdispatch.api;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.info.BuildProperties;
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

/**
 * A one-call overview: every plan, its windows, and the latest reading and forecast of each.
 * It also says which program is answering, so a client that finds something on the port (the
 * desktop app, the start-at-sign-in scripts) can tell a Gleaner Dispatch from anything else, and
 * the process it started from one started by someone else.
 */
@RestController
public class StatusController {

    /** The value of {@link Status#app()}: what every Gleaner Dispatch answers, and nothing else does. */
    public static final String APP = "gleaner-dispatch";

    /**
     * @param app       always {@value #APP}
     * @param version   the app's version, from the build ("unknown" when run without a build, as in some IDEs)
     * @param pid       the process id of the Java process answering
     * @param configDir the full path of the config folder this process reads
     * @param dataDir   the full path of the data folder this process writes (database, logs, transcripts)
     */
    public record Status(String app, String version, long pid, String configDir, String dataDir,
            Instant lastTickAt, List<PlanStatus> plans) {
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
    private final String version;
    private final String configDir;
    private final String dataDir;

    public StatusController(PlanRepository plans, UsageWindowRepository windows, UsageService usage,
            EventRepository events, ForecastService forecasts, ObjectProvider<BuildProperties> build,
            @Value("${gleaner.config-dir}") Path configDir, @Value("${gleaner.data-dir}") Path dataDir) {
        this.plans = plans;
        this.windows = windows;
        this.usage = usage;
        this.events = events;
        this.forecasts = forecasts;
        BuildProperties properties = build.getIfAvailable();
        this.version = properties != null && properties.getVersion() != null ? properties.getVersion() : "unknown";
        this.configDir = configDir.toAbsolutePath().normalize().toString();
        this.dataDir = dataDir.toAbsolutePath().normalize().toString();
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
        return new Status(APP, version, ProcessHandle.current().pid(), configDir, dataDir, lastTick, planStatuses);
    }

    @GetMapping("/api/events")
    public List<EventRepository.Event> events() {
        return events.recent(100);
    }
}
