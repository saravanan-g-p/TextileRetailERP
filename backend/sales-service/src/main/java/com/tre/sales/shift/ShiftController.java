package com.tre.sales.shift;

import com.tre.commons.error.BusinessException;
import com.tre.sales.shift.ShiftService.CashMovement;
import com.tre.sales.shift.ShiftService.CashMovementRequest;
import com.tre.sales.shift.ShiftService.CloseRequest;
import com.tre.sales.shift.ShiftService.OpenRequest;
import com.tre.sales.shift.ShiftService.Shift;
import com.tre.sales.shift.ShiftService.ShiftSummary;
import com.tre.sales.terminal.TerminalService;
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
@RequestMapping("/v1/shifts")
class ShiftController {

    private static final String VIEW = "hasAnyAuthority('POS_BILL','POS_SHIFT_MANAGE','REPORT_BRANCH')";

    private final ShiftService shifts;
    private final TerminalService terminals;

    ShiftController(ShiftService shifts, TerminalService terminals) {
        this.shifts = shifts;
        this.terminals = terminals;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('POS_SHIFT_MANAGE')")
    ShiftSummary open(@Valid @RequestBody OpenRequest request) {
        return shifts.open(request);
    }

    @GetMapping("/current")
    @PreAuthorize(VIEW)
    ShiftSummary current(@RequestParam long terminalId) {
        terminals.requireActive(terminalId);
        Shift s = shifts.currentOnTerminal(terminalId).orElseThrow(() ->
                BusinessException.notFound("SAL-404-NO-OPEN-SHIFT", "No shift is open on this terminal."));
        return shifts.summary(s.id());
    }

    @GetMapping
    @PreAuthorize(VIEW)
    List<Shift> search(@RequestParam(required = false) Long locationId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) String status) {
        return shifts.search(locationId, date, status);
    }

    @GetMapping("/{id}")
    @PreAuthorize(VIEW)
    ShiftSummary get(@PathVariable long id) {
        return shifts.summary(id);
    }

    @PostMapping("/{id}/cash-movements")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('POS_SHIFT_MANAGE')")
    CashMovement cashMovement(@PathVariable long id, @Valid @RequestBody CashMovementRequest request) {
        return shifts.addCashMovement(id, request);
    }

    @PostMapping("/{id}/close")
    @PreAuthorize("hasAuthority('POS_SHIFT_MANAGE')")
    ShiftSummary close(@PathVariable long id, @Valid @RequestBody CloseRequest request) {
        return shifts.close(id, request);
    }
}
