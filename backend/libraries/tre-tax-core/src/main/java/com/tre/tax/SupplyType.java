package com.tre.tax;

/** BR-TAX-02: decided by supplying location state vs place of supply. */
public enum SupplyType {
    /** Same state: CGST + SGST, split 50:50. */
    INTRA_STATE,
    /** Different state: IGST. */
    INTER_STATE;

    public static SupplyType of(String supplierStateCode, String placeOfSupplyStateCode) {
        if (supplierStateCode == null || placeOfSupplyStateCode == null) {
            throw new IllegalArgumentException("Both state codes are required to decide the supply type");
        }
        return supplierStateCode.equals(placeOfSupplyStateCode) ? INTRA_STATE : INTER_STATE;
    }
}
