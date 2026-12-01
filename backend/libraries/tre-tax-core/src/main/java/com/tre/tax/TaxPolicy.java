package com.tre.tax;

import java.util.Objects;

/** Per-document calculation settings. {@code gapPolicy} comes from organization settings (BR-TAX-09). */
public record TaxPolicy(PriceMode priceMode, SupplyType supplyType, GapPolicy gapPolicy) {
    public TaxPolicy {
        Objects.requireNonNull(priceMode, "priceMode");
        Objects.requireNonNull(supplyType, "supplyType");
        Objects.requireNonNull(gapPolicy, "gapPolicy");
    }
}
