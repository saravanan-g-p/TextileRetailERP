package com.tre.inventory.transfer;

import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.numbering.DocumentNumberAllocator;
import com.tre.commons.reference.RefLocation;
import com.tre.commons.reference.ReferenceData;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.time.BusinessClock;
import com.tre.inventory.InventoryErrors;
import com.tre.inventory.event.InventoryEvents;
import com.tre.inventory.stock.Movement;
import com.tre.inventory.stock.Movement.Side;
import com.tre.inventory.stock.Movement.Source;
import com.tre.inventory.stock.RollService;
import com.tre.inventory.stock.StockEngine;
import com.tre.inventory.stock.StockEngine.Posted;
import com.tre.inventory.stock.Zone;
import com.tre.inventory.transfer.TransferDtos.Discrepancy;
import com.tre.inventory.transfer.TransferDtos.Dispatch;
import com.tre.inventory.transfer.TransferDtos.DispatchDetail;
import com.tre.inventory.transfer.TransferDtos.DispatchLine;
import com.tre.inventory.transfer.TransferDtos.Receipt;
import com.tre.inventory.transfer.TransferDtos.ReceiveLineInput;
import com.tre.inventory.transfer.TransferDtos.ReceiveRequest;
import com.tre.inventory.transfer.TransferDtos.ResolveRequest;
import com.tre.inventory.transfer.TransferDtos.TransferOrder;
import com.tre.inventory.variant.VariantRef;
import com.tre.inventory.variant.Variants;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transfer receipt with discrepancies (BR-TRF-02/03) and discrepancy resolution.
 * <pre>
 *   good     TRANSFER_RECEIPT  in-transit         -> destination, same zone
 *   damaged  TRANSFER_DAMAGED  in-transit         -> destination DAMAGED
 *   short    TRANSFER_SHORT    in-transit         -> VIRTUAL_DISCREPANCY (held until resolved)
 *   excess   TRANSFER_EXCESS   source, same zone  -> destination DISCREPANCY (the source sent more than it recorded)
 * </pre>
 */
@Service
class TransferReceiptService {

    private static final Set<String> SHORT_RESOLUTIONS = Set.of("FOUND_AT_SOURCE", "FOUND_AT_DESTINATION", "WRITTEN_OFF", "CARRIER_CLAIM");
    private static final Set<String> DAMAGED_RESOLUTIONS = Set.of("ACCEPTED", "WRITTEN_OFF", "CARRIER_CLAIM");
    private static final Set<String> EXCESS_RESOLUTIONS = Set.of("ACCEPTED");

    private final JdbcClient jdbc;
    private final StockEngine engine;
    private final RollService rolls;
    private final Variants variants;
    private final ReferenceData reference;
    private final DocumentNumberAllocator numbers;
    private final AuditWriter audit;
    private final InventoryEvents events;
    private final BusinessClock clock;
    private final TransferOrderService orders;

    TransferReceiptService(JdbcClient jdbc, StockEngine engine, RollService rolls, Variants variants, ReferenceData reference,
            DocumentNumberAllocator numbers, AuditWriter audit, InventoryEvents events, BusinessClock clock, TransferOrderService orders) {
        this.jdbc = jdbc;
        this.engine = engine;
        this.rolls = rolls;
        this.variants = variants;
        this.reference = reference;
        this.numbers = numbers;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
        this.orders = orders;
    }

    private record Plan(DispatchLine line, VariantRef variant, String zone, BigDecimal good, BigDecimal damaged, BigDecimal shortQty,
            BigDecimal excess) {
    }

