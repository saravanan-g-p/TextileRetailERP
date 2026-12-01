package com.tre.inventory.stock;

import java.math.BigDecimal;

public record Roll(long id, String rollBarcode, long variantId, Long parentRollId, String sourceType, long sourceDocId, long locationId,
        String zone, BigDecimal originalLength, BigDecimal remainingLength, BigDecimal reservedLength, BigDecimal availableLength,
        BigDecimal unitCost, String status, int version) {

    public static final String COLUMNS = "id, roll_barcode, variant_id, parent_roll_id, source_type, source_doc_id, location_id, zone,"
            + " original_length, remaining_length, reserved_length, available_length, unit_cost, status, version";
}
