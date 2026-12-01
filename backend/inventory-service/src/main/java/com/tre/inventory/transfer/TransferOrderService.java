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
import com.tre.inventory.event.InventoryEvents;
import com.tre.inventory.remote.OrganizationClient.TransferRoute;
import com.tre.inventory.remote.Remote;
import com.tre.inventory.stock.Movement;
import com.tre.inventory.stock.Movement.Side;
import com.tre.inventory.stock.Movement.Source;
import com.tre.inventory.stock.Roll;
import com.tre.inventory.stock.RollService;
import com.tre.inventory.stock.StockEngine;
import com.tre.inventory.stock.StockEngine.Posted;
import com.tre.inventory.stock.Zone;
import com.tre.inventory.transfer.TransferDtos.CreateOrder;
import com.tre.inventory.transfer.TransferDtos.Dispatch;
import com.tre.inventory.transfer.TransferDtos.DispatchLineInput;
import com.tre.inventory.transfer.TransferDtos.DispatchRequest;
import com.tre.inventory.transfer.TransferDtos.OrderLineInput;
import com.tre.inventory.transfer.TransferDtos.TransferOrder;
import com.tre.inventory.transfer.TransferDtos.TransferOrderDetail;
import com.tre.inventory.transfer.TransferDtos.TransferOrderLine;
import com.tre.inventory.variant.VariantRef;
import com.tre.inventory.variant.Variants;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transfer orders and dispatch (Saga C: one local transaction each). Dispatch moves stock from the source into the
 * VIRTUAL_IN_TRANSIT location; receipt (see {@link TransferReceiptService}) moves it on to the destination.
 * R1 does not reserve stock for open orders: availability is checked under lock at dispatch (DEC-T41).
 */
@Service
public class TransferOrderService {

    static final String SERVICE = "inventory-service";
    private final JdbcClient jdbc;
    private final StockEngine engine;
    private final RollService rolls;
    private final Variants variants;
    private final ReferenceData reference;
    private final DocumentNumberAllocator numbers;
    private final AuditWriter audit;
    private final InventoryEvents events;
    private final BusinessClock clock;
    private final Remote remote;

    TransferOrderService(JdbcClient jdbc, StockEngine engine, RollService rolls, Variants variants, ReferenceData reference,
            DocumentNumberAllocator numbers, AuditWriter audit, InventoryEvents events, BusinessClock clock, Remote remote) {
        this.jdbc = jdbc;
        this.engine = engine;
        this.rolls = rolls;
        this.variants = variants;
        this.reference = reference;
        this.numbers = numbers;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
        this.remote = remote;
    }

    // ---------------------------------------------------------------- create

    @Transactional
    public TransferOrderDetail create(CreateOrder req) {
        requireApprover(req.fromLocationId());
        Map<Long, BigDecimal> lines = new LinkedHashMap<>();
        for (OrderLineInput l : req.lines()) {
            lines.merge(l.variantId(), l.quantity(), BigDecimal::add);
        }
        long id = createOrder(req.fromLocationId(), req.toLocationId(), null, lines, req.expectedArrivalDate());
        return detail(id);
    }

    static void requireApprover(long fromLocationId) {
        if (!CurrentUser.has("TRANSFER_APPROVE")) {
            throw BusinessException.forbidden("GEN-403-PERMISSION", "You need TRANSFER_APPROVE to approve transfers.");
        }
        CurrentUser.requireLocation(fromLocationId);
    }

