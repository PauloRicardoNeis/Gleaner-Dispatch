package com.gleanerdispatch.usage;

import java.math.BigDecimal;

/** One account's paid allowance on a provider, for example a Claude Max subscription. */
public record Plan(String id, String provider, String name, BigDecimal monthlyCost, String currency) {
}
