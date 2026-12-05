package com.gleanerdispatch.usage;

import java.math.BigDecimal;
import java.util.List;

/**
 * The contents of config/plans.yaml: the {@code gleaner.plans} list.
 * {@link PlanSync} reads the file and copies it into the database on startup.
 */
public record PlansProperties(List<PlanConfig> plans) {

    public PlansProperties {
        plans = plans == null ? List.of() : plans;
    }

    public record PlanConfig(
            String id,
            String provider,
            String name,
            BigDecimal monthlyCost,
            String currency,
            List<WindowConfig> windows) {

        public PlanConfig {
            windows = windows == null ? List.of() : windows;
        }
    }

    public record WindowConfig(String kind, Integer lengthMinutes, String limitUnit) {
    }
}