    /** Creates an APPROVED order after the route check (BR-TRF-01). The caller has checked TRANSFER_APPROVE. */
    @Transactional(propagation = Propagation.MANDATORY)
    long createOrder(long fromId, long toId, Long requestId, Map<Long, BigDecimal> lines, LocalDate expectedArrival) {
        if (fromId == toId) {
            throw BusinessException.unprocessable("INV-422-TRANSFER-SAME", "Source and destination must differ.");
        }
        RefLocation from = stockLocation(fromId);
        RefLocation to = stockLocation(toId);
        TransferRoute route = remote.route(fromId, toId);
        if (!route.allowed()) {
            throw BusinessException.unprocessable("INV-422-TRANSFER-ROUTE", "Transfers from " + from.code() + " to " + to.code()
                    + " are not allowed (BR-TRF-01). An administrator can open this route in organization settings.");
        }
        if (route.requiresHoApproval()) {
            long ho = reference.locationByType("HEAD_OFFICE").map(RefLocation::locationId)
                    .orElseThrow(() -> BusinessException.unprocessable("INV-422-NO-HO", "No head office location is configured."));
            if (!CurrentUser.canAccessLocation(ho)) {
                throw BusinessException.forbidden("INV-403-TRANSFER-HO", "The route " + from.code() + " to " + to.code()
                        + " needs head office approval (BR-TRF-01): approve it with a TRANSFER_APPROVE role at head office.");
            }
        }
        RefLocation transit = reference.locationByType("VIRTUAL_IN_TRANSIT")
                .orElseThrow(() -> BusinessException.unprocessable("INV-422-NO-TRANSIT", "No in-transit location is configured."));
        for (Long v : lines.keySet()) {
            VariantRef ref = variants.require(v);
            if (!ref.active()) {
                throw BusinessException.unprocessable("INV-422-VARIANT-INACTIVE", "Item " + ref.skuCode() + " is inactive.");
            }
            checkDecimals(ref, lines.get(v));
        }
        LocalDate today = clock.businessDate();
        LocalDate arrival = expectedArrival != null ? expectedArrival : today.plusDays(Math.max(route.expectedTransitDays(), 0));
        String number = numbers.next("TRANSFER", from.locationId(), from.code(), BusinessClock.fyCode(today), "T");
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO transfer_order (transfer_number, fy_code, transfer_request_id, from_location_id, to_location_id,"
                        + " transit_location_id, status, expected_arrival_date, approved_by, approved_at, created_by, updated_by)"
                        + " VALUES (?,?,?,?,?,?, 'APPROVED', ?, ?, NOW(6), ?, ?)")
                .params(number, BusinessClock.fyCode(today), requestId, fromId, toId, transit.locationId(), arrival, CurrentUser.id(),
                        CurrentUser.id(), CurrentUser.id())
                .update(keys, "id");
        long id = keys.getKey().longValue();
        int no = 0;
        for (Map.Entry<Long, BigDecimal> l : lines.entrySet()) {
            jdbc.sql("INSERT INTO transfer_order_line (transfer_order_id, line_no, variant_id, ordered_qty) VALUES (?,?,?,?)")
                    .params(id, ++no, l.getKey(), l.getValue()).update();
        }
        audit.record("TRANSFER_ORDER_APPROVED", "TRANSFER_ORDER", id, fromId);
        return id;
    }

    private RefLocation stockLocation(long id) {
        RefLocation loc = reference.requireActiveLocation(id);
        if (!loc.stockHolding() || loc.locationType().startsWith("VIRTUAL")) {
            throw BusinessException.unprocessable("INV-422-LOCATION-STOCK", loc.code() + " cannot send or receive transfers.");
        }
        return loc;
    }

    static void checkDecimals(VariantRef v, BigDecimal qty) {
        if (qty.stripTrailingZeros().scale() > v.uomDecimals()) {
            throw BusinessException.unprocessable("INV-422-QTY-DECIMALS", "Item " + v.skuCode() + " allows " + v.uomDecimals()
                    + " decimal places in " + v.stockUomCode() + ".");
        }
    }

    // ---------------------------------------------------------------- cancel / short-close

    @Transactional
    public TransferOrderDetail cancel(long id, int version, String reasonCode) {
        TransferOrder o = lock(id);
        requireApprover(o.fromLocationId());
        checkVersion(o, version);
        if (!"APPROVED".equals(o.status())) {
            throw BusinessException.conflict("INV-409-TRANSFER-STATUS", "Only a transfer with nothing dispatched can be cancelled; this one is "
                    + o.status() + ". Short-close the rest instead.");
        }
        jdbc.sql("UPDATE transfer_order SET status='CANCELLED', cancelled_at=NOW(6), cancel_reason_code=?, updated_by=?, version=version+1 WHERE id=?")
                .params(reasonCode, CurrentUser.id(), id).update();
        jdbc.sql("UPDATE transfer_order_line SET short_closed_qty = ordered_qty WHERE transfer_order_id=?").param(id).update();
        if (o.transferRequestId() != null) {
            jdbc.sql("UPDATE transfer_request SET status='CANCELLED', updated_by=?, version=version+1 WHERE id=?")
                    .params(CurrentUser.id(), o.transferRequestId()).update();
        }
        audit.record("TRANSFER_ORDER_CANCELLED", "TRANSFER_ORDER", id, o.fromLocationId(), reasonCode, null, null);
        return detail(id);
    }

