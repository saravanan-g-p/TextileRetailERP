package com.tre.catalog.tax;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public final class TaxDtos {

    private TaxDtos() {
    }

    public record Hsn(long id, String code, String description) {
    }

    public record CreateHsnRequest(
            @NotBlank @Pattern(regexp = "^[0-9]{4}([0-9]{2}){0,2}$", message = "4, 6 or 8 digits") String code,
            @NotBlank @Size(max = 300) String description) {
    }

    public record TaxRuleRow(long id, String hsnCode, LocalDate effectiveFrom, LocalDate effectiveTo, String valueBasis,
            BigDecimal slabMin, BigDecimal slabMax, BigDecimal gstRate, BigDecimal cessRate, String notificationRef,
            String verifiedBy, int version) {
    }

    public record SlabInput(
            @NotNull @DecimalMin("0.00") BigDecimal minValue,
            BigDecimal maxValue,
            @NotNull @DecimalMin("0.00") @DecimalMax("100.00") BigDecimal gstRate,
            @DecimalMin("0.00") @DecimalMax("100.00") BigDecimal cessRate) {
    }

    /**
     * Replaces the HSN's rule set from {@code effectiveFrom}. {@code notificationRef} cites the government notification
     * the rate comes from; {@code verifiedBy} names the CA or reviewer who confirmed it (BR-TAX-03).
     */
    public record ReplaceTaxRulesRequest(
            @NotNull LocalDate effectiveFrom,
            @NotBlank @Pattern(regexp = "^(NONE|PER_UNIT_TAXABLE_VALUE)$") String valueBasis,
            @NotEmpty @Size(max = 5) List<@Valid SlabInput> slabs,
            @NotBlank @Size(max = 120) String notificationRef,
            @Size(max = 120) String verifiedBy) {
    }

    public record TaxRuleSetView(String hsnCode, LocalDate effectiveFrom, LocalDate effectiveTo, String valueBasis,
            List<TaxRuleRow> slabs, boolean verified) {
    }

    public record QuoteLine(@NotBlank @Size(max = 40) String lineRef, @NotNull Long variantId,
            @NotNull @Positive BigDecimal quantity, @NotNull @DecimalMin("0.00") BigDecimal amount) {
    }

    /** amount is the line value after discount, tax-inclusive (BR-TAX-05). */
    public record QuoteRequest(@NotNull Long locationId, @Pattern(regexp = "^[0-9]{2}$") String placeOfSupplyStateCode,
            LocalDate date, @NotEmpty @Size(max = 300) List<@Valid QuoteLine> lines) {
    }

    public record QuoteLineResult(String lineRef, long variantId, String hsnCode, BigDecimal quantity, BigDecimal amount,
            BigDecimal taxableValue, BigDecimal gstRate, BigDecimal cgstAmount, BigDecimal sgstAmount, BigDecimal igstAmount,
            BigDecimal cessAmount, BigDecimal lineTotal, boolean slabGapApplied, String warning) {
    }

    public record QuoteResponse(LocalDate date, String supplyType, String gapPolicy, boolean gapPolicyProvisional,
            List<QuoteLineResult> lines, BigDecimal taxableTotal, BigDecimal taxTotal, BigDecimal grandTotal) {
    }
}
