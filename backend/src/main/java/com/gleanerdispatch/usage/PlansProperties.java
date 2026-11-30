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
            List<WindowConfig> windows,
            CautionConfig caution) {

        public PlanConfig {
            windows = windows == null ? List.of() : windows;
            caution = caution == null ? new CautionConfig(null, null, null, null) : caution;
        }
    }

    public record WindowConfig(String kind, Integer lengthMinutes, String limitUnit) {
    }

    /**
     * The optional {@code caution:} block of a plan, for example
     * {@code caution: { percentile: 10, start-reserve: 20, floor: 10, protected-hours: 6 }}.
     * Anything left out falls back to {@link Caution#DEFAULT}.
     */
    public record CautionConfig(Double percentile, Double startReserve, Double floor, Double protectedHours) {

        public Caution toCaution() {
            Caution d = Caution.DEFAULT;
            return new Caution(
                    percentile != null ? percentile : d.percentile(),
                    startReserve != null ? startReserve : d.startReserve(),
                    floor != null ? floor : d.floor(),
                    protectedHours != null ? protectedHours : d.protectedHours());
        }
    }
}
