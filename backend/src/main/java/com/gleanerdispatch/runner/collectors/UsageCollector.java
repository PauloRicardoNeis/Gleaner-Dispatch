package com.gleanerdispatch.runner.collectors;

import java.util.List;

import com.gleanerdispatch.usage.NewUsageSample;

/**
 * Reads current usage from one provider. Each implementation is a Spring bean, and the
 * scheduler calls every one of them on each tick.
 *
 * <p>The real implementation is {@link ProviderCollector}: one per provider (Claude, Codex),
 * each trying its {@link UsageSource}s in priority order. See docs/collectors.md.
 */
public interface UsageCollector {

    /** A short name for logs and the event table, e.g. {@code claude}. */
    String name();

    /**
     * Returns one sample per window this collector knows about. Throwing is allowed: the
     * scheduler logs a {@code source_failure} event (on every tick) and carries on with the
     * other collectors. {@link ProviderCollector} does not throw; it reports a broken source
     * once, and its recovery once.
     */
    List<NewUsageSample> collect() throws Exception;

    /**
     * True when this collector reads the usage of plans with this {@code provider} value in
     * plans.yaml (for example {@code anthropic}). {@link PlanUsageReader} uses it to ask for
     * one plan's reading between ticks, right before and after a run. The default is false:
     * such a collector is only asked on the scheduler's tick.
     */
    default boolean readsProvider(String provider) {
        return false;
    }
}