    /** Closes what will not be sent on a partly dispatched order. */
    @Transactional
    public TransferOrderDetail shortClose(long id, int version, String reasonCode) {
        TransferOrder o = lock(id);
        requireApprover(o.fromLocationId());
        checkVersion(o, version);
        if (!"PARTIALLY_DISPATCHED".equals(o.status())) {
            throw BusinessException.conflict("INV-409-TRANSFER-STATUS", "Only a partly dispatched transfer can be short-closed; this one is "
                    + o.status() + ".");
        }
        jdbc.sql("UPDATE transfer_order_line SET short_closed_qty = ordered_qty - dispatched_qty WHERE transfer_order_id=?").param(id).update();
        audit.record("TRANSFER_ORDER_SHORT_CLOSED", "TRANSFER_ORDER", id, o.fromLocationId(), reasonCode, null, null);
        refreshStatus(id);
        return detail(id);
    }

    // ---------------------------------------------------------------- dispatch

    private record Pick(long orderLineId, VariantRef variant, Long rollId, String zone, BigDecimal qty) {
    }

    @Transactional
    public Dispatch dispatch(long orderId, DispatchRequest req) {
        if (!CurrentUser.has("TRANSFER_DISPATCH")) {
            throw BusinessException.forbidden("GEN-403-PERMISSION", "You need TRANSFER_DISPATCH to dispatch transfers.");
        }
        TransferOrder o = lock(orderId);
        CurrentUser.requireLocation(o.fromLocationId());
        checkVersion(o, req.version());
        if (!"APPROVED".equals(o.status()) && !"PARTIALLY_DISPATCHED".equals(o.status())) {
            throw BusinessException.conflict("INV-409-TRANSFER-STATUS", "Transfer " + o.transferNumber() + " is " + o.status()
                    + " and cannot be dispatched.");
        }
        Map<Long, TransferOrderLine> lines = new HashMap<>();
        for (TransferOrderLine l : lines(orderId)) {
            lines.put(l.id(), l);
        }
        List<Pick> picks = new ArrayList<>();
        Map<Long, BigDecimal> perLine = new HashMap<>();
        Set<String> seenRolls = new HashSet<>();
        for (DispatchLineInput in : req.lines()) {
            TransferOrderLine l = lines.get(in.transferOrderLineId());
            if (l == null) {
                throw BusinessException.unprocessable("INV-422-TRANSFER-LINE", "Line " + in.transferOrderLineId() + " is not on this transfer.");
            }
            VariantRef v = variants.require(l.variantId());
            if (v.rollTracked()) {
                if (in.rollBarcodes() == null || in.rollBarcodes().isEmpty() || in.quantity() != null) {
                    throw BusinessException.unprocessable("INV-422-ROLLS", l.skuCode() + " is roll fabric: scan the rolls to send (whole rolls only).");
                }
                for (String code : in.rollBarcodes()) {
                    if (!seenRolls.add(code.strip())) {
                        throw BusinessException.unprocessable("INV-422-ROLL-TWICE", "Roll " + code + " is listed twice.");
                    }
                    Roll r = rolls.requireByBarcode(code.strip());
                    if (r.variantId() != v.variantId()) {
                        throw BusinessException.unprocessable("INV-422-ROLL-ITEM", "Roll " + r.rollBarcode() + " is not item " + l.skuCode() + ".");
                    }
                    picks.add(new Pick(l.id(), v, r.id(), r.zone(), r.remainingLength()));
                    perLine.merge(l.id(), r.remainingLength(), BigDecimal::add);
                }
            } else {
                if (in.quantity() == null || (in.rollBarcodes() != null && !in.rollBarcodes().isEmpty())) {
                    throw BusinessException.unprocessable("INV-422-QTY", "Enter the quantity to send for " + l.skuCode() + ".");
                }
                checkDecimals(v, in.quantity());
                picks.add(new Pick(l.id(), v, null, Zone.SALEABLE, in.quantity()));
                perLine.merge(l.id(), in.quantity(), BigDecimal::add);
            }
        }
        for (Map.Entry<Long, BigDecimal> e : perLine.entrySet()) {
            TransferOrderLine l = lines.get(e.getKey());
            BigDecimal open = l.orderedQty().subtract(l.dispatchedQty()).subtract(l.shortClosedQty());
            if (e.getValue().compareTo(open) > 0) {
                throw BusinessException.unprocessable("INV-422-TRANSFER-OVER", "Line " + l.lineNo() + " (" + l.skuCode() + "): "
                        + e.getValue().stripTrailingZeros().toPlainString() + " exceeds the " + open.stripTrailingZeros().toPlainString()
                        + " " + l.stockUomCode() + " still to send.");
            }
        }
        // Lock order: balances (inside post), then rolls. Roll state is checked again after locking.
        Map<Long, Roll> locked = rolls.lock(picks.stream().filter(p -> p.rollId() != null).map(Pick::rollId).toList());
        for (Pick p : picks) {
            if (p.rollId() == null) {
                continue;
            }
            Roll r = locked.get(p.rollId());
            if (r.locationId() != o.fromLocationId() || !Zone.SELLABLE.contains(r.zone()) || "CLOSED".equals(r.status())) {
                throw BusinessException.conflict("INV-409-ROLL-PLACE", "Roll " + r.rollBarcode() + " is not in saleable stock at the source.");
            }
            if (r.reservedLength().signum() > 0) {
                throw BusinessException.conflict("INV-409-ROLL-RESERVED", "Roll " + r.rollBarcode() + " has a cut reserved on a bill; it cannot travel.");
            }
            if (r.remainingLength().compareTo(p.qty()) != 0 || !r.zone().equals(p.zone())) {
                throw InventoryErrors.stale("Roll " + r.rollBarcode());
            }
        }
        LocalDate today = clock.businessDate();
        RefLocation from = reference.requireActiveLocation(o.fromLocationId());
        String number = numbers.next("TRANSFER_DISPATCH", from.locationId(), from.code(), BusinessClock.fyCode(today), "D");
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO transfer_dispatch (dispatch_number, transfer_order_id, dispatched_at, dispatched_by, vehicle_no, carrier_name,"
                        + " package_count, total_value) VALUES (?,?, NOW(6), ?,?,?,?, 0)")
                .params(number, orderId, CurrentUser.id(), InventoryErrors.trim(req.vehicleNo()), InventoryErrors.trim(req.carrierName()),
                        req.packageCount())
                .update(keys, "id");
        long dispatchId = keys.getKey().longValue();
        List<Movement> moves = new ArrayList<>();
        List<Long> dispatchLineIds = new ArrayList<>();
        for (Pick p : picks) {
            GeneratedKeyHolder lk = new GeneratedKeyHolder();
            jdbc.sql("INSERT INTO transfer_dispatch_line (transfer_dispatch_id, transfer_order_line_id, variant_id, roll_id, quantity, unit_cost)"
                    + " VALUES (?,?,?,?,?,0)").params(dispatchId, p.orderLineId(), p.variant().variantId(), p.rollId(), p.qty()).update(lk, "id");
            long lineId = lk.getKey().longValue();
            dispatchLineIds.add(lineId);
            moves.add(Movement.of("TRANSFER_DISPATCH", p.variant().variantId(), p.rollId(), p.qty(), p.variant().stockUomCode(),
                    new Side(o.fromLocationId(), p.zone()), new Side(o.transitLocationId(), p.zone()), null,
                    new Source(SERVICE, "TRANSFER_DISPATCH", dispatchId, number, lineId, 0, null)));
        }
        List<Posted> posted = engine.post(moves, today);
        BigDecimal total = BigDecimal.ZERO;
        List<Map<String, Object>> eventLines = new ArrayList<>();
        for (int i = 0; i < posted.size(); i++) {
            Posted ps = posted.get(i);
            Pick p = picks.get(i);
            jdbc.sql("UPDATE transfer_dispatch_line SET unit_cost=? WHERE id=?").params(ps.unitCost(), dispatchLineIds.get(i)).update();
            if (p.rollId() != null) {
                rolls.move(p.rollId(), o.transitLocationId(), p.zone());
            }
            total = total.add(ps.value());
            Map<String, Object> l = new LinkedHashMap<>();
            l.put("dispatchLineId", dispatchLineIds.get(i));
            l.put("variantId", p.variant().variantId());
            l.put("rollId", p.rollId());
            l.put("quantity", p.qty().toPlainString());
            l.put("unitCost", ps.unitCost().toPlainString());
            eventLines.add(l);
        }
        jdbc.sql("UPDATE transfer_dispatch SET total_value=? WHERE id=?").params(total, dispatchId).update();
        for (Map.Entry<Long, BigDecimal> e : perLine.entrySet()) {
            jdbc.sql("UPDATE transfer_order_line SET dispatched_qty = dispatched_qty + ? WHERE id=?").params(e.getValue(), e.getKey()).update();
        }
        jdbc.sql("UPDATE transfer_order SET updated_by=?, version=version+1 WHERE id=?").params(CurrentUser.id(), orderId).update();
        refreshStatus(orderId);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("transferOrderId", orderId);
        payload.put("transferNumber", o.transferNumber());
        payload.put("dispatchId", dispatchId);
        payload.put("dispatchNumber", number);
        payload.put("fromLocationId", o.fromLocationId());
        payload.put("toLocationId", o.toLocationId());
        payload.put("totalValue", total.toPlainString());
        payload.put("lines", eventLines);
        events.publish(InventoryEvents.TRANSFER_DISPATCHED, "TransferOrder", orderId, payload);
        audit.record("TRANSFER_DISPATCHED", "TRANSFER_DISPATCH", dispatchId, o.fromLocationId());
        return dispatchRow(dispatchId);
    }

