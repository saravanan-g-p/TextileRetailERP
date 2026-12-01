package com.tre.organization.calendar;

import com.tre.organization.calendar.CalendarDtos.CreateFinancialYearRequest;
import com.tre.organization.calendar.CalendarDtos.FinancialYearResponse;
import com.tre.organization.calendar.CalendarDtos.PeriodActionRequest;
import com.tre.organization.calendar.CalendarDtos.PeriodStatusResponse;
import com.tre.organization.calendar.CalendarDtos.ReopenRequest;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1")
class CalendarController {

    private final CalendarService service;

    CalendarController(CalendarService service) {
        this.service = service;
    }

    @GetMapping("/financial-years")
    List<FinancialYearResponse> list() {
        return service.list();
    }

    @GetMapping("/financial-years/{id}")
    FinancialYearResponse get(@PathVariable long id) {
        return service.get(id);
    }

    @PostMapping("/financial-years")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('ADMIN_PERIOD_CLOSE')")
    FinancialYearResponse create(@Valid @RequestBody CreateFinancialYearRequest request) {
        return service.create(request.startYear());
    }

    @PostMapping("/financial-years/{id}/close")
    @PreAuthorize("hasAuthority('ADMIN_PERIOD_CLOSE')")
    FinancialYearResponse closeYear(@PathVariable long id, @Valid @RequestBody PeriodActionRequest request) {
        return service.closeYear(id, request.version(), request.reason());
    }

    @PostMapping("/financial-years/{id}/periods/{periodNo}/close")
    @PreAuthorize("hasAuthority('ADMIN_PERIOD_CLOSE')")
    FinancialYearResponse closePeriod(@PathVariable long id, @PathVariable int periodNo,
            @Valid @RequestBody PeriodActionRequest request) {
        return service.closePeriod(id, periodNo, request.version(), request.reason());
    }

    @PostMapping("/financial-years/{id}/periods/{periodNo}/reopen")
    @PreAuthorize("hasAuthority('ADMIN_PERIOD_CLOSE')")
    FinancialYearResponse reopenPeriod(@PathVariable long id, @PathVariable int periodNo, @Valid @RequestBody ReopenRequest request) {
        return service.reopenPeriod(id, periodNo, request.version(), request.reason());
    }

    /** Used by posting services and screens: is the given business date open for postings? */
    @GetMapping("/periods/status")
    PeriodStatusResponse status(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return service.statusOn(date);
    }
}
