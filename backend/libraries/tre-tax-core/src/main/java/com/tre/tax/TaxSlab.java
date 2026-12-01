package com.tre.tax;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * One value slab of a rule set. Bounds are inclusive and apply to the per-unit
 * taxable value. {@code maxValue == null} means no upper limit.
 */
public record TaxSlab(BigDecimal minValue, BigDecimal maxValue, BigDecimal gstRate, BigDecimal cessRate) {

    public TaxSlab {
        Objects.requireNonNull(minValue, "minValue");
        Objects.requireNonNull(gstRate, "gstRate");
        cessRate = cessRate == null ? BigDecimal.ZERO : cessRate;
        if (minValue.signum() < 0) {
            throw new IllegalArgumentException("Slab minimum cannot be negative");
        }
        if (maxValue != null && maxValue.compareTo(minValue) < 0) {
            throw new IllegalArgumentException("Slab maximum must be >= minimum");
        }
        if (gstRate.signum() < 0 || gstRate.compareTo(Money.HUNDRED) > 0 || cessRate.signum() < 0) {
            throw new IllegalArgumentException("Rates must be between 0 and 100");
        }
    }

    public static TaxSlab flat(BigDecimal gstRate) {
        return new TaxSlab(BigDecimal.ZERO, null, gstRate, BigDecimal.ZERO);
    }

    boolean contains(BigDecimal perUnitValue) {
        return perUnitValue.compareTo(minValue) >= 0 && (maxValue == null || perUnitValue.compareTo(maxValue) <= 0);
    }

    BigDecimal combinedRate() {
        return gstRate.add(cessRate);
    }
}
