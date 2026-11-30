package com.gleanerdispatch.runner.collectors;

import java.util.List;

import com.gleanerdispatch.usage.NewUsageSample;

/**
 * Reads current usage from one provider. Each implementation is a Spring bean, and the
 * scheduler calls every one of them on each tick.
 *
 * <p>Next to build: a Claude collector (OAuth usage endpoint) and a Codex collector
 * ({@code codex app-server} rate limits). See the spec section "How to read usage".
 */
public interface UsageCollector {

    /** A short name for logs and the event table, e.g. {@code claude}. */
    String name();

    /**
     * Returns one sample per window this collector knows about. Throwing is fine: the
     * scheduler logs a {@code source_failure} event and carries on with the other collectors.
     */
    List<NewUsageSample> collect() throws Exception;
}
