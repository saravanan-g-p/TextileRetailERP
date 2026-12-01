package com.tre.organization.calendar;

import java.time.LocalDate;
import java.time.LocalDateTime;

public record PeriodRow(long id, long financialYearId, int periodNo, LocalDate startDate, LocalDate endDate, String status,
        LocalDateTime closedAt, String closedBy, int version) {
}
