package com.tre.purchase.receipt;

import static com.tre.purchase.PurchaseErrors.trim;

import com.tre.commons.api.PageResponse;
import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.numbering.DocumentNumberAllocator;
import com.tre.commons.reference.RefLocation;
import com.tre.commons.reference.ReferenceData;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.time.BusinessClock;
import com.tre.purchase.event.PurchaseEvents;
import com.tre.purchase.order.OrderDtos.OrderLine;
import com.tre.purchase.order.OrderDtos.PurchaseOrder;
import com.tre.purchase.order.OrderService;
import com.tre.purchase.receipt.ReceiptDtos.Grn;
import com.tre.purchase.receipt.ReceiptDtos.GrnDetail;
import com.tre.purchase.receipt.ReceiptDtos.GrnLine;
import com.tre.purchase.receipt.ReceiptDtos.GrnRequest;
import com.tre.purchase.receipt.ReceiptDtos.LineInput;
import com.tre.purchase.receipt.ReceiptDtos.Roll;
import com.tre.purchase.receipt.ReceiptDtos.RollInput;
import com.tre.purchase.remote.CatalogClient.Variant;
import com.tre.purchase.remote.Remote;
import com.tre.purchase.vendor.VendorService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Goods receipt against an approved PO, recorded and posted in one step (the screen keeps the draft locally).
 * Posted GRNs are never edited. Stock is added by inventory-service from the grn-posted event; this service tracks
 * the outcome in {@code stock_status}.
 */
@Service
public class GrnService {

    static final String DOC_TYPE = "GRN";

    private final JdbcClient jdbc;
    private final AuditWriter audit;
    private final ReferenceData reference;
    private final DocumentNumberAllocator numbers;
    private final BusinessClock clock;
    private final OrderService orders;
    private final VendorService vendors;
    private final Remote remote;
    private final PurchaseEvents events;

