package com.tre.inventory.sale;

import com.tre.commons.messaging.EventEnvelope;
import com.tre.commons.reference.ReferenceData;
import com.tre.inventory.event.InventoryEvents;
import com.tre.inventory.reservation.ReservationDtos.Reservation;
import com.tre.inventory.reservation.ReservationService;
import com.tre.inventory.stock.Movement;
import com.tre.inventory.stock.Movement.Side;
import com.tre.inventory.stock.Movement.Source;
import com.tre.inventory.stock.Roll;
import com.tre.inventory.stock.RollService;
import com.tre.inventory.stock.StockEngine;
import com.tre.inventory.stock.StockEngine.Balance;
import com.tre.inventory.stock.StockEngine.Key;
import com.tre.inventory.stock.StockEngine.Posted;
import com.tre.inventory.stock.Zone;
import com.tre.inventory.variant.VariantRef;
import com.tre.inventory.variant.Variants;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Saga B step "convert reservations to SALE issue" (architecture 03).
 * <p>Contract for {@code sales.invoice-posted.v1}: {@code {invoiceId, invoiceNumber, locationId, businessDate,
 * lines: [{lineId, variantId, stockQty, txnUom?, txnQty?, reservationId?, rollBarcode?}]}}; quantities are decimal strings.
 * <ul>
 *   <li>A line whose reservation is ACTIVE and matches is issued from the reserved stock.</li>
 *   <li>Otherwise (expired, released, missing) it is issued directly if free stock exists: {@code lateIssue=true}.</li>
 *   <li>If not, the line is NOT issued (negative stock is never created, BR-INV-02); it is listed in
 *       {@code inventory.sale-issue-failed} for the branch manager. Its reservation, if any, is released.</li>
 *   <li>After a roll cut, a roll left with less than {@code fabric.remnant-threshold-meters} (and nothing else
 *       reserved on it) moves to the REMNANT zone (BR-FAB-04).</li>
 * </ul>
 */
@Component
class SalePosting {

    static final String SERVICE = "sales-service";
    static final String DOC = "SALES_INVOICE";
    private static final Logger log = LoggerFactory.getLogger(SalePosting.class);

    private final JdbcClient jdbc;
    private final StockEngine engine;
    private final RollService rolls;
    private final ReservationService reservations;
    private final Variants variants;
    private final ReferenceData reference;
    private final InventoryEvents events;

    SalePosting(JdbcClient jdbc, StockEngine engine, RollService rolls, ReservationService reservations, Variants variants,
            ReferenceData reference, InventoryEvents events) {
        this.jdbc = jdbc;
        this.engine = engine;
        this.rolls = rolls;
        this.reservations = reservations;
        this.variants = variants;
        this.reference = reference;
        this.events = events;
    }

