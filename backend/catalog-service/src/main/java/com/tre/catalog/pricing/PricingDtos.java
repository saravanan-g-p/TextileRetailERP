package com.tre.catalog.pricing;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public final class PricingDtos {

    private PricingDtos() {
    }

    /**
     * locationId 0 (or null) is the organisation-wide price; a branch id creates a branch override.
     * effectiveFrom is UTC; empty means now.
     */
    public record SetPriceRequest(@NotNull Long variantId, @PositiveOrZero Long locationId,
            @NotNull @DecimalMin("0.01") @Digits(integer = 16, fraction = 2) BigDecimal sellingPrice,
            @DecimalMin("0.01") @Digits(integer = 16, fraction = 2) BigDecimal remnantPrice,
            LocalDateTime effectiveFrom,
            @Size(max = 200) String changeReason) {
    }

    public record PriceItem(long id, long variantId, long locationId, BigDecimal sellingPrice, BigDecimal remnantPrice,
            LocalDateTime effectiveFrom, LocalDateTime effectiveTo, String changeReason, String createdBy, int version) {
    }

    /** gapWarning is set when the inclusive price falls in a GST value-slab gap (BR-TAX-09, provisional). */
    public record SetPriceResponse(PriceItem price, String gapWarning) {
    }

    public record EffectivePrice(long variantId, String skuCode, BigDecimal mrp, BigDecimal sellingPrice, BigDecimal remnantPrice,
            Long priceItemId, boolean branchOverride, LocalDateTime effectiveFrom, String status) {
    }

    /** priceListId identifies the retail price list the prices come from; POS bills record it (additive field). */
    public record EffectivePricesResponse(long locationId, LocalDateTime at, boolean taxInclusive, long priceListId,
            String priceListCode, List<EffectivePrice> prices) {
    }
}
