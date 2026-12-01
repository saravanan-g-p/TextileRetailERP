package com.tre.tax;

/**
 * How a tax rule set selects its slab (BR-TAX-04).
 * Mirrors catalog {@code tax_rule.value_basis}.
 */
public enum ValueBasis {
    /** One flat rate; the rule set must contain exactly one slab starting at 0. */
    NONE,
    /** Slab chosen on the post-discount taxable value per stock unit. */
    PER_UNIT_TAXABLE_VALUE
}
