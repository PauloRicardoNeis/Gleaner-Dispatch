package com.gleanerdispatch.usage;

import java.math.BigDecimal;

/**
 * One account's paid allowance on a provider, for example a Claude Max subscription.
 *
 * @param caution how careful the app is when spending this plan's leftover
 */
public record Plan(String id, String provider, String name, BigDecimal monthlyCost, String currency, Caution caution) {
}