    // ---------------------------------------------------------------- status

    /** Derives the order status from its lines, dispatches and discrepancies. */
    @Transactional(propagation = Propagation.MANDATORY)
    void refreshStatus(long orderId) {
        TransferOrder o = jdbc.sql("SELECT " + TransferOrder.COLUMNS + " FROM transfer_order WHERE id=?").param(orderId)
                .query(TransferOrder.class).single();
        if ("CANCELLED".equals(o.status())) {
            return;
        }
        Map<String, Object> agg = jdbc.sql("SELECT COALESCE(SUM(dispatched_qty),0) AS sent, COALESCE(SUM(ordered_qty - dispatched_qty - short_closed_qty),0)"
                + " AS open_qty FROM transfer_order_line WHERE transfer_order_id=?").param(orderId).query().singleRow();
        BigDecimal sent = (BigDecimal) agg.get("sent");
        BigDecimal open = (BigDecimal) agg.get("open_qty");
        int inTransit = jdbc.sql("SELECT COUNT(*) FROM transfer_dispatch WHERE transfer_order_id=? AND status='IN_TRANSIT'").param(orderId)
                .query(Integer.class).single();
        Map<String, Object> disc = jdbc.sql("SELECT COUNT(*) AS total, COALESCE(SUM(d.status='OPEN'),0) AS open_count FROM transfer_discrepancy d"
                        + " JOIN transfer_receipt_line rl ON rl.id = d.transfer_receipt_line_id JOIN transfer_receipt r ON r.id = rl.transfer_receipt_id"
                        + " JOIN transfer_dispatch t ON t.id = r.transfer_dispatch_id WHERE t.transfer_order_id=?")
                .param(orderId).query().singleRow();
        long discTotal = ((Number) disc.get("total")).longValue();
        long discOpen = ((Number) disc.get("open_count")).longValue();
        String status;
        if (open.signum() > 0) {
            status = sent.signum() > 0 ? "PARTIALLY_DISPATCHED" : "APPROVED";
        } else if (sent.signum() == 0) {
            status = "CANCELLED";
        } else if (inTransit > 0) {
            status = "DISPATCHED";
        } else if (discTotal == 0) {
            status = "RECEIVED";
        } else if (discOpen > 0) {
            status = "RECEIVED_WITH_DISCREPANCY";
        } else {
            status = "RECONCILED";
        }
        if (!status.equals(o.status())) {
            jdbc.sql("UPDATE transfer_order SET status=?, reconciled_at = CASE WHEN ?='RECONCILED' THEN NOW(6) ELSE reconciled_at END,"
                    + " version=version+1 WHERE id=?").params(status, status, orderId).update();
            if (o.transferRequestId() != null && ("RECEIVED".equals(status) || "RECONCILED".equals(status))) {
                jdbc.sql("UPDATE transfer_request SET status='FULFILLED', version=version+1 WHERE id=? AND status IN ('APPROVED','PARTIALLY_APPROVED')")
                        .param(o.transferRequestId()).update();
            }
        }
    }