    private record Line(long lineId, VariantRef variant, BigDecimal qty, String txnUom, BigDecimal txnQty, Reservation reservation,
            Long rollId, String zone) {
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void postInvoice(EventEnvelope event) {
        JsonNode p = event.payload();
        long invoiceId = p.get("invoiceId").asLong();
        String number = p.get("invoiceNumber").asString();
        long locationId = p.get("locationId").asLong();
        LocalDate businessDate = LocalDate.parse(p.get("businessDate").asString());
        Integer done = jdbc.sql("SELECT COUNT(*) FROM stock_ledger WHERE source_doc_type=? AND source_doc_id=?").params(DOC, invoiceId)
                .query(Integer.class).single();
        if (done > 0) {
            log.info("event.action=sale.already-issued invoiceId={}", invoiceId);
            return;
        }

        List<Line> lines = new ArrayList<>();
        TreeSet<Key> keys = new TreeSet<>();
        TreeSet<Long> rollIds = new TreeSet<>();
        TreeSet<Long> reservationIds = new TreeSet<>();
        for (JsonNode n : p.get("lines")) {
            VariantRef v = variants.require(n.get("variantId").asLong());
            BigDecimal qty = new BigDecimal(n.get("stockQty").asString());
            Reservation r = null;
            if (n.hasNonNull("reservationId")) {
                r = reservations.find(n.get("reservationId").asLong()).orElse(null);
            }
            Long rollId = null;
            String zone = Zone.SALEABLE;
            if (r != null && r.variantId() == v.variantId() && r.locationId() == locationId) {
                rollId = r.rollId();
                zone = r.zone();
            } else {
                r = null;
                if (v.rollTracked() && n.hasNonNull("rollBarcode")) {
                    Optional<Roll> roll = rolls.byBarcode(n.get("rollBarcode").asString());
                    if (roll.isPresent()) {
                        rollId = roll.get().id();
                        zone = roll.get().zone();
                    }
                }
            }
            String txnUom = n.hasNonNull("txnUom") ? n.get("txnUom").asString() : v.stockUomCode();
            BigDecimal txnQty = n.hasNonNull("txnQty") ? new BigDecimal(n.get("txnQty").asString()) : qty;
            lines.add(new Line(n.get("lineId").asLong(), v, qty, txnUom, txnQty, r, rollId, zone));
            keys.add(new Key(v.variantId(), locationId, zone));
            if (rollId != null) {
                rollIds.add(rollId);
                keys.add(new Key(v.variantId(), locationId, Zone.REMNANT));
            }
            if (r != null) {
                reservationIds.add(r.id());
            }
        }

        // Lock order: balances, rolls, reservations (DEC-T14).
        Map<Key, Balance> balances = new HashMap<>(engine.lock(keys));
        Map<Long, Roll> lockedRolls = new HashMap<>(rolls.lock(rollIds));
        Map<Long, Reservation> lockedRes = new HashMap<>();
        for (Long id : reservationIds) {
            lockedRes.put(id, reservations.lockRow(id));
        }
        Map<Long, BigDecimal> rollFree = new HashMap<>();
        lockedRolls.forEach((id, roll) -> rollFree.put(id, roll.availableLength()));

        List<Movement> moves = new ArrayList<>();
        Map<Integer, Line> byMove = new LinkedHashMap<>();
        Map<Integer, BigDecimal> reservedUseByMove = new HashMap<>();
        List<Map<String, Object>> failed = new ArrayList<>();
        List<Reservation> toRelease = new ArrayList<>();
        for (Line line : lines) {
            Reservation r = line.reservation() == null ? null : lockedRes.get(line.reservation().id());
            boolean valid = r != null && "ACTIVE".equals(r.status()) && "POS_BILL_LINE".equals(r.sourceRefType());
            BigDecimal reservedUse = valid ? r.quantity().min(line.qty()) : BigDecimal.ZERO;
            Key key = new Key(line.variant().variantId(), locationId, line.zone());
            Balance b = balances.get(key);
            BigDecimal free = b.available().add(reservedUse);
            boolean rollOk = true;
            Roll roll = line.rollId() == null ? null : lockedRolls.get(line.rollId());
            if (line.variant().rollTracked()) {
                rollOk = roll != null && roll.locationId() == locationId && !"CLOSED".equals(roll.status())
                        && rollFree.get(roll.id()).add(reservedUse).compareTo(line.qty()) >= 0;
            }
            if (!Zone.SELLABLE.contains(line.zone()) || free.compareTo(line.qty()) < 0 || !rollOk) {
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("lineId", line.lineId());
                f.put("variantId", line.variant().variantId());
                f.put("quantity", line.qty().toPlainString());
                f.put("available", free.max(BigDecimal.ZERO).toPlainString());
                f.put("reasonCode", line.variant().rollTracked() && !rollOk ? "INV-409-ROLL-SHORT" : "INV-409-INSUFFICIENT");
                failed.add(f);
                if (valid) {
                    toRelease.add(r);
                }
                continue;
            }
            balances.put(key, new Balance(b.onHand().subtract(line.qty()), b.reserved().subtract(reservedUse)));
            if (roll != null) {
                rollFree.put(roll.id(), rollFree.get(roll.id()).add(reservedUse).subtract(line.qty()));
            }
            Source src = new Source(SERVICE, DOC, invoiceId, number, line.lineId(), 0, event.eventId());
            Movement m = new Movement("SALE_ISSUE", line.variant().variantId(), line.rollId(), line.qty(), line.txnUom(), line.txnQty(),
                    line.qty().divide(line.txnQty(), 6, java.math.RoundingMode.HALF_UP), new Side(locationId, line.zone()), null, null,
                    reservedUse, src);
            byMove.put(moves.size(), new Line(line.lineId(), line.variant(), line.qty(), line.txnUom(), line.txnQty(), valid ? r : null,
                    line.rollId(), line.zone()));
            reservedUseByMove.put(moves.size(), reservedUse);
            moves.add(m);
        }

        List<Map<String, Object>> issued = new ArrayList<>();
        if (!moves.isEmpty()) {
            List<Posted> posted = engine.post(moves, businessDate);
            for (int i = 0; i < posted.size(); i++) {
                Posted ps = posted.get(i);
                Line line = byMove.get(i);
                BigDecimal reservedUse = reservedUseByMove.get(i);
                if (line.reservation() != null) {
                    reservations.consume(line.reservation(), reservedUse, ps.ledgerId());
                }
                if (line.rollId() != null) {
                    rolls.consume(line.rollId(), line.qty(), reservedUse);
                }
                Map<String, Object> l = new LinkedHashMap<>();
                l.put("lineId", line.lineId());
                l.put("variantId", line.variant().variantId());
                l.put("rollId", line.rollId());
                l.put("quantity", line.qty().toPlainString());
                l.put("unitCost", ps.unitCost().toPlainString());
                l.put("value", ps.value().toPlainString());
                l.put("ledgerId", ps.ledgerId());
                l.put("lateIssue", line.reservation() == null);
                issued.add(l);
            }
            moveRemnants(byMove.values().stream().filter(l -> l.rollId() != null).toList(), invoiceId, number, locationId, businessDate,
                    event.eventId());
        }
        for (Reservation r : toRelease) {
            reservations.endReservation(r, "RELEASED", "SALE_ISSUE_FAILED");
        }
        if (!issued.isEmpty()) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("sourceType", "SALE");
            payload.put("sourceId", invoiceId);
            payload.put("sourceNumber", number);
            payload.put("locationId", locationId);
            payload.put("businessDate", businessDate.toString());
            payload.put("lines", issued);
            events.publish(InventoryEvents.STOCK_ISSUED, "SalesInvoice", invoiceId, payload);
        }
        if (!failed.isEmpty()) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("invoiceId", invoiceId);
            payload.put("invoiceNumber", number);
            payload.put("locationId", locationId);
            payload.put("reasonCode", "INV-409-INSUFFICIENT");
            payload.put("lines", failed);
            events.publish(InventoryEvents.SALE_ISSUE_FAILED, "SalesInvoice", invoiceId, payload);
            log.warn("event.action=sale.issue-failed invoiceId={} lines={}", invoiceId, failed.size());
        }
    }

    /** BR-FAB-04: a cut that leaves less than the threshold turns the rest of the roll into a remnant. */
    private void moveRemnants(List<Line> rollLines, long invoiceId, String number, long locationId, LocalDate date, String eventId) {
        List<Movement> moves = new ArrayList<>();
        List<Long> remnantIds = new ArrayList<>();
        for (Long rollId : rollLines.stream().map(Line::rollId).distinct().toList()) {
            Roll roll = jdbc.sql("SELECT " + Roll.COLUMNS + " FROM fabric_roll WHERE id=?").param(rollId).query(Roll.class).single();
            Line line = rollLines.stream().filter(l -> rollId.equals(l.rollId())).reduce((a, b) -> b).orElseThrow();
            if (!"ACTIVE".equals(roll.status()) || !Zone.SALEABLE.equals(roll.zone()) || roll.remainingLength().signum() <= 0
                    || roll.reservedLength().signum() > 0) {
                continue;
            }
            BigDecimal threshold = threshold(line.variant(), date, locationId);
            if (roll.remainingLength().compareTo(threshold) >= 0) {
                continue;
            }
            moves.add(Movement.of("ZONE_MOVE", roll.variantId(), roll.id(), roll.remainingLength(), line.variant().stockUomCode(),
                    new Side(locationId, Zone.SALEABLE), new Side(locationId, Zone.REMNANT), null,
                    new Source(SERVICE, DOC, invoiceId, number, line.lineId(), 1, eventId)));
            remnantIds.add(roll.id());
        }
        if (!moves.isEmpty()) {
            engine.post(moves, date);
            remnantIds.forEach(id -> rolls.markRemnant(id, Zone.REMNANT));
            log.info("event.action=roll.remnant invoiceId={} rolls={}", invoiceId, remnantIds);
        }
    }

    private BigDecimal threshold(VariantRef v, LocalDate date, long locationId) {
        return reference.setting("fabric.remnant-threshold-meters", date, locationId, v.categoryCode(), null)
                .map(n -> n.isNumber() ? n.decimalValue() : new BigDecimal(n.asString()))
                .orElse(BigDecimal.ONE);
    }

    /** sales.bill-abandoned: release each POS reservation (one transaction each, see the consumer). */
    boolean releaseForAbandonedBill(long reservationId) {
        return reservations.find(reservationId)
                .filter(r -> "POS_BILL_LINE".equals(r.sourceRefType()))
                .map(r -> reservations.endReservation(r, "RELEASED", "BILL_ABANDONED"))
                .orElse(false);
    }
}