    GrnService(JdbcClient jdbc, AuditWriter audit, ReferenceData reference, DocumentNumberAllocator numbers, BusinessClock clock,
            OrderService orders, VendorService vendors, Remote remote, PurchaseEvents events) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.reference = reference;
        this.numbers = numbers;
        this.clock = clock;
        this.orders = orders;
        this.vendors = vendors;
        this.remote = remote;
        this.events = events;
    }

    // ---------------------------------------------------------------- reads

    public PageResponse<Grn> search(Long locationId, Long purchaseOrderId, String stockStatus, String qcStatus, LocalDate from,
            LocalDate to, int page, int size) {
        int s = Math.min(Math.max(size, 1), 200);
        int p = Math.max(page, 0);
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        Map<String, Object> params = new HashMap<>();
        if (locationId != null) {
            CurrentUser.requireLocation(locationId);
            where.append(" AND location_id = :loc");
            params.put("loc", locationId);
        }
        java.util.Collection<Long> scope = CurrentUser.locationFilter();
        if (scope != null) {
            if (scope.isEmpty()) {
                return PageResponse.of(List.of(), p, s, 0);
            }
            where.append(" AND location_id IN (:scope)");
            params.put("scope", scope);
        }
        if (purchaseOrderId != null) {
            where.append(" AND purchase_order_id = :po");
            params.put("po", purchaseOrderId);
        }
        if (stockStatus != null && !stockStatus.isBlank()) {
            where.append(" AND stock_status = :ss");
            params.put("ss", stockStatus);
        }
        if (qcStatus != null && !qcStatus.isBlank()) {
            where.append(" AND qc_status = :qs");
            params.put("qs", qcStatus);
        }
        if (from != null) {
            where.append(" AND received_date >= :from");
            params.put("from", from);
        }
        if (to != null) {
            where.append(" AND received_date <= :to");
            params.put("to", to);
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM goods_receipt" + where).params(params).query(Long.class).single();
        params.put("limit", s);
        params.put("offset", p * s);
        List<Grn> rows = jdbc.sql("SELECT " + Grn.COLUMNS + " FROM goods_receipt" + where
                + " ORDER BY received_date DESC, id DESC LIMIT :limit OFFSET :offset").params(params).query(Grn.class).list();
        return PageResponse.of(rows, p, s, total);
    }

    public Grn grn(long id) {
        Grn g = jdbc.sql("SELECT " + Grn.COLUMNS + " FROM goods_receipt WHERE id=?").param(id).query(Grn.class).optional()
                .orElseThrow(() -> BusinessException.notFound("PUR-404-GRN", "Goods receipt " + id + " was not found."));
        if (!CurrentUser.canAccessLocation(g.locationId())) {
            throw BusinessException.notFound("PUR-404-GRN", "Goods receipt " + id + " was not found.");
        }
        return g;
    }

    public List<GrnLine> lines(long grnId) {
        return jdbc.sql("SELECT " + GrnLine.COLUMNS + " FROM goods_receipt_line WHERE goods_receipt_id=? ORDER BY line_no")
                .param(grnId).query(GrnLine.class).list();
    }

    public List<Roll> rolls(long grnId) {
        return jdbc.sql("SELECT r.id, r.goods_receipt_line_id, r.roll_seq, r.roll_barcode, r.vendor_roll_ref, r.labelled_length,"
                        + " r.measured_length, r.width_cm, r.remarks FROM goods_receipt_roll r JOIN goods_receipt_line l"
                        + " ON l.id = r.goods_receipt_line_id WHERE l.goods_receipt_id=? ORDER BY r.roll_seq")
                .param(grnId).query(Roll.class).list();
    }

    public GrnDetail detail(long id) {
        Grn g = grn(id);
        String poNumber = jdbc.sql("SELECT po_number FROM purchase_order WHERE id=?").param(g.purchaseOrderId()).query(String.class).single();
        return new GrnDetail(g, poNumber, vendors.vendor(g.vendorId()).legalName(), lines(id), rolls(id));
    }

    // ---------------------------------------------------------------- post

    private record Planned(OrderLine poLine, Variant variant, BigDecimal txnQty, BigDecimal stockQty, BigDecimal unitCost,
            String zone, List<RollInput> rolls) {
    }

    @Transactional
    public GrnDetail post(GrnRequest r) {
        LocalDate today = clock.businessDate();
        LocalDate receivedDate = r.receivedDate() == null ? today : r.receivedDate();
        if (receivedDate.isAfter(today)) {
            throw BusinessException.unprocessable("PUR-422-GRN-DATE", "Goods cannot be received on a future date.");
        }
        RefLocation location = reference.requireActiveLocation(r.locationId());
        CurrentUser.requireLocation(location.locationId());
        remote.requireOpenPeriod(receivedDate);
        Map<Long, Variant> variants = remote.variants(orders.lines(r.purchaseOrderId()).stream().map(OrderLine::variantId).toList());

        PurchaseOrder po = orders.lockForReceipt(r.purchaseOrderId());
        if (po.shipToLocationId() != location.locationId()) {
            throw BusinessException.unprocessable("PUR-422-GRN-LOCATION",
                    "Purchase order " + po.poNumber() + " is for delivery to another location; receive it there.");
        }
        Map<Long, OrderLine> poLines = orders.lines(po.id()).stream().collect(Collectors.toMap(OrderLine::id, Function.identity()));
        boolean mayAcceptRollVariance = CurrentUser.has("PURCHASE_OVER_RECEIPT_APPROVE");
        Set<Long> seen = new HashSet<>();
        List<Planned> plan = new ArrayList<>();
        for (LineInput in : r.lines()) {
            OrderLine pl = poLines.get(in.purchaseOrderLineId());
            if (pl == null) {
                throw BusinessException.unprocessable("PUR-422-GRN-PO-LINE", "Line " + in.purchaseOrderLineId() + " is not on order " + po.poNumber() + ".");
            }
            if (!seen.add(pl.id())) {
                throw BusinessException.unprocessable("PUR-422-GRN-DUPLICATE-LINE", "Order line " + pl.lineNo() + " appears twice in this receipt.");
            }
            if (!"OPEN".equals(pl.status()) && !"PARTIALLY_RECEIVED".equals(pl.status())) {
                throw BusinessException.unprocessable("PUR-422-GRN-LINE-CLOSED", "Order line " + pl.lineNo() + " is " + pl.status() + ".");
            }
            Variant v = variants.get(pl.variantId());
            BigDecimal txnQty;
            BigDecimal stockQty;
            List<RollInput> rolls = in.rolls() == null ? List.of() : in.rolls();
            if (v.rollTracked()) {
                if (rolls.isEmpty()) {
                    throw BusinessException.unprocessable("PUR-422-GRN-ROLLS", "Line " + pl.lineNo() + " is roll fabric: enter each roll with its length.");
                }
                List<String> outOfTolerance = new ArrayList<>();
                for (int i = 0; i < rolls.size(); i++) {
                    RollInput roll = rolls.get(i);
                    if (!RollRules.withinTolerance(roll.labelledLength(), roll.measuredLength(), pl.overReceiptTolerancePct())) {
                        boolean accepted = mayAcceptRollVariance && trim(roll.remarks()) != null;
                        if (!accepted) {
                            outOfTolerance.add("roll " + (i + 1) + " labelled " + roll.labelledLength().toPlainString() + " m, measured "
                                    + roll.measuredLength().toPlainString() + " m ("
                                    + RollRules.variancePercent(roll.labelledLength(), roll.measuredLength()).toPlainString() + " %)");
                        }
                    }
                }
                if (!outOfTolerance.isEmpty()) {
                    throw BusinessException.unprocessable("PUR-422-ROLL-TOLERANCE", "Line " + pl.lineNo() + ": length differs by more than "
                            + pl.overReceiptTolerancePct().toPlainString() + " % on " + String.join("; ", outOfTolerance)
                            + ". Re-measure, or a user allowed to approve receipt variances can accept it with a remark (BR-FAB-01).");
                }
                stockQty = rolls.stream().map(RollInput::measuredLength).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(3, RoundingMode.HALF_UP);
                if (in.receivedTxnQty() != null && in.receivedTxnQty().compareTo(stockQty) != 0) {
                    throw BusinessException.unprocessable("PUR-422-GRN-ROLL-TOTAL", "Line " + pl.lineNo() + ": the received quantity "
                            + in.receivedTxnQty().toPlainString() + " does not equal the measured roll total " + stockQty.toPlainString() + ".");
                }
                txnQty = stockQty;
            } else {
                if (!rolls.isEmpty()) {
                    throw BusinessException.unprocessable("PUR-422-GRN-NOT-ROLL", "Line " + pl.lineNo() + " is not roll fabric; enter a quantity, not rolls.");
                }
                if (in.receivedTxnQty() == null) {
                    throw BusinessException.unprocessable("PUR-422-GRN-QTY", "Line " + pl.lineNo() + ": enter the quantity received.");
                }
                txnQty = in.receivedTxnQty();
                stockQty = txnQty.multiply(pl.conversionFactor()).setScale(3, RoundingMode.HALF_UP);
                if (v.uomDecimals() == 0 && stockQty.stripTrailingZeros().scale() > 0) {
                    throw BusinessException.unprocessable("PUR-422-GRN-QTY-WHOLE", "Line " + pl.lineNo() + " is counted in whole " + pl.stockUomCode() + ".");
                }
            }
            BigDecimal after = pl.receivedStockQty().add(stockQty);
            if (after.compareTo(pl.receivableLimit()) > 0) {
                throw BusinessException.unprocessable("PUR-422-OVER-RECEIPT", "Line " + pl.lineNo() + ": receiving " + stockQty.toPlainString()
                        + " " + pl.stockUomCode() + " would bring the total to " + after.toPlainString() + ", above the allowed "
                        + pl.receivableLimit().toPlainString() + " (ordered " + pl.stockQty().toPlainString() + " + "
                        + pl.overReceiptTolerancePct().toPlainString() + " % tolerance, BR-PUR-01). Receive only the allowed quantity.");
            }
            BigDecimal unitCost = pl.taxableValue().divide(pl.stockQty(), 4, RoundingMode.HALF_UP);
            plan.add(new Planned(pl, v, txnQty, stockQty, unitCost, v.qcRequired() ? "QC_HOLD" : "SALEABLE", rolls));
        }
        boolean needsQc = plan.stream().anyMatch(x -> "QC_HOLD".equals(x.zone()));
        String fy = BusinessClock.fyCode(receivedDate);
        String number = numbers.next(DOC_TYPE, location.locationId(), location.code(), fy, "G");
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO goods_receipt (grn_number, fy_code, location_id, vendor_id, purchase_order_id, vendor_challan_no,"
                        + " vendor_challan_date, vendor_invoice_no, vehicle_no, received_date, status, stock_status, qc_status, posted_at,"
                        + " posted_by, created_by, updated_by) VALUES (?,?,?,?,?,?,?,?,?,?,'POSTED','PENDING',?,UTC_TIMESTAMP(6),?,?,?)")
                .params(number, fy, location.locationId(), po.vendorId(), po.id(), trim(r.vendorChallanNo()), r.vendorChallanDate(),
                        trim(r.vendorInvoiceNo()), trim(r.vehicleNo()), receivedDate, needsQc ? "PENDING" : "NOT_REQUIRED",
                        CurrentUser.id(), CurrentUser.id(), CurrentUser.id())
                .update(keys, "id");
        long grnId = keys.getKey().longValue();
        Map<Long, BigDecimal> receivedByPoLine = new LinkedHashMap<>();
        int lineNo = 0;
        int rollSeq = 0;
        for (Planned x : plan) {
            lineNo++;
            GeneratedKeyHolder lineKey = new GeneratedKeyHolder();
            boolean saleable = "SALEABLE".equals(x.zone());
            jdbc.sql("INSERT INTO goods_receipt_line (goods_receipt_id, line_no, purchase_order_line_id, variant_id, txn_uom_code,"
                            + " received_txn_qty, conversion_factor, stock_uom_code, received_stock_qty, accepted_stock_qty, rejected_stock_qty,"
                            + " unit_cost, target_zone, created_by) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
                    .params(grnId, lineNo, x.poLine().id(), x.poLine().variantId(), x.poLine().txnUomCode(), x.txnQty(),
                            x.poLine().conversionFactor(), x.poLine().stockUomCode(), x.stockQty(), saleable ? x.stockQty() : null,
                            saleable ? BigDecimal.ZERO : null, x.unitCost(), x.zone(), CurrentUser.id())
                    .update(lineKey, "id");
            long grnLineId = lineKey.getKey().longValue();
            for (RollInput roll : x.rolls()) {
                rollSeq++;
                jdbc.sql("INSERT INTO goods_receipt_roll (goods_receipt_line_id, roll_seq, roll_barcode, vendor_roll_ref, labelled_length,"
                                + " measured_length, width_cm, remarks) VALUES (?,?,?,?,?,?,?,?)")
                        .params(grnLineId, rollSeq, RollRules.barcode(grnId, rollSeq), trim(roll.vendorRollRef()), roll.labelledLength(),
                                roll.measuredLength(), roll.widthCm(), trim(roll.remarks()))
                        .update();
            }
            receivedByPoLine.merge(x.poLine().id(), x.stockQty(), BigDecimal::add);
        }
        orders.applyReceipt(po, receivedByPoLine);
        GrnDetail detail = detail(grnId);
        events.grnPosted(detail, variants);
        audit.record("GRN_POSTED", "goods_receipt", grnId, location.locationId(), null, null,
                Map.of("grnNumber", number, "poNumber", po.poNumber(), "lines", plan.size(), "rolls", rollSeq));
        return detail;
    }

    /** After inventory rejected the receipt (stock_status FAILED) and the cause is fixed, send the same event again. */
    @Transactional
    public GrnDetail resendToInventory(long grnId) {
        Grn g = grn(grnId);
        CurrentUser.requireLocation(g.locationId());
        if (!"FAILED".equals(g.stockStatus())) {
            throw BusinessException.conflict("PUR-409-GRN-STOCK-STATUS", "Only a receipt that inventory rejected can be sent again (now " + g.stockStatus() + ").");
        }
        jdbc.sql("UPDATE goods_receipt SET stock_status='PENDING', stock_error=NULL, updated_by=?, version=version+1 WHERE id=?")
                .params(CurrentUser.id(), grnId).update();
        GrnDetail d = detail(grnId);
        events.grnPosted(d, remote.variants(d.lines().stream().map(GrnLine::variantId).toList()));
        audit.record("GRN_RESENT", "goods_receipt", grnId, g.locationId());
        return d;
    }
}