    // ---------------------------------------------------------------- reads

    TransferOrder lock(long id) {
        return jdbc.sql("SELECT " + TransferOrder.COLUMNS + " FROM transfer_order WHERE id=? FOR UPDATE").param(id).query(TransferOrder.class)
                .optional().orElseThrow(() -> notFound(id));
    }

    private static void checkVersion(TransferOrder o, int version) {
        if (o.version() != version) {
            throw InventoryErrors.stale("Transfer " + o.transferNumber());
        }
    }

    private static BusinessException notFound(long id) {
        return BusinessException.notFound("INV-404-TRANSFER", "Transfer " + id + " was not found.");
    }

    List<TransferOrderLine> lines(long orderId) {
        return jdbc.sql("SELECT l.id, l.line_no, l.variant_id, v.sku_code, v.stock_uom_code, v.tracking_type, l.ordered_qty, l.dispatched_qty,"
                        + " l.short_closed_qty FROM transfer_order_line l JOIN ref_variant v ON v.variant_id = l.variant_id"
                        + " WHERE l.transfer_order_id=? ORDER BY l.line_no")
                .param(orderId).query(TransferOrderLine.class).list();
    }

    Dispatch dispatchRow(long id) {
        return jdbc.sql("SELECT " + Dispatch.COLUMNS + " FROM transfer_dispatch WHERE id=?").param(id).query(Dispatch.class).single();
    }

