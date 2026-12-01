package com.tre.inventory.transfer;

import com.tre.commons.api.PageResponse;
import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.numbering.DocumentNumberAllocator;
import com.tre.commons.reference.RefLocation;
import com.tre.commons.reference.ReferenceData;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.time.BusinessClock;
import com.tre.inventory.InventoryErrors;
import com.tre.inventory.transfer.TransferDtos.ApprovalLine;
import com.tre.inventory.transfer.TransferDtos.ApproveRequest;
import com.tre.inventory.transfer.TransferDtos.CreateRequest;
import com.tre.inventory.transfer.TransferDtos.RequestLineInput;
import com.tre.inventory.transfer.TransferDtos.TransferRequest;
import com.tre.inventory.transfer.TransferDtos.TransferRequestDetail;
import com.tre.inventory.transfer.TransferDtos.TransferRequestLine;
import com.tre.inventory.variant.VariantRef;
import com.tre.inventory.variant.Variants;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Branch stock requests. A request is raised SUBMITTED (no draft step in R1), and the supplying location approves
 * quantities line by line; approval creates the transfer order. Maker-checker: the requester cannot approve.
 */
@Service
class TransferRequestService {

    private final JdbcClient jdbc;
    private final Variants variants;
    private final ReferenceData reference;
    private final DocumentNumberAllocator numbers;
    private final AuditWriter audit;
    private final BusinessClock clock;
    private final TransferOrderService orders;

    TransferRequestService(JdbcClient jdbc, Variants variants, ReferenceData reference, DocumentNumberAllocator numbers, AuditWriter audit,
            BusinessClock clock, TransferOrderService orders) {
        this.jdbc = jdbc;
        this.variants = variants;
        this.reference = reference;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
        this.orders = orders;
    }

    @Transactional
    public TransferRequestDetail create(CreateRequest req) {
        CurrentUser.requireLocation(req.requestingLocationId());
        RefLocation requesting = reference.requireActiveLocation(req.requestingLocationId());
        long supplying = req.supplyingLocationId() != null ? req.supplyingLocationId()
                : reference.locationByType("CENTRAL_WAREHOUSE").map(RefLocation::locationId)
                        .orElseThrow(() -> BusinessException.unprocessable("INV-422-NO-CW", "No central warehouse is configured."));
        if (supplying == req.requestingLocationId()) {
            throw BusinessException.unprocessable("INV-422-TRANSFER-SAME", "A location cannot request stock from itself.");
        }
        reference.requireActiveLocation(supplying);
        if (req.requiredByDate() != null && req.requiredByDate().isBefore(clock.businessDate())) {
            throw BusinessException.unprocessable("INV-422-DATE-PAST", "The required-by date is in the past.");
        }
        Set<Long> seen = new HashSet<>();
        for (RequestLineInput l : req.lines()) {
            VariantRef v = variants.require(l.variantId());
            if (!seen.add(l.variantId())) {
                throw BusinessException.unprocessable("INV-422-DUPLICATE-LINE", "Item " + v.skuCode() + " is listed twice.");
            }
            if (!v.active()) {
                throw BusinessException.unprocessable("INV-422-VARIANT-INACTIVE", "Item " + v.skuCode() + " is inactive.");
            }
            TransferOrderService.checkDecimals(v, l.quantity());
        }
        String fy = BusinessClock.fyCode(clock.businessDate());
        String number = numbers.next("TRANSFER_REQUEST", requesting.locationId(), requesting.code(), fy, "Q");
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO transfer_request (request_number, fy_code, requesting_location_id, supplying_location_id, required_by_date,"
                        + " status, remarks, submitted_at, created_by, updated_by) VALUES (?,?,?,?,?, 'SUBMITTED', ?, NOW(6), ?, ?)")
                .params(number, fy, req.requestingLocationId(), supplying, req.requiredByDate(), InventoryErrors.trim(req.remarks()),
                        CurrentUser.id(), CurrentUser.id())
                .update(keys, "id");
        long id = keys.getKey().longValue();
        int no = 0;
        for (RequestLineInput l : req.lines()) {
            jdbc.sql("INSERT INTO transfer_request_line (transfer_request_id, line_no, variant_id, requested_qty, remarks) VALUES (?,?,?,?,?)")
                    .params(id, ++no, l.variantId(), l.quantity(), InventoryErrors.trim(l.remarks())).update();
        }
        audit.record("TRANSFER_REQUESTED", "TRANSFER_REQUEST", id, req.requestingLocationId());
        return detail(id);
    }

