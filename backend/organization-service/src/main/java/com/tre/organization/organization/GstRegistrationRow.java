package com.tre.organization.organization;

import java.time.LocalDate;

public record GstRegistrationRow(long id, long organizationId, String gstin, String stateCode, String legalName,
        String registrationType, LocalDate effectiveFrom, LocalDate effectiveTo, int version) {

    public boolean activeOn(LocalDate date) {
        return !effectiveFrom.isAfter(date) && (effectiveTo == null || !effectiveTo.isBefore(date));
    }
}
