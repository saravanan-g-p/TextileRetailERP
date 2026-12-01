package com.tre.inventory.transfer;

import com.tre.commons.api.PageResponse;
import com.tre.commons.idempotency.IdempotencyService;
import com.tre.inventory.transfer.TransferDtos.ApproveRequest;
import com.tre.inventory.transfer.TransferDtos.CancelRequest;
import com.tre.inventory.transfer.TransferDtos.CreateOrder;
import com.tre.inventory.transfer.TransferDtos.CreateRequest;
import com.tre.inventory.transfer.TransferDtos.Discrepancy;
import com.tre.inventory.transfer.TransferDtos.Dispatch;
import com.tre.inventory.transfer.TransferDtos.DispatchDetail;
import com.tre.inventory.transfer.TransferDtos.DispatchRequest;
import com.tre.inventory.transfer.TransferDtos.ReceiveRequest;
import com.tre.inventory.transfer.TransferDtos.RejectRequest;
import com.tre.inventory.transfer.TransferDtos.ResolveRequest;
import com.tre.inventory.transfer.TransferDtos.TransferOrder;
import com.tre.inventory.transfer.TransferDtos.TransferOrderDetail;
import com.tre.inventory.transfer.TransferDtos.TransferRequest;
import com.tre.inventory.transfer.TransferDtos.TransferRequestDetail;
import com.tre.inventory.transfer.TransferDtos.VersionInput;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TransferController {

    private static final String VIEW = "hasAnyAuthority('INVENTORY_VIEW','TRANSFER_REQUEST','TRANSFER_APPROVE','TRANSFER_DISPATCH',"
            + "'TRANSFER_RECEIVE','TRANSFER_DISCREPANCY_RESOLVE')";
    private final TransferRequestService requests;
    private final TransferOrderService orders;
    private final TransferReceiptService receipts;
    private final IdempotencyService idempotency;

    TransferController(TransferRequestService requests, TransferOrderService orders, TransferReceiptService receipts,
            IdempotencyService idempotency) {
        this.requests = requests;
        this.orders = orders;
        this.receipts = receipts;
        this.idempotency = idempotency;
    }

    // requests
    @GetMapping("/v1/transfer-requests")
    @PreAuthorize(VIEW)
    PageResponse<TransferRequest> requests(@RequestParam(required = false) Long requestingLocationId,
            @RequestParam(required = false) Long supplyingLocationId, @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return requests.search(requestingLocationId, supplyingLocationId, status, page, size);
    }

    @GetMapping("/v1/transfer-requests/{id}")
    @PreAuthorize(VIEW)
    TransferRequestDetail request(@PathVariable long id) {
        return requests.detail(id);
    }

    @PostMapping("/v1/transfer-requests")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('TRANSFER_REQUEST')")
    TransferRequestDetail createRequest(@Valid @RequestBody CreateRequest request) {
        return requests.create(request);
    }

    @PostMapping("/v1/transfer-requests/{id}/approve")
    @PreAuthorize("hasAuthority('TRANSFER_APPROVE')")
    TransferRequestDetail approve(@PathVariable long id, @Valid @RequestBody ApproveRequest request) {
        return requests.approve(id, request);
    }

    @PostMapping("/v1/transfer-requests/{id}/reject")
    @PreAuthorize("hasAuthority('TRANSFER_APPROVE')")
    TransferRequestDetail reject(@PathVariable long id, @Valid @RequestBody RejectRequest request) {
        return requests.reject(id, request.version(), request.reason());
    }

    @PostMapping("/v1/transfer-requests/{id}/cancel")
    @PreAuthorize("hasAuthority('TRANSFER_REQUEST')")
    TransferRequestDetail cancelRequest(@PathVariable long id, @Valid @RequestBody VersionInput request) {
        return requests.cancel(id, request.version());
    }

    // orders
    @GetMapping("/v1/transfer-orders")
    @PreAuthorize(VIEW)
    PageResponse<TransferOrder> orders(@RequestParam(required = false) Long fromLocationId, @RequestParam(required = false) Long toLocationId,
            @RequestParam(required = false) String status, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return orders.search(fromLocationId, toLocationId, status, page, size);
    }

    @GetMapping("/v1/transfer-orders/overdue")
    @PreAuthorize(VIEW)
    List<TransferOrder> overdue() {
        return orders.overdue();
    }

    @GetMapping("/v1/transfer-orders/{id}")
    @PreAuthorize(VIEW)
    TransferOrderDetail order(@PathVariable long id) {
        return orders.detail(id);
    }

    @PostMapping("/v1/transfer-orders")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('TRANSFER_APPROVE')")
    TransferOrderDetail createOrder(@Valid @RequestBody CreateOrder request) {
        return orders.create(request);
    }

    @PostMapping("/v1/transfer-orders/{id}/cancel")
    @PreAuthorize("hasAuthority('TRANSFER_APPROVE')")
    TransferOrderDetail cancel(@PathVariable long id, @Valid @RequestBody CancelRequest request) {
        return orders.cancel(id, request.version(), request.reasonCode());
    }

    @PostMapping("/v1/transfer-orders/{id}/short-close")
    @PreAuthorize("hasAuthority('TRANSFER_APPROVE')")
    TransferOrderDetail shortClose(@PathVariable long id, @Valid @RequestBody CancelRequest request) {
        return orders.shortClose(id, request.version(), request.reasonCode());
    }

    /** Creates the delivery challan; safe to retry with the same Idempotency-Key. */
    @PostMapping("/v1/transfer-orders/{id}/dispatch")
    @PreAuthorize("hasAuthority('TRANSFER_DISPATCH')")
    ResponseEntity<Dispatch> dispatch(@RequestHeader(IdempotencyService.HEADER) String key, @PathVariable long id,
            @Valid @RequestBody DispatchRequest request) {
        return idempotency.execute(key, "transfer.dispatch." + id, request, HttpStatus.CREATED, Dispatch.class, () -> orders.dispatch(id, request));
    }

    // dispatches and receipts
    @GetMapping("/v1/transfer-dispatches/{id}")
    @PreAuthorize(VIEW)
    DispatchDetail dispatchDetail(@PathVariable long id) {
        return receipts.dispatchDetail(id);
    }

    @PostMapping("/v1/transfer-dispatches/{id}/receive")
    @PreAuthorize("hasAuthority('TRANSFER_RECEIVE')")
    ResponseEntity<DispatchDetail> receive(@RequestHeader(IdempotencyService.HEADER) String key, @PathVariable long id,
            @Valid @RequestBody ReceiveRequest request) {
        return idempotency.execute(key, "transfer.receive." + id, request, HttpStatus.CREATED, DispatchDetail.class,
                () -> receipts.receive(id, request));
    }

    @GetMapping("/v1/transfer-discrepancies")
    @PreAuthorize(VIEW)
    List<Discrepancy> discrepancies(@RequestParam(required = false) String status, @RequestParam(required = false) Long locationId) {
        return receipts.discrepancies(status, locationId);
    }

    @PostMapping("/v1/transfer-discrepancies/{id}/resolve")
    @PreAuthorize("hasAuthority('TRANSFER_DISCREPANCY_RESOLVE')")
    Discrepancy resolve(@PathVariable long id, @Valid @RequestBody ResolveRequest request) {
        return receipts.resolve(id, request);
    }
}
