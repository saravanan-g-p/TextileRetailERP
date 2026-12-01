package com.tre.organization.master;

/** source: ROUTE (explicit row in the matrix) or POLICY (the BR-TRF-01 default for the two location types). */
public record TransferRoute(Long id, long fromLocationId, String fromCode, String fromType, long toLocationId, String toCode,
        String toType, boolean allowed, boolean requiresHoApproval, int expectedTransitDays, String source, Integer version) {
}
