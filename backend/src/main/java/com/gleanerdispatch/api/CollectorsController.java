package com.gleanerdispatch.api;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.gleanerdispatch.runner.collectors.ProviderCollector;
import com.gleanerdispatch.runner.collectors.UnknownCollectorException;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/**
 * Shows how each usage source is doing: working, broken (with the last error), not set up on
 * this computer, or switched off, and when it last gave a good reading. Also the Settings
 * page's switches: a whole collector, or one of its sources, off and on again. Before the
 * first tick the sources are listed as not tried yet.
 */
@RestController
public class CollectorsController {

    /** Body of the two switches: {@code {"enabled": false}} switches off, {@code true} on again. */
    public record SwitchRequest(@NotNull Boolean enabled) {
    }

    private final List<ProviderCollector> collectors;

    public CollectorsController(List<ProviderCollector> collectors) {
        this.collectors = collectors;
    }

    @GetMapping("/api/collectors")
    public List<ProviderCollector.SourceStatus> collectors() {
        return collectors.stream().flatMap(collector -> collector.status().stream()).toList();
    }

    /**
     * Switches a whole collector off or on. While it is off the provider's usage is not read,
     * neither on the scheduler's tick nor around runs. The switch is stored, so it holds after
     * a restart. Returns every source as {@code GET /api/collectors} does. 404 for a collector
     * this app does not have.
     */
    @PatchMapping("/api/collectors/{collector}")
    public List<ProviderCollector.SourceStatus> switchCollector(@PathVariable String collector,
            @Valid @RequestBody SwitchRequest request,
            @RequestHeader(name = Client.HEADER, required = false) String client) {
        find(collector).setEnabled(request.enabled(), Client.name(client));
        return collectors();
    }

    /**
     * Switches one source of a collector off or on; while it is off the collector skips it and
     * tries its next source. Returns every source as {@code GET /api/collectors} does. 404 for
     * an unknown collector or source.
     */
    @PatchMapping("/api/collectors/{collector}/sources/{source}")
    public List<ProviderCollector.SourceStatus> switchSource(@PathVariable String collector, @PathVariable String source,
            @Valid @RequestBody SwitchRequest request,
            @RequestHeader(name = Client.HEADER, required = false) String client) {
        find(collector).setSourceEnabled(source, request.enabled(), Client.name(client));
        return collectors();
    }

    private ProviderCollector find(String name) {
        return collectors.stream().filter(collector -> collector.name().equals(name)).findFirst()
                .orElseThrow(() -> new UnknownCollectorException(name));
    }
}