    @Transactional
    public TransferRequestDetail approve(long id, ApproveRequest req) {
        TransferRequest r = lock(id);
        TransferOrderService.requireApprover(r.supplyingLocationId());
        check(r, req.version(), "SUBMITTED");
        CurrentUser.requireDifferentFrom(r.createdBy(), "INV-403-SOD", "You raised this request; another person must approve it.");
        Map<Long, TransferRequestLine> lines = new HashMap<>();
        for (TransferRequestLine l : lines(id)) {
            lines.put(l.id(), l);
        }
        Map<Long, BigDecimal> approved = new HashMap<>();
        for (ApprovalLine a : req.lines()) {
            TransferRequestLine l = lines.get(a.lineId());
            if (l == null) {
                throw BusinessException.unprocessable("INV-422-TRANSFER-LINE", "Line " + a.lineId() + " is not on this request.");
            }
            if (a.approvedQty().compareTo(l.requestedQty()) > 0) {
                throw BusinessException.unprocessable("INV-422-APPROVE-OVER", "Line " + l.lineNo() + ": approved quantity exceeds the "
                        + l.requestedQty().stripTrailingZeros().toPlainString() + " requested.");
            }
            approved.put(l.id(), a.approvedQty());
        }
        if (approved.size() != lines.size()) {
            throw BusinessException.unprocessable("INV-422-APPROVE-INCOMPLETE", "Give an approved quantity (0 to refuse) for every line.");
        }
        Map<Long, BigDecimal> orderLines = new LinkedHashMap<>();
        boolean full = true;
        for (TransferRequestLine l : lines(id)) {
            BigDecimal q = approved.get(l.id());
            jdbc.sql("UPDATE transfer_request_line SET approved_qty=? WHERE id=?").params(q, l.id()).update();
            if (q.signum() > 0) {
                orderLines.put(l.variantId(), q);
            }
            full &= q.compareTo(l.requestedQty()) == 0;
        }
        if (orderLines.isEmpty()) {
            throw BusinessException.unprocessable("INV-422-APPROVE-NOTHING", "Nothing was approved. Reject the request instead, with a reason.");
        }
        long orderId = orders.createOrder(r.supplyingLocationId(), r.requestingLocationId(), id, orderLines, req.expectedArrivalDate());
        jdbc.sql("UPDATE transfer_request SET status=?, decided_by=?, decided_at=NOW(6), updated_by=?, version=version+1 WHERE id=?")
                .params(full ? "APPROVED" : "PARTIALLY_APPROVED", CurrentUser.id(), CurrentUser.id(), id).update();
        audit.record("TRANSFER_REQUEST_APPROVED", "TRANSFER_REQUEST", id, r.supplyingLocationId(), null, "Transfer order " + orderId, null);
        return detail(id);
    }

    @Transactional
    public TransferRequestDetail reject(long id, int version, String reason) {
        TransferRequest r = lock(id);
        TransferOrderService.requireApprover(r.supplyingLocationId());
        check(r, version, "SUBMITTED");
        CurrentUser.requireDifferentFrom(r.createdBy(), "INV-403-SOD", "You raised this request; another person must decide it.");
        jdbc.sql("UPDATE transfer_request SET status='REJECTED', decided_by=?, decided_at=NOW(6), reject_reason=?, updated_by=?, version=version+1 WHERE id=?")
                .params(CurrentUser.id(), reason.strip(), CurrentUser.id(), id).update();
        audit.record("TRANSFER_REQUEST_REJECTED", "TRANSFER_REQUEST", id, r.supplyingLocationId(), null, reason, null);
        return detail(id);
    }

