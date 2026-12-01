package com.tre.organization.calendar;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;

public final class CalendarDtos {

    private CalendarDtos() {
    }

    public record FinancialYearResponse(FinancialYearRow year, List<PeriodRow> periods) {
    }

    /** startYear 2026 creates FY 2026-27 (1 Apr 2026 to 31 Mar 2027, BR-ORG-04). */
    public record CreateFinancialYearRequest(@NotNull @Min(2000) @Max(2099) Integer startYear) {
    }

    public record PeriodActionRequest(@Size(max = 300) String reason, @NotNull @PositiveOrZero Integer version) {
    }

    public record ReopenRequest(@NotBlank @Size(max = 300) String reason, @NotNull @PositiveOrZero Integer version) {
    }

    public record PeriodStatusResponse(LocalDate date, String fyCode, String financialYearStatus, int periodNo,
            String periodStatus, boolean open) {
    }
}
