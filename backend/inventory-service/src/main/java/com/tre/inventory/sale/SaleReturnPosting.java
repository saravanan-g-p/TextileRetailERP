package com.tre.inventory.sale;

import com.tre.commons.messaging.EventEnvelope;
import com.tre.inventory.event.InventoryEvents;
import com.tre.inventory.stock.CostService;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Stock coming back from customers.
 * <ul>
 *   <li>{@code sales.return-posted.v1} {@code {returnId, returnNumber, locationId, businessDate, lines: [{returnLineId,
 *       originalInvoiceLineId?, variantId, quantity, targetZone}]}}: each line is received as SALE_RETURN into its zone
 *       (RETURNS, DAMAGED or REJECTED) at the cost of the original sale issue, or at the current average when there is
 *       none. Returned fabric comes back as loose length in a non-saleable zone (cut pieces never rejoin a roll).
 *       Answer: {@code inventory.stock-received} with sourceType SALE_RETURN.</li>
 *   <li>{@code sales.invoice-voided.v1} {@code {invoiceId, invoiceNumber, locationId, businessDate}}: every SALE_ISSUE of
 *       the invoice is put back (SALE_VOID_RETURN) to where it came from, at the same cost; cut lengths go back onto
 *       their roll. Answer: {@code inventory.stock-received} with sourceType SALE_VOID.</li>
 * </ul>
 */
@Component
class SaleReturnPosting {

    private static final Logger log = LoggerFactory.getLogger(SaleReturnPosting.class);
    private static final Set<String> RETURN_ZONES = Set.of(Zone.RETURNS, Zone.DAMAGED, Zone.REJECTED);

    private final JdbcClient jdbc;
    private final StockEngine engine;
    private final RollService rolls;
    private final CostService costs;
    private final Variants variants;
    private final InventoryEvents events;

    SaleReturnPosting(JdbcClient jdbc, StockEngine engine, RollService rolls, CostService costs, Variants variants,
            InventoryEvents events) {
        this.jdbc = jdbc;
        this.engine = engine;
        this.rolls = rolls;
        this.costs = costs;
        this.variants = variants;
        this.events = events;
    }

    void postReturn(EventEnvelope event) {
        JsonNode p = event.payload();
        long returnId = p.get("returnId").asLong();
        String number = p.get("returnNumber").asString();
        long locationId = p.get("locationId").asLong();
        LocalDate date = LocalDate.parse(p.get("businessDate").asString());
        List<Movement> moves = new ArrayList<>();
        for (JsonNode n : p.path("lines")) {
            VariantRef v = variants.require(n.get("variantId").asLong());
            String zone = n.get("targetZone").asString();
            if (!RETURN_ZONES.contains(zone)) {
                throw new IllegalArgumentException("Return zone " + zone + " is not allowed");
            }
            BigDecimal qty = new BigDecimal(n.get("quantity").asString());
            BigDecimal cost = null;
            if (n.hasNonNull("originalInvoiceLineId")) {
                cost = jdbc.sql("SELECT unit_cost FROM stock_ledger WHERE source_doc_type=? AND source_line_id=? AND movement_type='SALE_ISSUE'"
                                + " ORDER BY id LIMIT 1")
                        .params(SalePosting.DOC, n.get("originalInvoiceLineId").asLong()).query(BigDecimal.class).optional().orElse(null);
            }
            if (cost == null) {
                cost = costs.currentAverage(v.variantId());
            }
            moves.add(Movement.of("SALE_RETURN", v.variantId(), null, qty, v.stockUomCode(), null, new Side(locationId, zone), cost,
                    new Source(SalePosting.SERVICE, "SALES_RETURN", returnId, number, n.get("returnLineId").asLong(), 0, event.eventId())));
        }
        List<Posted> posted = engine.post(moves, date);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sourceType", "SALE_RETURN");
        out.put("sourceId", returnId);
        out.put("sourceNumber", number);
        out.put("ledgerIds", posted.stream().map(Posted::ledgerId).toList());
        events.publish(InventoryEvents.STOCK_RECEIVED, "SalesReturn", returnId, out);
        log.info("event.action=sale-return.posted returnId={} lines={}", returnId, posted.size());
    }

    private record Issue(long id, long variantId, Long rollId, BigDecimal quantity, String fromZone, BigDecimal unitCost,
            long sourceLineId, String stockUomCode) {
    }

    void postVoid(EventEnvelope event) {
        JsonNode p = event.payload();
        long invoiceId = p.get("invoiceId").asLong();
        String number = p.get("invoiceNumber").asString();
        long locationId = p.get("locationId").asLong();
        LocalDate date = LocalDate.parse(p.get("businessDate").asString());
        List<Issue> issues = jdbc.sql("SELECT id, variant_id, roll_id, quantity, from_zone, unit_cost, source_line_id, stock_uom_code"
                        + " FROM stock_ledger WHERE source_doc_type=? AND source_doc_id=? AND movement_type='SALE_ISSUE' ORDER BY id")
                .params(SalePosting.DOC, invoiceId).query(Issue.class).list();
        List<Movement> moves = new ArrayList<>();
        for (Issue i : issues) {
            String zone = i.fromZone();
            if (i.rollId() != null) {
                // the roll may have become a remnant after the cut; the length goes back where the roll is now
                zone = jdbc.sql("SELECT zone FROM fabric_roll WHERE id=?").param(i.rollId()).query(String.class).single();
            }
            moves.add(Movement.of("SALE_VOID_RETURN", i.variantId(), i.rollId(), i.quantity(), i.stockUomCode(), null,
                    new Side(locationId, zone), i.unitCost(),
                    new Source(SalePosting.SERVICE, "SALES_INVOICE_VOID", invoiceId, number, i.sourceLineId(), 0, event.eventId())));
        }
        List<Posted> posted = moves.isEmpty() ? List.of() : engine.post(moves, date);
        for (Issue i : issues) {
            if (i.rollId() != null) {
                rolls.restore(i.rollId(), i.quantity());
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sourceType", "SALE_VOID");
        out.put("sourceId", invoiceId);
        out.put("sourceNumber", number);
        out.put("ledgerIds", posted.stream().map(Posted::ledgerId).toList());
        events.publish(InventoryEvents.STOCK_RECEIVED, "SalesInvoice", invoiceId, out);
        log.info("event.action=sale-void.reversed invoiceId={} lines={}", invoiceId, posted.size());
    }
}
