package com.gleanerdispatch.api;

import java.math.BigDecimal;

import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.gleanerdispatch.forecast.ForecastService;
import com.gleanerdispatch.usage.Plan;
import com.gleanerdispatch.usage.PlanEdit;
import com.gleanerdispatch.usage.PlanService;

/**
 * The Settings page's edit of a plan. Reading the plans is part of {@code GET /api/status}.
 */
@RestController
public class PlanController {

    /**
     * Body of PATCH /api/plans/{id}: only the settings to change; whatever is left out stays as
     * it is. The id, the provider and the windows cannot be changed here.
     */
    public record PlanChanges(String name, BigDecimal monthlyCost, String currency, CautionChanges caution) {
    }

    /**
     * How careful the app is with the plan (see usage.Caution). Percentile, start reserve and
     * floor are percentages from 0 to 100; protected hours must not be negative.
     */
    public record CautionChanges(Double percentile, Double startReserve, Double floor, Double protectedHours) {
    }

    private final PlanService plans;
    private final ForecastService forecasts;

    public PlanController(PlanService plans, ForecastService forecasts) {
        this.plans = plans;
        this.forecasts = forecasts;
    }

    /**
     * Changes a plan: the new values are written into config/plans.yaml, in place, and used at
     * once. The forecasts are worked out again right away, so the spendable amounts on the
     * dashboard follow the new caution without waiting for the next tick. 400 for a value that
     * is not allowed, 404 for an unknown plan, 409 when plans.yaml has a mistake or the plan is
     * written in a way that cannot be changed safely (nothing is written then).
     */
    @PatchMapping("/api/plans/{id}")
    public Plan patchPlan(@PathVariable String id, @RequestBody PlanChanges changes,
            @RequestHeader(name = Client.HEADER, required = false) String client) {
        CautionChanges caution = changes.caution() != null ? changes.caution() : new CautionChanges(null, null, null, null);
        Plan plan = plans.update(id, new PlanEdit(changes.name(), changes.monthlyCost(), changes.currency(),
                caution.percentile(), caution.startReserve(), caution.floor(), caution.protectedHours()),
                Client.name(client));
        forecasts.refresh();
        return plan;
    }
}
