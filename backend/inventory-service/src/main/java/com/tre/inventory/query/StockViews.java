package com.tre.inventory.query;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public final class StockViews {

    private StockViews() {
    }

    public record BalanceRow(long variantId, String skuCode, String stockUomCode, long locationId, String zone, BigDecimal onHandQty,
            BigDecimal reservedQty, BigDecimal availableQty, LocalDateTime updatedAt) {
    }

    public record RollRow(long id, String rollBarcode, long variantId, String skuCode, Long parentRollId, String sourceType,
            long sourceDocId, long locationId, String zone, BigDecimal originalLength, BigDecimal remainingLength,
            BigDecimal reservedLength, BigDecimal availableLength, String status, LocalDateTime receivedAt) {
    }

    public record LedgerRow(long id, String movementType, long variantId, Long rollId, BigDecimal quantity, String stockUomCode,
            Long fromLocationId, String fromZone, Long toLocationId, String toZone, BigDecimal unitCost, BigDecimal totalValue,
            String sourceService, String sourceDocType, long sourceDocId, String sourceDocNumber, long sourceLineId,
            LocalDate businessDate, LocalDateTime postedAt, String actorId) {
    }

    /** Value at the organization-wide moving average cost (BR-INV-05). */
    public record ValuationRow(long variantId, String skuCode, long locationId, String zone, BigDecimal onHandQty, BigDecimal avgUnitCost,
            BigDecimal value) {
    }
}
