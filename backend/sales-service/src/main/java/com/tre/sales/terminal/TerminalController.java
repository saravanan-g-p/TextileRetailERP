package com.tre.sales.terminal;

import com.tre.sales.terminal.TerminalService.Terminal;
import com.tre.sales.terminal.TerminalService.TerminalRequest;
import com.tre.sales.terminal.TerminalService.TerminalUpdate;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/terminals")
class TerminalController {

    private final TerminalService terminals;

    TerminalController(TerminalService terminals) {
        this.terminals = terminals;
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('POS_BILL','POS_SHIFT_MANAGE','ADMIN_LOCATION_MANAGE')")
    List<Terminal> list(@RequestParam(required = false) Long locationId) {
        return terminals.list(locationId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('ADMIN_LOCATION_MANAGE')")
    Terminal create(@Valid @RequestBody TerminalRequest request) {
        return terminals.create(request);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('ADMIN_LOCATION_MANAGE')")
    Terminal update(@PathVariable long id, @Valid @RequestBody TerminalUpdate request) {
        return terminals.update(id, request);
    }
}
