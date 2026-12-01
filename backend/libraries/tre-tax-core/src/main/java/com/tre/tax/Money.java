package com.tre.tax;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** INR money helpers: 2 decimals, HALF_UP. */
public final class Money {

    public static final BigDecimal HUNDRED = new BigDecimal("100");
    public static final int SCALE = 2;
    static final int WORK_SCALE = 10;

    private Money() {
    }

    public static BigDecimal of(String value) {
        return new BigDecimal(value).setScale(SCALE, RoundingMode.HALF_UP);
    }

    public static BigDecimal round(BigDecimal value) {
        return value.setScale(SCALE, RoundingMode.HALF_UP);
    }

    /** Amount at rate %, rounded to the paisa. */
    public static BigDecimal percentOf(BigDecimal amount, BigDecimal ratePercent) {
        return round(amount.multiply(ratePercent).divide(HUNDRED, WORK_SCALE, RoundingMode.HALF_UP));
    }

    /**
     * Invoice round-off to the nearest rupee (BR-PRC-03): returns the signed
     * adjustment so that {@code total + adjustment} is a whole rupee amount.
     * 0.50 rounds up.
     */
    public static BigDecimal roundOffToRupee(BigDecimal total) {
        BigDecimal rounded = total.setScale(0, RoundingMode.HALF_UP);
        return round(rounded.subtract(total));
    }
}