    @Transactional
    public DispatchDetail receive(long dispatchId, ReceiveRequest req) {
        if (!CurrentUser.has("TRANSFER_RECEIVE")) {
            throw BusinessException.forbidden("GEN-403-PERMISSION", "You need TRANSFER_RECEIVE to receive transfers.");
        }
        Dispatch d = jdbc.sql("SELECT " + Dispatch.COLUMNS + " FROM transfer_dispatch WHERE id=?").param(dispatchId).query(Dispatch.class)
                .optional().orElseThrow(() -> BusinessException.notFound("INV-404-DISPATCH", "Dispatch " + dispatchId + " was not found."));
        TransferOrder o = orders.lock(d.transferOrderId());
        CurrentUser.requireLocation(o.toLocationId());
        d = jdbc.sql("SELECT " + Dispatch.COLUMNS + " FROM transfer_dispatch WHERE id=? FOR UPDATE").param(dispatchId).query(Dispatch.class).single();
        if (!"IN_TRANSIT".equals(d.status())) {
            throw BusinessException.conflict("INV-409-DISPATCH-RECEIVED", "Challan " + d.dispatchNumber() + " was already received.");
        }
        Map<Long, DispatchLine> lines = new LinkedHashMap<>();
        for (DispatchLine l : dispatchLines(dispatchId)) {
            lines.put(l.id(), l);
        }
        Map<Long, ReceiveLineInput> input = new HashMap<>();
        for (ReceiveLineInput in : req.lines()) {
            if (!lines.containsKey(in.dispatchLineId())) {
                throw BusinessException.unprocessable("INV-422-DISPATCH-LINE", "Line " + in.dispatchLineId() + " is not on challan " + d.dispatchNumber() + ".");
            }
            if (input.put(in.dispatchLineId(), in) != null) {
                throw BusinessException.unprocessable("INV-422-DISPATCH-LINE", "Line " + in.dispatchLineId() + " is listed twice.");
            }
        }
        if (input.size() != lines.size()) {
            throw BusinessException.unprocessable("INV-422-RECEIPT-INCOMPLETE", "Record every line of challan " + d.dispatchNumber()
                    + " (enter 0 received for anything that did not arrive).");
        }
        List<Plan> plans = new ArrayList<>();
        for (DispatchLine l : lines.values()) {
            ReceiveLineInput in = input.get(l.id());
            VariantRef v = variants.require(l.variantId());
            BigDecimal good = in.receivedGoodQty();
            BigDecimal damaged = in.receivedDamagedQty() == null ? BigDecimal.ZERO : in.receivedDamagedQty();
            BigDecimal excess = in.excessQty() == null ? BigDecimal.ZERO : in.excessQty();
            TransferOrderService.checkDecimals(v, good);
            TransferOrderService.checkDecimals(v, damaged);
            TransferOrderService.checkDecimals(v, excess);
            if (l.rollId() != null) {
                boolean whole = (good.signum() == 0 || good.compareTo(l.quantity()) == 0)
                        && (damaged.signum() == 0 || damaged.compareTo(l.quantity()) == 0) && good.add(damaged).compareTo(l.quantity()) <= 0;
                if (!whole || excess.signum() > 0) {
                    throw BusinessException.unprocessable("INV-422-ROLL-WHOLE", "Roll " + l.rollBarcode()
                            + " is received whole: all good, all damaged or missing. Record a cut difference with a stock adjustment.");
                }
            }
            BigDecimal arrived = good.add(damaged);
            BigDecimal shortQty = l.quantity().subtract(arrived).max(BigDecimal.ZERO);
            BigDecimal over = arrived.subtract(l.quantity()).max(BigDecimal.ZERO);
            if (over.signum() > 0) {
                throw BusinessException.unprocessable("INV-422-RECEIPT-OVER", "Line " + v.skuCode() + ": good + damaged ("
                        + arrived.stripTrailingZeros().toPlainString() + ") exceeds the " + l.quantity().stripTrailingZeros().toPlainString()
                        + " dispatched. Record the extra as excess.");
            }
            String zone = l.rollId() == null ? Zone.SALEABLE : jdbc.sql("SELECT zone FROM fabric_roll WHERE id=?").param(l.rollId())
                    .query(String.class).single();
            plans.add(new Plan(l, v, zone, good, damaged, shortQty, excess));
        }

        RefLocation to = reference.requireActiveLocation(o.toLocationId());
        long dsc = reference.locationByType("VIRTUAL_DISCREPANCY").map(RefLocation::locationId)
                .orElseThrow(() -> BusinessException.unprocessable("INV-422-NO-DISCREPANCY", "No discrepancy location is configured."));
        LocalDate today = clock.businessDate();
        String number = numbers.next("TRANSFER_RECEIPT", to.locationId(), to.code(), BusinessClock.fyCode(today), "R");
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO transfer_receipt (receipt_number, transfer_dispatch_id, received_at, received_by, remarks) VALUES (?,?, NOW(6), ?,?)")
                .params(number, dispatchId, CurrentUser.id(), InventoryErrors.trim(req.remarks())).update(keys, "id");
        long receiptId = keys.getKey().longValue();

        List<Movement> moves = new ArrayList<>();
        List<long[]> discrepancies = new ArrayList<>(); // receiptLineId, plan index, type index
        List<String> discTypes = new ArrayList<>();
        List<BigDecimal> discQty = new ArrayList<>();
        List<Object[]> rollMoves = new ArrayList<>(); // applied after the posting: rolls are locked after balances
        for (int i = 0; i < plans.size(); i++) {
            Plan p = plans.get(i);
            GeneratedKeyHolder lk = new GeneratedKeyHolder();
            jdbc.sql("INSERT INTO transfer_receipt_line (transfer_receipt_id, transfer_dispatch_line_id, dispatched_qty, received_good_qty,"
                            + " received_damaged_qty, short_qty, excess_qty) VALUES (?,?,?,?,?,?,?)")
                    // received_good_qty is the physical good count, so it includes the excess (schema check: good + damaged + short - excess = dispatched)
                    .params(receiptId, p.line().id(), p.line().quantity(), p.good().add(p.excess()), p.damaged(), p.shortQty(), p.excess())
                    .update(lk, "id");
            long rl = lk.getKey().longValue();
            Side transit = new Side(o.transitLocationId(), p.zone());
            String uom = p.variant().stockUomCode();
            Long roll = p.line().rollId();
            if (p.good().signum() > 0) {
                moves.add(Movement.of("TRANSFER_RECEIPT", p.variant().variantId(), roll, p.good(), uom, transit,
                        new Side(o.toLocationId(), p.zone()), null, new Source(TransferOrderService.SERVICE, "TRANSFER_RECEIPT", receiptId, number, rl, 0, null)));
            }
            if (p.damaged().signum() > 0) {
                moves.add(Movement.of("TRANSFER_DAMAGED", p.variant().variantId(), roll, p.damaged(), uom, transit,
                        new Side(o.toLocationId(), Zone.DAMAGED), null, new Source(TransferOrderService.SERVICE, "TRANSFER_RECEIPT", receiptId, number, rl, 0, null)));
                discrepancies.add(new long[] {rl});
                discTypes.add("DAMAGED");
                discQty.add(p.damaged());
            }
            if (p.shortQty().signum() > 0) {
                moves.add(Movement.of("TRANSFER_SHORT", p.variant().variantId(), roll, p.shortQty(), uom, transit,
                        new Side(dsc, Zone.DISCREPANCY), null, new Source(TransferOrderService.SERVICE, "TRANSFER_RECEIPT", receiptId, number, rl, 0, null)));
                discrepancies.add(new long[] {rl});
                discTypes.add("SHORT");
                discQty.add(p.shortQty());
            }
            if (p.excess().signum() > 0) {
                moves.add(Movement.of("TRANSFER_EXCESS", p.variant().variantId(), null, p.excess(), uom, new Side(o.fromLocationId(), Zone.SALEABLE),
                        new Side(o.toLocationId(), Zone.DISCREPANCY), null, new Source(TransferOrderService.SERVICE, "TRANSFER_RECEIPT", receiptId, number, rl, 0, null)));
                discrepancies.add(new long[] {rl});
                discTypes.add("EXCESS");
                discQty.add(p.excess());
            }
            if (roll != null) {
                if (p.good().signum() > 0) {
                    rollMoves.add(new Object[] {roll, o.toLocationId(), p.zone()});
                } else if (p.damaged().signum() > 0) {
                    rollMoves.add(new Object[] {roll, o.toLocationId(), Zone.DAMAGED});
                } else {
                    rollMoves.add(new Object[] {roll, dsc, Zone.DISCREPANCY});
                }
            }
        }
        try {
            engine.post(moves, today);
        } catch (BusinessException e) {
            if ("INV-409-INSUFFICIENT".equals(e.getCode()) && plans.stream().anyMatch(p -> p.excess().signum() > 0)) {
                throw BusinessException.conflict("INV-409-EXCESS-SOURCE", "The source has no free stock to account for the excess. "
                        + "Receive without the excess and record it with a stock adjustment at the destination.");
            }
            throw e;
        }
        rolls.lock(rollMoves.stream().map(m -> (Long) m[0]).toList());
        for (Object[] m : rollMoves) {
            rolls.move((Long) m[0], (Long) m[1], (String) m[2]);
        }
        Map<Long, BigDecimal> costByReceiptLine = new HashMap<>();
        for (int i = 0; i < discrepancies.size(); i++) {
            long rl = discrepancies.get(i)[0];
            BigDecimal cost = costByReceiptLine.computeIfAbsent(rl, k -> jdbc.sql("SELECT dl.unit_cost FROM transfer_receipt_line r"
                    + " JOIN transfer_dispatch_line dl ON dl.id = r.transfer_dispatch_line_id WHERE r.id=?").param(k).query(BigDecimal.class).single());
            jdbc.sql("INSERT INTO transfer_discrepancy (transfer_receipt_line_id, discrepancy_type, quantity, value_at_cost, recorded_by) VALUES (?,?,?,?,?)")
                    .params(rl, discTypes.get(i), discQty.get(i), discQty.get(i).multiply(cost).setScale(2, RoundingMode.HALF_UP), CurrentUser.id())
                    .update();
        }
        jdbc.sql("UPDATE transfer_dispatch SET status=? WHERE id=?")
                .params(discrepancies.isEmpty() ? "RECEIVED" : "RECEIVED_WITH_DISCREPANCY", dispatchId).update();
        jdbc.sql("UPDATE transfer_order SET updated_by=?, version=version+1 WHERE id=?").params(CurrentUser.id(), o.id()).update();
        orders.refreshStatus(o.id());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("transferOrderId", o.id());
        payload.put("transferNumber", o.transferNumber());
        payload.put("dispatchId", dispatchId);
        payload.put("receiptId", receiptId);
        payload.put("receiptNumber", number);
        payload.put("toLocationId", o.toLocationId());
        payload.put("discrepancyCount", discrepancies.size());
        events.publish(InventoryEvents.TRANSFER_RECEIVED, "TransferOrder", o.id(), payload);
        audit.record(discrepancies.isEmpty() ? "TRANSFER_RECEIVED" : "TRANSFER_RECEIVED_WITH_DISCREPANCY", "TRANSFER_RECEIPT", receiptId,
                o.toLocationId());
        return dispatchDetail(dispatchId);
    }

