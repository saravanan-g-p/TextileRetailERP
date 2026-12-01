package com.tre.inventory.adjustment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public final class AdjustmentDtos {

    private AdjustmentDtos() {
    }

    /**
     * @param unitCost IN lines only; defaults to the current moving average. Required when the item has no cost yet.
     * @param rollBarcode roll fabric OUT lines (a cut or loss on that roll). Roll fabric cannot be adjusted IN in R1.
     */
    public record LineInput(@NotNull Long variantId,
            @NotBlank @Pattern(regexp = "SALEABLE|QC_HOLD|DAMAGED|REJECTED|RETURNS|REMNANT") String zone,
            @NotBlank @Pattern(regexp = "IN|OUT") String direction,
            @NotNull @DecimalMin("0.001") @Digits(integer = 12, fraction = 3) BigDecimal quantity,
            @DecimalMin("0") @Digits(integer = 14, fraction = 4) BigDecimal unitCost, @Size(max = 48) String rollBarcode) {
    }

    public record CreateAdjustment(@NotNull Long locationId, @NotBlank @Size(max = 30) String reasonCode, @Size(max = 500) String reasonText,
            @NotEmpty @Size(max = 200) List<@Valid LineInput> lines) {
    }

    public record DecisionRequest(@NotNull Integer version, @Size(max = 500) String comment) {
    }

    public record Adjustment(long id, String adjustmentNumber, long locationId, String reasonCode, String reasonText, String status,
            BigDecimal netValue, String requestedBy, String approvedBy, LocalDateTime approvedAt, LocalDateTime postedAt, LocalDateTime createdAt,
            int version) {
        static final String COLUMNS = "id, adjustment_number, location_id, reason_code, reason_text, status, net_value, requested_by,"
                + " approved_by, approved_at, posted_at, created_at, version";
    }

    public record AdjustmentLine(long id, int lineNo, long variantId, String skuCode, Long rollId, String rollBarcode, String zone,
            String direction, BigDecimal quantity, BigDecimal unitCost, BigDecimal lineValue) {
    }

    public record AdjustmentDetail(Adjustment adjustment, List<AdjustmentLine> lines, BigDecimal grossValue) {
    }
}
