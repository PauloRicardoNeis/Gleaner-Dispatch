package com.gleanerdispatch.api;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.gleanerdispatch.runner.collectors.ProviderCollector;

/**
 * Shows how each usage source is doing: working, broken (with the last error), or not set up
 * on this computer, and when it last gave a good reading. Empty until the first tick has run.
 */
@RestController
public class CollectorsController {

    private final List<ProviderCollector> collectors;

    public CollectorsController(List<ProviderCollector> collectors) {
        this.collectors = collectors;
    }

    @GetMapping("/api/collectors")
    public List<ProviderCollector.SourceStatus> collectors() {
        return collectors.stream().flatMap(collector -> collector.status().stream()).toList();
    }
}
