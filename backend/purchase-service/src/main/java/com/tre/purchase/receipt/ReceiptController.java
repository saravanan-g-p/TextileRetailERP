package com.tre.purchase.receipt;

import com.tre.commons.api.PageResponse;
import com.tre.commons.idempotency.IdempotencyService;
import com.tre.purchase.receipt.ReceiptDtos.Grn;
import com.tre.purchase.receipt.ReceiptDtos.GrnDetail;
import com.tre.purchase.receipt.ReceiptDtos.GrnRequest;
import com.tre.purchase.receipt.ReceiptDtos.QcRequest;
import com.tre.purchase.receipt.ReceiptDtos.QcResult;
import jakarta.validation.Valid;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/grns")
class ReceiptController {

    private static final String VIEW = "hasAnyAuthority('PURCHASE_GRN_POST','PURCHASE_QC_POST','PURCHASE_PO_CREATE','PURCHASE_INVOICE_POST')";

    private final GrnService grns;
    private final QcService qc;
    private final IdempotencyService idempotency;

    ReceiptController(GrnService grns, QcService qc, IdempotencyService idempotency) {
        this.grns = grns;
        this.qc = qc;
        this.idempotency = idempotency;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    PageResponse<Grn> search(@RequestParam(required = false) Long locationId, @RequestParam(required = false) Long purchaseOrderId,
            @RequestParam(required = false) String stockStatus, @RequestParam(required = false) String qcStatus,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return grns.search(locationId, purchaseOrderId, stockStatus, qcStatus, from, to, page, size);
    }

    @GetMapping("/{id}")
    @PreAuthorize(VIEW)
    GrnDetail detail(@PathVariable long id) {
        return grns.detail(id);
    }

    /** Posting is safe to retry with the same Idempotency-Key (a lost response never creates a second receipt). */
    @PostMapping
    @PreAuthorize("hasAuthority('PURCHASE_GRN_POST')")
    ResponseEntity<GrnDetail> post(@RequestHeader(IdempotencyService.HEADER) String key, @Valid @RequestBody GrnRequest request) {
        return idempotency.execute(key, "grn.post", request, HttpStatus.CREATED, GrnDetail.class, () -> grns.post(request));
    }

    @PostMapping("/{id}/resend-to-inventory")
    @PreAuthorize("hasAuthority('PURCHASE_GRN_POST')")
    GrnDetail resend(@PathVariable long id) {
        return grns.resendToInventory(id);
    }

    @PostMapping("/{id}/qc")
    @PreAuthorize("hasAuthority('PURCHASE_QC_POST')")
    ResponseEntity<QcResult> qc(@RequestHeader(IdempotencyService.HEADER) String key, @PathVariable long id,
            @Valid @RequestBody QcRequest request) {
        return idempotency.execute(key, "grn.qc." + id, request, HttpStatus.CREATED, QcResult.class, () -> qc.post(id, request));
    }
}