    @Transactional
    public TransferRequestDetail cancel(long id, int version) {
        TransferRequest r = lock(id);
        CurrentUser.requireLocation(r.requestingLocationId());
        if (!CurrentUser.has("TRANSFER_REQUEST")) {
            throw BusinessException.forbidden("GEN-403-PERMISSION", "You need TRANSFER_REQUEST to cancel a request.");
        }
        check(r, version, "SUBMITTED");
        jdbc.sql("UPDATE transfer_request SET status='CANCELLED', updated_by=?, version=version+1 WHERE id=?").params(CurrentUser.id(), id).update();
        audit.record("TRANSFER_REQUEST_CANCELLED", "TRANSFER_REQUEST", id, r.requestingLocationId());
        return detail(id);
    }

    private static void check(TransferRequest r, int version, String status) {
        if (r.version() != version) {
            throw InventoryErrors.stale("Request " + r.requestNumber());
        }
        if (!status.equals(r.status())) {
            throw BusinessException.conflict("INV-409-REQUEST-STATUS", "Request " + r.requestNumber() + " is " + r.status() + ".");
        }
    }

    private TransferRequest lock(long id) {
        return jdbc.sql("SELECT " + TransferRequest.COLUMNS + " FROM transfer_request WHERE id=? FOR UPDATE").param(id)
                .query(TransferRequest.class).optional()
                .orElseThrow(() -> BusinessException.notFound("INV-404-REQUEST", "Transfer request " + id + " was not found."));
    }

    private List<TransferRequestLine> lines(long id) {
        return jdbc.sql("SELECT l.id, l.line_no, l.variant_id, v.sku_code, l.requested_qty, l.approved_qty, l.remarks FROM transfer_request_line l"
                + " JOIN ref_variant v ON v.variant_id = l.variant_id WHERE l.transfer_request_id=? ORDER BY l.line_no")
                .param(id).query(TransferRequestLine.class).list();
    }

    TransferRequestDetail detail(long id) {
        TransferRequest r = jdbc.sql("SELECT " + TransferRequest.COLUMNS + " FROM transfer_request WHERE id=?").param(id)
                .query(TransferRequest.class).optional()
                .orElseThrow(() -> BusinessException.notFound("INV-404-REQUEST", "Transfer request " + id + " was not found."));
        if (!CurrentUser.canAccessLocation(r.requestingLocationId()) && !CurrentUser.canAccessLocation(r.supplyingLocationId())) {
            throw BusinessException.forbidden("SEC-403-LOCATION", "You do not have access to this request.");
        }
        Long orderId = jdbc.sql("SELECT MAX(id) FROM transfer_order WHERE transfer_request_id=?").param(id).query(Long.class).optional()
                .orElse(null);
        return new TransferRequestDetail(r, lines(id), orderId);
    }

    PageResponse<TransferRequest> search(Long requestingLocationId, Long supplyingLocationId, String status, int page, int size) {
        int s = Math.min(Math.max(size, 1), 200);
        int p = Math.max(page, 0);
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        Map<String, Object> params = new HashMap<>();
        if (requestingLocationId != null) {
            where.append(" AND requesting_location_id = :rq");
            params.put("rq", requestingLocationId);
        }
        if (supplyingLocationId != null) {
            where.append(" AND supplying_location_id = :sp");
            params.put("sp", supplyingLocationId);
        }
        if (status != null) {
            where.append(" AND status = :st");
            params.put("st", status);
        }
        Collection<Long> scope = CurrentUser.locationFilter();
        if (scope != null) {
            if (scope.isEmpty()) {
                return PageResponse.of(List.of(), p, s, 0);
            }
            where.append(" AND (requesting_location_id IN (:scope) OR supplying_location_id IN (:scope))");
            params.put("scope", scope);
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM transfer_request" + where).params(params).query(Long.class).single();
        List<TransferRequest> rows = jdbc.sql("SELECT " + TransferRequest.COLUMNS + " FROM transfer_request" + where
                + " ORDER BY id DESC LIMIT :lim OFFSET :off").params(params).param("lim", s).param("off", p * s).query(TransferRequest.class).list();
        return PageResponse.of(rows, p, s, total);
    }
}
