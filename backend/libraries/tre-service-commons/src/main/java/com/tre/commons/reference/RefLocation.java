package com.tre.commons.reference;

/** Row of the local {@code ref_location} copy. */
public record RefLocation(long locationId, String code, String name, String locationType, String stateCode, String gstin,
        boolean stockHolding, boolean active) {
}
