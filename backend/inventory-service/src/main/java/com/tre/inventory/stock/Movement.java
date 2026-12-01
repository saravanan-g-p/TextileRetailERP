package com.tre.inventory.stock;

import java.math.BigDecimal;

/**
 * One movement of a positive quantity (stock unit) between (location, zone) pairs. {@code from == null} means stock
 * enters the business (GRN, gain); {@code to == null} means it leaves (sale, vendor return, loss).
 *
 * @param fromReserved quantity at {@code from} that is already reserved for this movement (reservation being consumed)
 * @param unitCost cost per stock unit for this movement; {@code null} = use the current moving average (issues, moves)
 */
public record Movement(String type, long variantId, Long rollId, BigDecimal quantity, String txnUom, BigDecimal txnQty,
        BigDecimal factor, Side from, Side to, BigDecimal unitCost, BigDecimal fromReserved, Source source) {

    public record Side(long locationId, String zone) {
    }

    /** The document line that caused the movement; (docType, lineId, type, seq) is unique in the ledger. */
    public record Source(String service, String docType, long docId, String docNumber, long lineId, int seq, String eventId) {
    }

    public static Movement of(String type, long variantId, Long rollId, BigDecimal qty, String stockUom, Side from, Side to,
            BigDecimal unitCost, Source source) {
        return new Movement(type, variantId, rollId, qty, stockUom, qty, BigDecimal.ONE, from, to, unitCost, BigDecimal.ZERO, source);
    }

    public Movement consumingReservation(BigDecimal reserved) {
        return new Movement(type, variantId, rollId, quantity, txnUom, txnQty, factor, from, to, unitCost, reserved, source);
    }
}
