package com.tre.purchase.order;

import com.tre.commons.api.PageResponse;
import com.tre.purchase.order.OrderDtos.CancelRequest;
import com.tre.purchase.order.OrderDtos.DecisionRequest;
import com.tre.purchase.order.OrderDtos.InboxItem;
import com.tre.purchase.order.OrderDtos.OrderDetail;
import com.tre.purchase.order.OrderDtos.OrderRequest;
import com.tre.purchase.order.OrderDtos.PurchaseOrder;
import com.tre.purchase.order.OrderDtos.RejectRequest;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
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
@RequestMapping("/v1/purchase-orders")
class OrderController {

    private static final String VIEW = "hasAnyAuthority('PURCHASE_PO_CREATE','PURCHASE_PO_APPROVE','PURCHASE_PO_CANCEL','PURCHASE_GRN_POST')";

    private final OrderService orders;

    OrderController(OrderService orders) {
        this.orders = orders;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    PageResponse<PurchaseOrder> search(@RequestParam(required = false) Long vendorId, @RequestParam(required = false) String status,
            @RequestParam(required = false) Long shipToLocationId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return orders.search(vendorId, status, shipToLocationId, from, to, page, size);
    }

    @GetMapping("/{id}")
    @PreAuthorize(VIEW)
    OrderDetail detail(@PathVariable long id) {
        return orders.detail(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PURCHASE_PO_CREATE')")
    OrderDetail create(@Valid @RequestBody OrderRequest request) {
        return orders.create(request);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('PURCHASE_PO_CREATE')")
    OrderDetail update(@PathVariable long id, @Valid @RequestBody OrderRequest request) {
        return orders.update(id, request);
    }

    @PostMapping("/{id}/submit")
    @PreAuthorize("hasAuthority('PURCHASE_PO_CREATE')")
    OrderDetail submit(@PathVariable long id, @Valid @RequestBody DecisionRequest request) {
        return orders.submit(id, request);
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize("hasAuthority('PURCHASE_PO_APPROVE')")
    OrderDetail approve(@PathVariable long id, @Valid @RequestBody DecisionRequest request) {
        return orders.approve(id, request);
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize("hasAuthority('PURCHASE_PO_APPROVE')")
    OrderDetail reject(@PathVariable long id, @Valid @RequestBody RejectRequest request) {
        return orders.reject(id, request);
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAnyAuthority('PURCHASE_PO_CREATE','PURCHASE_PO_CANCEL')")
    OrderDetail cancel(@PathVariable long id, @Valid @RequestBody CancelRequest request) {
        return orders.cancel(id, request);
    }

    @PostMapping("/{id}/short-close")
    @PreAuthorize("hasAuthority('PURCHASE_PO_CANCEL')")
    OrderDetail shortClose(@PathVariable long id, @Valid @RequestBody CancelRequest request) {
        return orders.shortClose(id, request);
    }

    @GetMapping("/approvals/inbox")
    @PreAuthorize("hasAnyAuthority('PURCHASE_PO_CREATE','PURCHASE_PO_APPROVE')")
    List<InboxItem> inbox() {
        return orders.inbox();
    }
}
