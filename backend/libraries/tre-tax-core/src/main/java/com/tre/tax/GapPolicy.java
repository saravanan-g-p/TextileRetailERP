package com.tre.tax;

/**
 * BR-TAX-09 (PROVISIONAL, awaiting CA confirmation): what to do when a
 * tax-inclusive amount fits no value slab.
 *
 * <p>Example with slabs "per-unit taxable value up to 2,500 at 5 %, above at 18 %":
 * an inclusive price of 2,700 gives 2,571.43 at 5 % (above 2,500) and 2,288.14 at
 * 18 % (below 2,500), so neither slab applies.
 *
 * <p>The policy is never hard-coded by callers: it is read from the organization
 * setting {@code tax.inclusive-slab-gap.policy}.
 */
public enum GapPolicy {
    /** Apply the higher of the two neighbouring slab rates and return a warning. Never under-collects tax. */
    HIGHER_RATE,
    /** Apply the lower of the two neighbouring slab rates and return a warning. */
    LOWER_RATE,
    /** Refuse to calculate; the price must be changed. */
    REJECT
}
