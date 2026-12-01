package com.tre.inventory.adjustment;

import com.tre.commons.api.PageResponse;
import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.numbering.DocumentNumberAllocator;
import com.tre.commons.reference.RefLocation;
import com.tre.commons.reference.ReferenceData;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.time.BusinessClock;
import com.tre.inventory.InventoryErrors;
import com.tre.inventory.adjustment.AdjustmentDtos.Adjustment;
import com.tre.inventory.adjustment.AdjustmentDtos.AdjustmentDetail;
import com.tre.inventory.adjustment.AdjustmentDtos.AdjustmentLine;
import com.tre.inventory.adjustment.AdjustmentDtos.CreateAdjustment;
import com.tre.inventory.adjustment.AdjustmentDtos.LineInput;
import com.tre.inventory.config.InventoryProperties;
import com.tre.inventory.event.InventoryEvents;
import com.tre.inventory.stock.CostService;
import com.tre.inventory.stock.Movement;
import com.tre.inventory.stock.Movement.Side;
import com.tre.inventory.stock.Movement.Source;
import com.tre.inventory.stock.Roll;
import com.tre.inventory.stock.RollService;
import com.tre.inventory.stock.StockEngine;
import com.tre.inventory.stock.StockEngine.Key;
import com.tre.inventory.stock.StockEngine.Posted;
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
import java.util.TreeSet;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stock adjustments (BR-INV-06). Raised as PENDING_APPROVAL; a second person approves, which posts the ledger rows
 * in the same transaction. Value above {@code inventory.adjustment.branch-limit} needs an approver with head office
 * access (inventory controller, director).
 */
@Service
class AdjustmentService {

    static final String SERVICE = "inventory-service";
    private final JdbcClient jdbc;
    private final StockEngine engine;
    private final CostService costs;
    private final RollService rolls;
    private final Variants variants;
    private final ReferenceData reference;
    private final DocumentNumberAllocator numbers;
    private final AuditWriter audit;
    private final InventoryEvents events;
    private final BusinessClock clock;
    private final InventoryProperties props;

    AdjustmentService(JdbcClient jdbc, StockEngine engine, CostService costs, RollService rolls, Variants variants, ReferenceData reference,
            DocumentNumberAllocator numbers, AuditWriter audit, InventoryEvents events, BusinessClock clock, InventoryProperties props) {
        this.jdbc = jdbc;
        this.engine = engine;
        this.costs = costs;
        this.rolls = rolls;
        this.variants = variants;
        this.reference = reference;
        this.numbers = numbers;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
        this.props = props;
    }

