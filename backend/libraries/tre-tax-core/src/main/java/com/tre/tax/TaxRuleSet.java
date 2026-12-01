package com.tre.tax;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * All slabs effective for one HSN on one date, as loaded from catalog
 * {@code tax_rule} rows. Validated on construction: slabs sorted, starting at 0,
 * non-overlapping, only the last one open-ended.
 */
public record TaxRuleSet(String hsnCode, ValueBasis valueBasis, List<TaxSlab> slabs) {

    public TaxRuleSet {
        Objects.requireNonNull(hsnCode, "hsnCode");
        Objects.requireNonNull(valueBasis, "valueBasis");
        if (slabs == null || slabs.isEmpty()) {
            throw new IllegalArgumentException("HSN " + hsnCode + ": at least one slab is required");
        }
        List<TaxSlab> sorted = new ArrayList<>(slabs);
        sorted.sort(Comparator.comparing(TaxSlab::minValue));
        if (sorted.getFirst().minValue().signum() != 0) {
            throw new IllegalArgumentException("HSN " + hsnCode + ": first slab must start at 0");
        }
        if (valueBasis == ValueBasis.NONE && sorted.size() != 1) {
            throw new IllegalArgumentException("HSN " + hsnCode + ": a rule without value basis has exactly one slab");
        }
        for (int i = 0; i < sorted.size() - 1; i++) {
            TaxSlab current = sorted.get(i);
            TaxSlab next = sorted.get(i + 1);
            if (current.maxValue() == null) {
                throw new IllegalArgumentException("HSN " + hsnCode + ": only the last slab may be open-ended");
            }
            if (current.maxValue().compareTo(next.minValue()) >= 0) {
                throw new IllegalArgumentException("HSN " + hsnCode + ": slabs overlap at " + next.minValue());
            }
        }
        slabs = List.copyOf(sorted);
    }

    public static TaxRuleSet flat(String hsnCode, java.math.BigDecimal gstRate) {
        return new TaxRuleSet(hsnCode, ValueBasis.NONE, List.of(TaxSlab.flat(gstRate)));
    }
}