    public TransferOrderDetail detail(long id) {
        TransferOrder o = jdbc.sql("SELECT " + TransferOrder.COLUMNS + " FROM transfer_order WHERE id=?").param(id).query(TransferOrder.class)
                .optional().orElseThrow(() -> notFound(id));
        if (!CurrentUser.canAccessLocation(o.fromLocationId()) && !CurrentUser.canAccessLocation(o.toLocationId())) {
            throw BusinessException.forbidden("SEC-403-LOCATION", "You do not have access to this transfer.");
        }
        List<Dispatch> d = jdbc.sql("SELECT " + Dispatch.COLUMNS + " FROM transfer_dispatch WHERE transfer_order_id=? ORDER BY id").param(id)
                .query(Dispatch.class).list();
        return new TransferOrderDetail(o, lines(id), d);
    }

    PageResponse<TransferOrder> search(Long fromLocationId, Long toLocationId, String status, int page, int size) {
        int s = Math.min(Math.max(size, 1), 200);
        int p = Math.max(page, 0);
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        Map<String, Object> params = new HashMap<>();
        if (fromLocationId != null) {
            where.append(" AND from_location_id = :from");
            params.put("from", fromLocationId);
        }
        if (toLocationId != null) {
            where.append(" AND to_location_id = :to");
            params.put("to", toLocationId);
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
            where.append(" AND (from_location_id IN (:scope) OR to_location_id IN (:scope))");
            params.put("scope", scope);
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM transfer_order" + where).params(params).query(Long.class).single();
        List<TransferOrder> rows = jdbc.sql("SELECT " + TransferOrder.COLUMNS + " FROM transfer_order" + where
                + " ORDER BY id DESC LIMIT :lim OFFSET :off").params(params).param("lim", s).param("off", p * s).query(TransferOrder.class).list();
        return PageResponse.of(rows, p, s, total);
    }

    /** Transfers in transit beyond their expected arrival date (Saga C timeout list). */
    List<TransferOrder> overdue() {
        Collection<Long> scope = CurrentUser.locationFilter();
        String sql = "SELECT " + TransferOrder.COLUMNS + " FROM transfer_order WHERE status IN ('DISPATCHED','PARTIALLY_DISPATCHED')"
                + " AND expected_arrival_date < :today";
        Map<String, Object> params = new HashMap<>();
        params.put("today", clock.businessDate());
        if (scope != null) {
            if (scope.isEmpty()) {
                return List.of();
            }
            sql += " AND (from_location_id IN (:scope) OR to_location_id IN (:scope))";
            params.put("scope", scope);
        }
        return jdbc.sql(sql + " ORDER BY expected_arrival_date").params(params).query(TransferOrder.class).list();
    }
}
