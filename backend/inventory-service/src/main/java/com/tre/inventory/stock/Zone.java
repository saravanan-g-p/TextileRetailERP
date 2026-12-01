package com.tre.inventory.stock;

import java.util.Set;

/** Stock zones (BR-INV-04). Only SALEABLE and REMNANT stock can be sold. */
public final class Zone {

    public static final String SALEABLE = "SALEABLE";
    public static final String QC_HOLD = "QC_HOLD";
    public static final String DAMAGED = "DAMAGED";
    public static final String REJECTED = "REJECTED";
    public static final String RETURNS = "RETURNS";
    public static final String REMNANT = "REMNANT";
    public static final String DISCREPANCY = "DISCREPANCY";
    public static final Set<String> ALL = Set.of(SALEABLE, QC_HOLD, DAMAGED, REJECTED, RETURNS, REMNANT, DISCREPANCY, "WIP");
    public static final Set<String> SELLABLE = Set.of(SALEABLE, REMNANT);

    private Zone() {
    }
}