    // ---------------------------------------------------------------- discrepancies

    private static final String DISC_SELECT = "SELECT d.id, d.transfer_receipt_line_id, d.discrepancy_type, d.quantity, d.value_at_cost, d.status,"
            + " d.resolution_reason_code, d.resolution_note, d.recorded_by, d.recorded_at, d.resolved_by, d.resolved_at, d.version,"
            + " dl.variant_id, dl.roll_id, o.id AS transfer_order_id, o.transfer_number, o.from_location_id, o.to_location_id"
            + " FROM transfer_discrepancy d JOIN transfer_receipt_line rl ON rl.id = d.transfer_receipt_line_id"
            + " JOIN transfer_dispatch_line dl ON dl.id = rl.transfer_dispatch_line_id JOIN transfer_dispatch t ON t.id = dl.transfer_dispatch_id"
            + " JOIN transfer_order o ON o.id = t.transfer_order_id";

    List<Discrepancy> discrepancies(String status, Long locationId) {
        StringBuilder sql = new StringBuilder(DISC_SELECT + " WHERE 1=1");
        Map<String, Object> params = new HashMap<>();
        if (status != null) {
            sql.append(" AND d.status = :st");
            params.put("st", status);
        }
        if (locationId != null) {
            CurrentUser.requireLocation(locationId);
            sql.append(" AND (o.from_location_id = :loc OR o.to_location_id = :loc)");
            params.put("loc", locationId);
        }
        Collection<Long> scope = CurrentUser.locationFilter();
        if (scope != null) {
            if (scope.isEmpty()) {
                return List.of();
            }
            sql.append(" AND (o.from_location_id IN (:scope) OR o.to_location_id IN (:scope))");
            params.put("scope", scope);
        }
        return jdbc.sql(sql + " ORDER BY d.id DESC LIMIT 500").params(params).query(Discrepancy.class).list();
    }

