package com.gleanerdispatch.usage;

import java.math.BigDecimal;

/**
 * What the owner wants changed about one plan: its name, what it costs, and how careful the
 * app is with it. A null leaves that setting as it is. The plan's id, provider and windows are
 * not here: readings and forecasts hang on them, so they are only changed in plans.yaml by hand.
 *
 * @param percentile     see {@link Caution}; likewise the three after it
 */
public record PlanEdit(String name, BigDecimal monthlyCost, String currency, Double percentile, Double startReserve,
        Double floor, Double protectedHours) {

    /**
     * The plan with these changes made.
     *
     * @throws IllegalArgumentException when a new value is not allowed; the message names the field
     */
    public Plan applyTo(Plan plan) {
        if (name != null && name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        if (monthlyCost != null && monthlyCost.signum() < 0) {
            throw new IllegalArgumentException("monthlyCost must not be negative, got " + monthlyCost.toPlainString());
        }
        if (currency != null && currency.isBlank()) {
            throw new IllegalArgumentException("currency must not be blank");
        }
        Caution old = plan.caution();
        Caution caution = new Caution(
                percentile != null ? percentile : old.percentile(),
                startReserve != null ? startReserve : old.startReserve(),
                floor != null ? floor : old.floor(),
                protectedHours != null ? protectedHours : old.protectedHours());
        return new Plan(plan.id(), plan.provider(),
                name != null ? name.trim() : plan.name(),
                monthlyCost != null ? monthlyCost : plan.monthlyCost(),
                currency != null ? currency.trim() : plan.currency(),
                caution);
    }
}
