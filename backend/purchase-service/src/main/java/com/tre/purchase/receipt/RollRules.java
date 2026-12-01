package com.tre.purchase.receipt;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Fabric roll checks at receipt (BR-FAB-01) and the GRN roll barcode format. */
final class RollRules {

    static final String PREFIX = "RG";

    private RollRules() {
    }

    /** RG + GRN id (8 digits) + roll sequence within the GRN (3 digits), e.g. RG00000042007. */
    static String barcode(long grnId, int seq) {
        if (grnId > 99_999_999L || seq < 1 || seq > 999) {
            throw new IllegalArgumentException("Roll barcode range exceeded (grn " + grnId + ", roll " + seq + ")");
        }
        return PREFIX + String.format("%08d%03d", grnId, seq);
    }

    /** Absolute difference between measured and labelled length, as a percentage of the labelled length. */
    static BigDecimal variancePercent(BigDecimal labelled, BigDecimal measured) {
        return measured.subtract(labelled).abs().multiply(BigDecimal.valueOf(100)).divide(labelled, 2, RoundingMode.HALF_UP);
    }

    static boolean withinTolerance(BigDecimal labelled, BigDecimal measured, BigDecimal tolerancePercent) {
        return variancePercent(labelled, measured).compareTo(tolerancePercent) <= 0;
    }
}
