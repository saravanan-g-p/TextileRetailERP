package com.tre.inventory.adjustment;

import com.tre.commons.api.PageResponse;
import com.tre.inventory.adjustment.AdjustmentDtos.Adjustment;
import com.tre.inventory.adjustment.AdjustmentDtos.AdjustmentDetail;
import com.tre.inventory.adjustment.AdjustmentDtos.CreateAdjustment;
import com.tre.inventory.adjustment.AdjustmentDtos.DecisionRequest;
import jakarta.validation.Valid;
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
@RequestMapping("/v1/adjustments")
class AdjustmentController {

    private static final String VIEW = "hasAnyAuthority('INVENTORY_VIEW','INVENTORY_ADJUST_REQUEST','INVENTORY_ADJUST_APPROVE')";
    private final AdjustmentService adjustments;

    AdjustmentController(AdjustmentService adjustments) {
        this.adjustments = adjustments;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    PageResponse<Adjustment> search(@RequestParam(required = false) Long locationId, @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return adjustments.search(locationId, status, page, size);
    }

    @GetMapping("/{id}")
    @PreAuthorize(VIEW)
    AdjustmentDetail detail(@PathVariable long id) {
        return adjustments.detail(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('INVENTORY_ADJUST_REQUEST')")
    AdjustmentDetail create(@Valid @RequestBody CreateAdjustment request) {
        return adjustments.create(request);
    }

    /** Approval posts the stock movements in the same transaction. */
    @PostMapping("/{id}/approve")
    @PreAuthorize("hasAuthority('INVENTORY_ADJUST_APPROVE')")
    AdjustmentDetail approve(@PathVariable long id, @Valid @RequestBody DecisionRequest request) {
        return adjustments.approve(id, request.version());
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize("hasAuthority('INVENTORY_ADJUST_APPROVE')")
    AdjustmentDetail reject(@PathVariable long id, @Valid @RequestBody DecisionRequest request) {
        return adjustments.reject(id, request.version(), request.comment());
    }
}
