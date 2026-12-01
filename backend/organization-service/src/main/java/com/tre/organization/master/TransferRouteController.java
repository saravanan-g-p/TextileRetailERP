package com.tre.organization.master;

import com.tre.organization.master.MasterDtos.UpsertTransferRouteRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/transfer-routes")
class TransferRouteController {

    private final TransferRouteService service;

    TransferRouteController(TransferRouteService service) {
        this.service = service;
    }

    @GetMapping
    List<TransferRoute> list() {
        return service.list();
    }

    /** Effective rule for one pair: explicit route row, else the BR-TRF-01 policy. Used by inventory-service. */
    @GetMapping("/check")
    TransferRoute check(@RequestParam long fromLocationId, @RequestParam long toLocationId) {
        return service.check(fromLocationId, toLocationId);
    }

    @PutMapping
    @PreAuthorize("hasAuthority('ADMIN_SETTINGS_MANAGE')")
    TransferRoute upsert(@Valid @RequestBody UpsertTransferRouteRequest request) {
        return service.upsert(request);
    }
}
