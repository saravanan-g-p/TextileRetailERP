package com.tre.organization.calendar;

import java.time.LocalDate;
import java.time.LocalDateTime;

public record FinancialYearRow(long id, long organizationId, String fyCode, String label, LocalDate startDate, LocalDate endDate,
        String status, LocalDateTime closedAt, String closedBy, int version) {
}
