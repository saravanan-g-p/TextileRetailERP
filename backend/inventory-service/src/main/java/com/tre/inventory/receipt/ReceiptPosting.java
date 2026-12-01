package com.tre.inventory.receipt;

import com.tre.commons.error.BusinessException;
import com.tre.commons.messaging.EventEnvelope;
import com.tre.commons.reference.RefLocation;
import com.tre.commons.reference.ReferenceData;
import com.tre.commons.time.BusinessClock;
import com.tre.inventory.event.InventoryEvents;
import com.tre.inventory.stock.Movement;
import com.tre.inventory.stock.Movement.Side;
import com.tre.inventory.stock.Movement.Source;
import com.tre.inventory.stock.RollService;
import com.tre.inventory.stock.StockEngine;
import com.tre.inventory.stock.StockEngine.Posted;
import com.tre.inventory.stock.Zone;
import com.tre.inventory.variant.VariantRef;
import com.tre.inventory.variant.Variants;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Saga A step 2 (architecture 03): GRN to stock, and QC release. Business failures (unknown item, closed location)
 * throw {@link BusinessException}; the consumer turns them into a rejection event instead of retrying.
 */
@Component
class ReceiptPosting {

    static final String SERVICE = "purchase-service";

    private final JdbcClient jdbc;
    private final StockEngine engine;
    private final RollService rolls;
    private final Variants variants;
    private final ReferenceData reference;
    private final InventoryEvents events;
    private final BusinessClock clock;

    ReceiptPosting(JdbcClient jdbc, StockEngine engine, RollService rolls, Variants variants, ReferenceData reference,
            InventoryEvents events, BusinessClock clock) {
        this.jdbc = jdbc;
        this.engine = engine;
        this.rolls = rolls;
        this.variants = variants;
        this.reference = reference;
        this.events = events;
        this.clock = clock;
    }

    /** Posts the GRN, or (when it was already posted, e.g. purchase re-sent it) only repeats the confirmation. */
    @Transactional(propagation = Propagation.MANDATORY)
    void postGrn(EventEnvelope event) {
        JsonNode p = event.payload();
        long grnId = p.get("grnId").asLong();
        List<Long> existing = jdbc.sql("SELECT id FROM stock_ledger WHERE source_doc_type='GRN' AND source_doc_id=? AND movement_type='GRN_RECEIPT'")
                .param(grnId).query(Long.class).list();
        if (!existing.isEmpty()) {
            confirm(grnId, existing, jdbc.sql("SELECT id FROM fabric_roll WHERE source_type='GRN' AND source_doc_id=?").param(grnId)
                    .query(Long.class).list());
            return;
        }
        long locationId = p.get("locationId").asLong();
        RefLocation loc = reference.requireActiveLocation(locationId);
        if (!loc.stockHolding()) {
            throw BusinessException.unprocessable("INV-422-LOCATION-STOCK", loc.code() + " does not hold stock.");
        }
        String number = p.get("grnNumber").asString();
        LocalDate businessDate = LocalDate.parse(p.get("receivedDate").asString());
        LocalDateTime receivedAt = LocalDateTime.now(ZoneOffset.UTC);
        List<Movement> moves = new ArrayList<>();
        List<Long> rollIds = new ArrayList<>();
        for (JsonNode line : p.get("lines")) {
            long variantId = line.get("variantId").asLong();
            VariantRef v = variants.require(variantId);
            String zone = line.get("zone").asString();
            if (!Zone.SALEABLE.equals(zone) && !Zone.QC_HOLD.equals(zone)) {
                throw BusinessException.unprocessable("INV-422-ZONE", "A goods receipt goes to SALEABLE or QC_HOLD, not " + zone + ".");
            }
            BigDecimal unitCost = new BigDecimal(line.get("unitCost").asString());
            long lineId = line.get("grnLineId").asLong();
            Source src = new Source(SERVICE, "GRN", grnId, number, lineId, 0, event.eventId());
            Side to = new Side(locationId, zone);
            JsonNode rollNodes = line.path("rolls");
            if (v.rollTracked()) {
                if (rollNodes.isEmpty()) {
                    throw BusinessException.unprocessable("INV-422-ROLLS", "Item " + v.skuCode() + " is roll fabric but the receipt has no rolls.");
                }
                int seq = 0;
                for (JsonNode r : rollNodes) {
                    seq++;
                    BigDecimal length = new BigDecimal(r.get("length").asString());
                    long rollId = rolls.create(r.get("rollBarcode").asString(), variantId, null, "GRN", grnId, locationId, zone, length,
                            unitCost, receivedAt);
                    rollIds.add(rollId);
                    moves.add(Movement.of("GRN_RECEIPT", variantId, rollId, length, v.stockUomCode(), null, to, unitCost,
                            new Source(SERVICE, "GRN", grnId, number, lineId, seq, event.eventId())));
                }
            } else {
                if (!rollNodes.isEmpty()) {
                    throw BusinessException.unprocessable("INV-422-NOT-ROLL", "Item " + v.skuCode() + " is not roll fabric but the receipt has rolls.");
                }
                moves.add(Movement.of("GRN_RECEIPT", variantId, null, new BigDecimal(line.get("quantity").asString()), v.stockUomCode(),
                        null, to, unitCost, src));
            }
        }
        List<Posted> posted = engine.post(moves, businessDate);
        confirm(grnId, posted.stream().map(Posted::ledgerId).toList(), rollIds);
    }

