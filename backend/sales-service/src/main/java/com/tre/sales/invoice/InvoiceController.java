package com.tre.sales.invoice;

import com.tre.commons.api.PageResponse;
import com.tre.commons.idempotency.IdempotencyService;
import com.tre.sales.invoice.InvoiceDtos.Invoice;
import com.tre.sales.invoice.InvoiceDtos.InvoiceDetail;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.Map;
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
@RequestMapping("/v1/invoices")
class InvoiceController {

    private static final String VIEW = "hasAnyAuthority('POS_BILL','POS_RETURN','REPORT_BRANCH','REPORT_ORG')";

    private final InvoiceService invoices;
    private final InvoiceVoidService voids;
    private final IdempotencyService idempotency;

    InvoiceController(InvoiceService invoices, InvoiceVoidService voids, IdempotencyService idempotency) {
        this.invoices = invoices;
        this.voids = voids;
        this.idempotency = idempotency;
    }

    /** Same-day void with a supervisor's INVOICE_VOID approval; requires an Idempotency-Key. */
    @PostMapping("/{id}/void")
    @PreAuthorize("hasAuthority('POS_BILL')")
    ResponseEntity<InvoiceDetail> voidInvoice(@PathVariable long id,
            @RequestHeader(value = IdempotencyService.HEADER,
                    required = false) String key,
            @Valid @RequestBody InvoiceVoidService.VoidRequest request) {
        return idempotency.execute(key, "sales.invoice.void", Map.of("invoice", id, "request", request),
                HttpStatus.OK, InvoiceDetail.class, () -> voids.voidInvoice(id, request));
    }

    @GetMapping
    @PreAuthorize(VIEW)
    PageResponse<Invoice> search(@RequestParam(required = false) Long locationId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Long shiftId, @RequestParam(required = false) String stockStatus,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return invoices.search(locationId, from, to, shiftId, stockStatus, page, size);
    }

    @GetMapping("/{id}")
    @PreAuthorize(VIEW)
    InvoiceDetail detail(@PathVariable long id) {
        return invoices.detail(id);
    }

    @GetMapping("/by-number")
    @PreAuthorize(VIEW)
    InvoiceDetail byNumber(@RequestParam String number) {
        return invoices.byNumber(number);
    }
}
