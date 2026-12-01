package com.tre.sales.returns;

import com.tre.commons.api.PageResponse;
import com.tre.commons.idempotency.IdempotencyService;
import com.tre.sales.returns.ReturnDtos.ReturnDetail;
import com.tre.sales.returns.ReturnDtos.ReturnQuote;
import com.tre.sales.returns.ReturnDtos.ReturnRequest;
import com.tre.sales.returns.ReturnDtos.ReturnableInvoice;
import com.tre.sales.returns.ReturnDtos.SalesReturn;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.Map;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Customer returns (POS_RETURN). Posting requires an Idempotency-Key: a retried request returns the first return. */
@RestController
@RequestMapping("/v1/returns")
@Validated
@PreAuthorize("hasAuthority('POS_RETURN')")
class ReturnController {

    private final ReturnService returns;
    private final IdempotencyService idempotency;

    ReturnController(ReturnService returns, IdempotencyService idempotency) {
        this.returns = returns;
        this.idempotency = idempotency;
    }

    @GetMapping("/returnable")
    ReturnableInvoice returnable(@RequestParam String invoiceNumber) {
        return returns.returnable(invoiceNumber);
    }

    @PostMapping("/quote")
    ReturnQuote quote(@Valid @RequestBody ReturnRequest request) {
        return returns.quote(request);
    }

    @PostMapping
    ResponseEntity<ReturnDetail> post(@RequestHeader(value = IdempotencyService.HEADER, required = false) String key,
            @Valid @RequestBody ReturnRequest request) {
        return idempotency.execute(key, "sales.return.post", Map.of("request", request), HttpStatus.CREATED, ReturnDetail.class,
                () -> returns.post(request));
    }

    @GetMapping("/{id}")
    ReturnDetail get(@PathVariable long id) {
        return returns.detail(id);
    }

    @GetMapping
    PageResponse<SalesReturn> search(@RequestParam(required = false) Long locationId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Long invoiceId,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return returns.search(locationId, from, to, invoiceId, page, size);
    }
}
