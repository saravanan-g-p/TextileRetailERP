package com.tre.tax;

import java.math.BigDecimal;

/**
 * Result for one line. Amounts are rounded to the paisa and always add up:
 * {@code taxableValue + cgst + sgst + igst + cess == lineTotal}.
 *
 * @param slabGapApplied true when BR-TAX-09 decided the rate; the caller must show {@code warning}
 * @param warning        human-readable warning, or null
 */
public record TaxLineResult(
        String lineRef,
        String hsnCode,
        BigDecimal taxableValue,
        BigDecimal gstRate,
        BigDecimal cgstRate,
        BigDecimal sgstRate,
        BigDecimal igstRate,
        BigDecimal cessRate,
        BigDecimal cgstAmount,
        BigDecimal sgstAmount,
        BigDecimal igstAmount,
        BigDecimal cessAmount,
        BigDecimal lineTotal,
        boolean slabGapApplied,
        String warning) {

    public BigDecimal totalTax() {
        return cgstAmount.add(sgstAmount).add(igstAmount).add(cessAmount);
    }
}
