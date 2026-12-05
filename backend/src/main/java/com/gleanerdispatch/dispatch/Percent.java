package com.gleanerdispatch.dispatch;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Writes percent amounts for messages: one decimal at most, so 6.0 reads "6" and 8.25 reads "8.3". */
final class Percent {

    private Percent() {
    }

    static String text(double value) {
        BigDecimal rounded = BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros();
        return rounded.signum() == 0 ? "0" : rounded.toPlainString();
    }
}
