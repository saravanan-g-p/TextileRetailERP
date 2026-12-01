package com.tre.tax;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * One line to tax.
 *
 * @param lineRef  caller's line identifier, echoed back
 * @param quantity quantity in stock units (used for per-unit slab selection), > 0
 * @param amount   line amount after all discounts; GST-inclusive or exclusive according to the policy
 * @param rules    rule set effective on the document date for the line's HSN
 */
public record TaxLineRequest(String lineRef, BigDecimal quantity, BigDecimal amount, TaxRuleSet rules) {
    public TaxLineRequest {
        Objects.requireNonNull(lineRef, "lineRef");
        Objects.requireNonNull(quantity, "quantity");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(rules, "rules");
        if (quantity.signum() <= 0) {
            throw new IllegalArgumentException("Line " + lineRef + ": quantity must be positive");
        }
        if (amount.signum() < 0) {
            throw new IllegalArgumentException("Line " + lineRef + ": amount cannot be negative");
        }
    }
}