    @Transactional
    public AdjustmentDetail create(CreateAdjustment req) {
        CurrentUser.requireLocation(req.locationId());
        RefLocation loc = reference.requireActiveLocation(req.locationId());
        if (!loc.stockHolding() || loc.locationType().startsWith("VIRTUAL")) {
            throw BusinessException.unprocessable("INV-422-LOCATION-STOCK", loc.code() + " does not hold stock that can be adjusted.");
        }
        String reason = req.reasonCode().strip().toUpperCase();
        if (!props.adjustmentReasons().contains(reason)) {
            throw BusinessException.unprocessable("INV-422-REASON", "Reason " + reason + " is not an adjustment reason; use one of "
                    + String.join(", ", props.adjustmentReasons()) + ".");
        }
        String text = InventoryErrors.trim(req.reasonText());
        if (text == null && !props.adjustmentReasonsWithoutText().contains(reason)) {
            throw BusinessException.unprocessable("INV-422-REASON-TEXT", "Explain the " + reason + " adjustment.");
        }
        record Prepared(LineInput in, VariantRef v, Long rollId, BigDecimal unitCost, BigDecimal value) {
        }
        List<Prepared> prepared = new ArrayList<>();
        for (LineInput in : req.lines()) {
            VariantRef v = variants.require(in.variantId());
            if (in.quantity().stripTrailingZeros().scale() > v.uomDecimals()) {
                throw BusinessException.unprocessable("INV-422-QTY-DECIMALS", "Item " + v.skuCode() + " allows " + v.uomDecimals()
                        + " decimal places in " + v.stockUomCode() + ".");
            }
            Long rollId = null;
            if (v.rollTracked()) {
                if ("IN".equals(in.direction())) {
                    throw BusinessException.unprocessable("INV-422-ROLL-IN", "Roll fabric " + v.skuCode()
                            + " cannot be adjusted in; receive found rolls through a GRN or a transfer discrepancy (R1).");
                }
                if (in.rollBarcode() == null || in.rollBarcode().isBlank()) {
                    throw BusinessException.unprocessable("INV-422-ROLL-REQUIRED", "Scan the roll for " + v.skuCode() + ".");
                }
                Roll r = rolls.requireByBarcode(in.rollBarcode().strip());
                if (r.variantId() != v.variantId() || r.locationId() != req.locationId() || !r.zone().equals(in.zone())) {
                    throw BusinessException.unprocessable("INV-422-ROLL-PLACE", "Roll " + r.rollBarcode() + " is not " + v.skuCode() + " in "
                            + in.zone() + " at " + loc.code() + ".");
                }
                rollId = r.id();
            } else if (in.rollBarcode() != null && !in.rollBarcode().isBlank()) {
                throw BusinessException.unprocessable("INV-422-NOT-ROLL", "Item " + v.skuCode() + " is not roll fabric.");
            }
            BigDecimal cost;
            if ("IN".equals(in.direction()) && in.unitCost() != null) {
                cost = in.unitCost();
            } else {
                cost = costs.currentAverage(v.variantId());
                if ("IN".equals(in.direction()) && cost.signum() == 0) {
                    throw BusinessException.unprocessable("INV-422-COST-REQUIRED", "Item " + v.skuCode() + " has no cost yet; enter the unit cost.");
                }
            }
            prepared.add(new Prepared(in, v, rollId, cost, in.quantity().multiply(cost).setScale(2, RoundingMode.HALF_UP)));
        }
        BigDecimal net = prepared.stream().map(p -> "IN".equals(p.in().direction()) ? p.value() : p.value().negate())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        String fy = BusinessClock.fyCode(clock.businessDate());
        String number = numbers.next("ADJUSTMENT", loc.locationId(), loc.code(), fy, "A");
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO stock_adjustment (adjustment_number, fy_code, location_id, reason_code, reason_text, status, net_value, requested_by)"
                        + " VALUES (?,?,?,?,?, 'PENDING_APPROVAL', ?, ?)")
                .params(number, fy, req.locationId(), reason, text, net, CurrentUser.id()).update(keys, "id");
        long id = keys.getKey().longValue();
        int no = 0;
        for (Prepared p : prepared) {
            jdbc.sql("INSERT INTO stock_adjustment_line (stock_adjustment_id, line_no, variant_id, roll_id, zone, direction, quantity, unit_cost,"
                            + " line_value) VALUES (?,?,?,?,?,?,?,?,?)")
                    .params(id, ++no, p.v().variantId(), p.rollId(), p.in().zone(), p.in().direction(), p.in().quantity(), p.unitCost(), p.value())
                    .update();
        }
        audit.record("ADJUSTMENT_REQUESTED", "STOCK_ADJUSTMENT", id, req.locationId(), reason, text, null);
        return detail(id);
    }

    @Transactional
    public AdjustmentDetail approve(long id, int version) {
        Adjustment a = lock(id);
        CurrentUser.requireLocation(a.locationId());
        check(a, version);
        CurrentUser.requireDifferentFrom(a.requestedBy(), "INV-403-SOD", "You raised this adjustment; another person must approve it.");
        List<AdjustmentLine> lines = lines(id);
        BigDecimal gross = gross(lines);
        LocalDate today = clock.businessDate();
        BigDecimal limit = reference.setting("inventory.adjustment.branch-limit", today, a.locationId(), null, null)
                .map(n -> n.isNumber() ? n.decimalValue() : new BigDecimal(n.asString())).orElse(BigDecimal.ZERO);
        long ho = reference.locationByType("HEAD_OFFICE").map(RefLocation::locationId).orElse(-1L);
        if (gross.compareTo(limit) > 0 && !CurrentUser.canAccessLocation(ho)) {
            throw BusinessException.forbidden("INV-403-ADJUST-LIMIT", "This adjustment moves Rs " + gross.toPlainString() + " of stock, above the Rs "
                    + limit.toPlainString() + " location limit (BR-INV-06). An inventory controller or director must approve it.");
        }
        // Lock order: balances, then rolls; roll lengths are checked under the lock before posting.
        TreeSet<Key> keys = new TreeSet<>();
        lines.forEach(l -> keys.add(new Key(l.variantId(), a.locationId(), l.zone())));
        engine.lock(keys);
        Map<Long, Roll> locked = rolls.lock(lines.stream().filter(l -> l.rollId() != null).map(AdjustmentLine::rollId).distinct().toList());
        Map<Long, BigDecimal> rollUse = new HashMap<>();
        for (AdjustmentLine l : lines) {
            if (l.rollId() == null) {
                continue;
            }
            Roll r = locked.get(l.rollId());
            BigDecimal use = rollUse.merge(r.id(), l.quantity(), BigDecimal::add);
            if (r.locationId() != a.locationId() || !r.zone().equals(l.zone()) || r.availableLength().compareTo(use) < 0) {
                throw BusinessException.conflict("INV-409-ROLL-SHORT", "Roll " + r.rollBarcode() + " no longer has "
                        + use.stripTrailingZeros().toPlainString() + " free in " + l.zone() + ".");
            }
        }
        List<Movement> moves = new ArrayList<>();
        for (AdjustmentLine l : lines) {
            VariantRef v = variants.require(l.variantId());
            Side side = new Side(a.locationId(), l.zone());
            boolean in = "IN".equals(l.direction());
            moves.add(Movement.of(in ? "ADJUSTMENT_IN" : "ADJUSTMENT_OUT", l.variantId(), l.rollId(), l.quantity(), v.stockUomCode(),
                    in ? null : side, in ? side : null, in ? l.unitCost() : null,
                    new Source(SERVICE, "STOCK_ADJUSTMENT", id, a.adjustmentNumber(), l.id(), 0, null)));
        }
        List<Posted> posted = engine.post(moves, today);
        BigDecimal net = BigDecimal.ZERO;
        List<Map<String, Object>> eventLines = new ArrayList<>();
        for (int i = 0; i < posted.size(); i++) {
            AdjustmentLine l = lines.get(i);
            Posted ps = posted.get(i);
            if (l.rollId() != null) {
                rolls.consume(l.rollId(), l.quantity(), BigDecimal.ZERO);
            }
            jdbc.sql("UPDATE stock_adjustment_line SET unit_cost=?, line_value=? WHERE id=?").params(ps.unitCost(), ps.value(), l.id()).update();
            net = net.add("IN".equals(l.direction()) ? ps.value() : ps.value().negate());
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("variantId", l.variantId());
            e.put("zone", l.zone());
            e.put("direction", l.direction());
            e.put("quantity", l.quantity().toPlainString());
            e.put("unitCost", ps.unitCost().toPlainString());
            e.put("value", ps.value().toPlainString());
            eventLines.add(e);
        }
        jdbc.sql("UPDATE stock_adjustment SET status='POSTED', approved_by=?, approved_at=NOW(6), posted_at=NOW(6), net_value=?, version=version+1"
                + " WHERE id=?").params(CurrentUser.id(), net, id).update();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sourceType", "STOCK_ADJUSTMENT");
        payload.put("sourceId", id);
        payload.put("sourceNumber", a.adjustmentNumber());
        payload.put("locationId", a.locationId());
        payload.put("reasonCode", a.reasonCode());
        payload.put("netValue", net.toPlainString());
        payload.put("lines", eventLines);
        events.publish(InventoryEvents.STOCK_ADJUSTED, "StockAdjustment", id, payload);
        audit.record("ADJUSTMENT_POSTED", "STOCK_ADJUSTMENT", id, a.locationId());
        return detail(id);
    }

    @Transactional
    public AdjustmentDetail reject(long id, int version, String comment) {
        Adjustment a = lock(id);
        CurrentUser.requireLocation(a.locationId());
        check(a, version);
        if (comment == null || comment.isBlank()) {
            throw BusinessException.unprocessable("INV-422-COMMENT", "Say why the adjustment is rejected.");
        }
        CurrentUser.requireDifferentFrom(a.requestedBy(), "INV-403-SOD", "You raised this adjustment; another person must decide it.");
        jdbc.sql("UPDATE stock_adjustment SET status='REJECTED', version=version+1 WHERE id=?").param(id).update();
        audit.record("ADJUSTMENT_REJECTED", "STOCK_ADJUSTMENT", id, a.locationId(), null, comment, null);
        return detail(id);
    }

    private static void check(Adjustment a, int version) {
        if (a.version() != version) {
            throw InventoryErrors.stale("Adjustment " + a.adjustmentNumber());
        }
        if (!"PENDING_APPROVAL".equals(a.status())) {
            throw BusinessException.conflict("INV-409-ADJUSTMENT-STATUS", "Adjustment " + a.adjustmentNumber() + " is " + a.status() + ".");
        }
    }

    private static BigDecimal gross(List<AdjustmentLine> lines) {
        return lines.stream().map(AdjustmentLine::lineValue).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private Adjustment lock(long id) {
        return jdbc.sql("SELECT " + Adjustment.COLUMNS + " FROM stock_adjustment WHERE id=? FOR UPDATE").param(id).query(Adjustment.class)
                .optional().orElseThrow(() -> BusinessException.notFound("INV-404-ADJUSTMENT", "Adjustment " + id + " was not found."));
    }

    private List<AdjustmentLine> lines(long id) {
        return jdbc.sql("SELECT l.id, l.line_no, l.variant_id, v.sku_code, l.roll_id, f.roll_barcode, l.zone, l.direction, l.quantity, l.unit_cost,"
                        + " l.line_value FROM stock_adjustment_line l JOIN ref_variant v ON v.variant_id = l.variant_id"
                        + " LEFT JOIN fabric_roll f ON f.id = l.roll_id WHERE l.stock_adjustment_id=? ORDER BY l.line_no")
                .param(id).query(AdjustmentLine.class).list();
    }

    AdjustmentDetail detail(long id) {
        Adjustment a = jdbc.sql("SELECT " + Adjustment.COLUMNS + " FROM stock_adjustment WHERE id=?").param(id).query(Adjustment.class)
                .optional().orElseThrow(() -> BusinessException.notFound("INV-404-ADJUSTMENT", "Adjustment " + id + " was not found."));
        CurrentUser.requireLocation(a.locationId());
        List<AdjustmentLine> lines = lines(id);
        return new AdjustmentDetail(a, lines, gross(lines));
    }

    PageResponse<Adjustment> search(Long locationId, String status, int page, int size) {
        int s = Math.min(Math.max(size, 1), 200);
        int p = Math.max(page, 0);
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        Map<String, Object> params = new HashMap<>();
        if (locationId != null) {
            CurrentUser.requireLocation(locationId);
            where.append(" AND location_id = :loc");
            params.put("loc", locationId);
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
            where.append(" AND location_id IN (:scope)");
            params.put("scope", scope);
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM stock_adjustment" + where).params(params).query(Long.class).single();
        List<Adjustment> rows = jdbc.sql("SELECT " + Adjustment.COLUMNS + " FROM stock_adjustment" + where
                + " ORDER BY id DESC LIMIT :lim OFFSET :off").params(params).param("lim", s).param("off", p * s).query(Adjustment.class).list();
        return PageResponse.of(rows, p, s, total);
    }
}
