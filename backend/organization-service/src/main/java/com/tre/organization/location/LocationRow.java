package com.tre.organization.location;

import java.time.LocalDate;

public record LocationRow(long id, long organizationId, String code, String name, String locationType, boolean stockHolding,
        Long gstRegistrationId, String stateCode, String addressLine1, String addressLine2, String city, String district,
        String pincode, String phone, String email, LocalDate openedOn, LocalDate closedOn, String status, int version) {

    public boolean virtual() {
        return locationType.startsWith("VIRTUAL");
    }
}
