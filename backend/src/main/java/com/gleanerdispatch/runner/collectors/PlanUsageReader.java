package com.gleanerdispatch.runner.collectors;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.gleanerdispatch.store.PlanRepository;
import com.gleanerdispatch.usage.NewUsageSample;
import com.gleanerdispatch.usage.Plan;
import com.gleanerdispatch.usage.UsageService;

/**
 * Asks for one plan's usage right now, between scheduler ticks. The control plane calls it
 * just before a run starts, while it is going and just after it ends, so the cost of the run
 * can be seen and a run that costs far more than expected can be stopped.
 *
 * <p>It does not read anything itself. It finds the collector for the plan's provider and
 * calls the same {@code collect()} the scheduler calls, so the sources are tried in the same
 * order and a broken source is reported the same way. What comes back is stored as ordinary
 * usage samples; callers then read the latest sample of each window. When the plan has no
 * collector (a plan whose readings are typed in by hand, or a provider that is switched off)
 * nothing is stored and the latest sample is simply as old as it is.
 */
@Component
public class PlanUsageReader {

    private static final Logger log = LoggerFactory.getLogger(PlanUsageReader.class);

    private final List<UsageCollector> collectors;
    private final PlanRepository plans;
    private final UsageService usage;

    public PlanUsageReader(List<UsageCollector> collectors, PlanRepository plans, UsageService usage) {
        this.collectors = collectors;
        this.plans = plans;
        this.usage = usage;
    }

    /**
     * Reads the plan's provider now and stores the readings. Never throws.
     *
     * @return how many new samples were stored; 0 when the plan has no collector, the collector
     *         failed, or it had nothing new to report
     */
    public int refresh(String planId) {
        String provider = plans.findAll().stream()
                .filter(plan -> plan.id().equals(planId))
                .map(Plan::provider)
                .findFirst()
                .orElse(null);
        if (provider == null) {
            return 0;
        }
        int stored = 0;
        for (UsageCollector collector : collectors) {
            if (!collector.readsProvider(provider)) {
                continue;
            }
            try {
                // A collector reads every plan of its provider in one go; all of it is worth keeping.
                for (NewUsageSample sample : collector.collect()) {
                    usage.record(sample);
                    stored++;
                }
            } catch (Exception e) {
                log.warn("Could not read the usage of plan '{}' from collector '{}': {}", planId, collector.name(),
                        e.getMessage() != null ? e.getMessage() : e.toString());
            }
        }
        return stored;
    }
}