    /**
     * Resolves one discrepancy (BR-TRF-03). The resolver must not be the person who recorded it; a write-off above
     * {@code transfer.write-off.ho-approval-above} needs a resolver with head office access.
     */
    @Transactional
    public Discrepancy resolve(long id, ResolveRequest req) {
        Discrepancy d = jdbc.sql(DISC_SELECT + " WHERE d.id=?").param(id).query(Discrepancy.class).optional()
                .orElseThrow(() -> BusinessException.notFound("INV-404-DISCREPANCY", "Discrepancy " + id + " was not found."));
        TransferOrder o = orders.lock(d.transferOrderId());
        if (!CurrentUser.canAccessLocation(o.toLocationId()) && !CurrentUser.canAccessLocation(o.fromLocationId())) {
            throw BusinessException.forbidden("SEC-403-LOCATION", "You do not have access to this transfer.");
        }
        d = jdbc.sql(DISC_SELECT + " WHERE d.id=? FOR UPDATE").param(id).query(Discrepancy.class).single();
        if (d.version() != req.version()) {
            throw InventoryErrors.stale("Discrepancy " + id);
        }
        if (!"OPEN".equals(d.status())) {
            throw BusinessException.conflict("INV-409-DISCREPANCY-RESOLVED", "Discrepancy " + id + " is already " + d.status() + ".");
        }
        CurrentUser.requireDifferentFrom(d.recordedBy(), "INV-403-SOD", "The person who recorded a discrepancy cannot resolve it.");
        String res = req.resolution();
        Set<String> allowed = switch (d.discrepancyType()) {
            case "SHORT" -> SHORT_RESOLUTIONS;
            case "DAMAGED" -> DAMAGED_RESOLUTIONS;
            default -> EXCESS_RESOLUTIONS;
        };
        if (!allowed.contains(res)) {
            throw BusinessException.unprocessable("INV-422-RESOLUTION", d.discrepancyType() + " cannot be resolved as " + res + "; use one of "
                    + String.join(", ", allowed) + ".");
        }
        boolean writeOff = "WRITTEN_OFF".equals(res) || "CARRIER_CLAIM".equals(res);
        LocalDate today = clock.businessDate();
        if (writeOff) {
            BigDecimal limit = reference.setting("transfer.write-off.ho-approval-above", today, o.toLocationId(), null, null)
                    .map(n -> n.isNumber() ? n.decimalValue() : new BigDecimal(n.asString())).orElse(BigDecimal.ZERO);
            long ho = reference.locationByType("HEAD_OFFICE").map(RefLocation::locationId).orElse(-1L);
            if (d.valueAtCost().compareTo(limit) > 0 && !CurrentUser.canAccessLocation(ho)) {
                throw BusinessException.forbidden("INV-403-WRITE-OFF-LIMIT", "A write-off of Rs " + d.valueAtCost().toPlainString()
                        + " is above the Rs " + limit.toPlainString() + " branch limit and needs head office (BR-TRF-03).");
            }
        }
        long dsc = reference.locationByType("VIRTUAL_DISCREPANCY").map(RefLocation::locationId).orElseThrow();
        VariantRef v = variants.require(d.variantId());
        String zone = d.rollId() == null ? Zone.SALEABLE
                : jdbc.sql("SELECT CASE WHEN status='REMNANT' THEN 'REMNANT' ELSE 'SALEABLE' END FROM fabric_roll WHERE id=?")
                        .param(d.rollId()).query(String.class).single();
        Side from;
        Side to;
        String type;
        switch (d.discrepancyType()) {
            case "SHORT" -> {
                from = new Side(dsc, Zone.DISCREPANCY);
                type = writeOff ? "DISCREPANCY_WRITE_OFF" : "DISCREPANCY_FOUND";
                to = writeOff ? null : new Side("FOUND_AT_SOURCE".equals(res) ? o.fromLocationId() : o.toLocationId(), zone);
            }
            case "DAMAGED" -> {
                from = new Side(o.toLocationId(), Zone.DAMAGED);
                type = "DISCREPANCY_WRITE_OFF";
                to = null;
            }
            default -> { // EXCESS accepted into saleable stock at the destination (send it back with a new transfer)
                from = new Side(o.toLocationId(), Zone.DISCREPANCY);
                type = "ZONE_MOVE";
                to = new Side(o.toLocationId(), Zone.SALEABLE);
            }
        }
        boolean moves = !("DAMAGED".equals(d.discrepancyType()) && "ACCEPTED".equals(res));
        if (moves) {
            engine.post(List.of(Movement.of(type, d.variantId(), d.rollId(), d.quantity(), v.stockUomCode(), from, to, null,
                    new Source(TransferOrderService.SERVICE, "TRANSFER_DISCREPANCY", id, o.transferNumber(), id, 0, null))), today);
            if (d.rollId() != null) {
                if (to == null) {
                    rolls.lock(List.of(d.rollId()));
                    rolls.consume(d.rollId(), d.quantity(), BigDecimal.ZERO);
                } else {
                    rolls.move(d.rollId(), to.locationId(), to.zone());
                }
            }
        }
        jdbc.sql("UPDATE transfer_discrepancy SET status=?, resolution_reason_code=?, resolution_note=?, resolved_by=?, resolved_at=NOW(6),"
                        + " version=version+1 WHERE id=?")
                .params(res, res, req.note().strip(), CurrentUser.id(), id).update();
        orders.refreshStatus(o.id());
        if (writeOff) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("sourceType", "TRANSFER_DISCREPANCY");
            payload.put("sourceId", id);
            payload.put("locationId", from.locationId());
            payload.put("variantId", d.variantId());
            payload.put("quantity", d.quantity().toPlainString());
            payload.put("value", d.valueAtCost().negate().toPlainString());
            events.publish(InventoryEvents.STOCK_ADJUSTED, "TransferDiscrepancy", id, payload);
        }
        audit.record("TRANSFER_DISCREPANCY_" + res, "TRANSFER_DISCREPANCY", id, o.toLocationId(), res, req.note(), null);
        return jdbc.sql(DISC_SELECT + " WHERE d.id=?").param(id).query(Discrepancy.class).single();
    }

    // ---------------------------------------------------------------- reads

    List<DispatchLine> dispatchLines(long dispatchId) {
        return jdbc.sql("SELECT l.id, l.transfer_order_line_id, l.variant_id, v.sku_code, l.roll_id, f.roll_barcode, l.quantity, l.unit_cost"
                        + " FROM transfer_dispatch_line l JOIN ref_variant v ON v.variant_id = l.variant_id LEFT JOIN fabric_roll f ON f.id = l.roll_id"
                        + " WHERE l.transfer_dispatch_id=? ORDER BY l.id")
                .param(dispatchId).query(DispatchLine.class).list();
    }

    DispatchDetail dispatchDetail(long dispatchId) {
        Dispatch d = jdbc.sql("SELECT " + Dispatch.COLUMNS + " FROM transfer_dispatch WHERE id=?").param(dispatchId).query(Dispatch.class)
                .optional().orElseThrow(() -> BusinessException.notFound("INV-404-DISPATCH", "Dispatch " + dispatchId + " was not found."));
        TransferOrder o = jdbc.sql("SELECT " + TransferOrder.COLUMNS + " FROM transfer_order WHERE id=?").param(d.transferOrderId())
                .query(TransferOrder.class).single();
        if (!CurrentUser.canAccessLocation(o.fromLocationId()) && !CurrentUser.canAccessLocation(o.toLocationId())) {
            throw BusinessException.forbidden("SEC-403-LOCATION", "You do not have access to this transfer.");
        }
        Receipt r = jdbc.sql("SELECT " + Receipt.COLUMNS + " FROM transfer_receipt WHERE transfer_dispatch_id=?").param(dispatchId)
                .query(Receipt.class).optional().orElse(null);
        return new DispatchDetail(d, o, dispatchLines(dispatchId), r);
    }
}