    private void confirm(long grnId, List<Long> ledgerIds, List<Long> rollIds) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sourceType", "GRN");
        payload.put("sourceId", grnId);
        payload.put("ledgerIds", ledgerIds);
        payload.put("rollIds", rollIds);
        events.publish(InventoryEvents.STOCK_RECEIVED, "goods_receipt", grnId, payload);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void reject(long grnId, String reasonCode, String detail) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sourceType", "GRN");
        payload.put("sourceId", grnId);
        payload.put("reasonCode", reasonCode);
        payload.put("reason", detail);
        events.publish(InventoryEvents.STOCK_RECEIPT_REJECTED, "goods_receipt", grnId, payload);
    }

    /** QC_HOLD to SALEABLE (accepted) or REJECTED. Rolls move whole. */
    @Transactional(propagation = Propagation.MANDATORY)
    void postQc(EventEnvelope event) {
        JsonNode p = event.payload();
        long qcId = p.get("qcInspectionId").asLong();
        long locationId = p.get("locationId").asLong();
        String number = p.get("qcNumber").asString();
        Side hold = new Side(locationId, Zone.QC_HOLD);
        Side ok = new Side(locationId, Zone.SALEABLE);
        Side bad = new Side(locationId, Zone.REJECTED);
        List<Movement> moves = new ArrayList<>();
        Map<Long, String> rollZones = new LinkedHashMap<>();
        for (JsonNode line : p.get("lines")) {
            long variantId = line.get("variantId").asLong();
            VariantRef v = variants.require(variantId);
            long lineId = line.get("grnLineId").asLong();
            JsonNode rollNodes = line.path("rolls");
            if (!rollNodes.isEmpty()) {
                int seq = 0;
                for (JsonNode r : rollNodes) {
                    seq++;
                    var roll = rolls.requireByBarcode(r.get("rollBarcode").asString());
                    if (roll.locationId() != locationId || !Zone.QC_HOLD.equals(roll.zone())) {
                        throw BusinessException.conflict("INV-409-ROLL-NOT-IN-QC", "Roll " + roll.rollBarcode() + " is not in QC hold at this location.");
                    }
                    boolean accepted = r.get("accepted").asBoolean();
                    moves.add(Movement.of(accepted ? "QC_ACCEPT" : "QC_REJECT", variantId, roll.id(), roll.remainingLength(), v.stockUomCode(),
                            hold, accepted ? ok : bad, null, new Source(SERVICE, "QC", qcId, number, lineId, seq, event.eventId())));
                    rollZones.put(roll.id(), accepted ? Zone.SALEABLE : Zone.REJECTED);
                }
            } else {
                BigDecimal acc = new BigDecimal(line.get("acceptedQty").asString());
                BigDecimal rej = new BigDecimal(line.get("rejectedQty").asString());
                if (acc.signum() > 0) {
                    moves.add(Movement.of("QC_ACCEPT", variantId, null, acc, v.stockUomCode(), hold, ok, null,
                            new Source(SERVICE, "QC", qcId, number, lineId, 0, event.eventId())));
                }
                if (rej.signum() > 0) {
                    moves.add(Movement.of("QC_REJECT", variantId, null, rej, v.stockUomCode(), hold, bad, null,
                            new Source(SERVICE, "QC", qcId, number, lineId, 0, event.eventId())));
                }
            }
        }
        engine.post(moves, clock.businessDate());
        rolls.lock(rollZones.keySet());
        rollZones.forEach((id, zone) -> rolls.move(id, locationId, zone));
    }
}
