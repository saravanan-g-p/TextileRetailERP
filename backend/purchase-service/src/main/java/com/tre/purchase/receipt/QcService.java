package com.tre.purchase.receipt;

import static com.tre.purchase.PurchaseErrors.trim;

import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.numbering.DocumentNumberAllocator;
import com.tre.commons.reference.RefLocation;
import com.tre.commons.reference.ReferenceData;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.time.BusinessClock;
import com.tre.purchase.PurchaseErrors;
import com.tre.purchase.event.PurchaseEvents;
import com.tre.purchase.receipt.ReceiptDtos.Grn;
import com.tre.purchase.receipt.ReceiptDtos.GrnDetail;
import com.tre.purchase.receipt.ReceiptDtos.GrnLine;
import com.tre.purchase.receipt.ReceiptDtos.QcLineInput;
import com.tre.purchase.receipt.ReceiptDtos.QcRequest;
import com.tre.purchase.receipt.ReceiptDtos.QcResult;
import com.tre.purchase.receipt.ReceiptDtos.Roll;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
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
 * Quality inspection of lines received into QC_HOLD. Posted in one step and covering the whole receipt, so stock is
 * never left half inspected. Rolls are accepted or rejected whole (a damaged part is cut off later in inventory).
 * QC can start only after inventory confirmed the receipt (stock_status POSTED), so the QC_HOLD stock exists.
 */
@Service
public class QcService {

    private final JdbcClient jdbc;
    private final AuditWriter audit;
    private final ReferenceData reference;
    private final DocumentNumberAllocator numbers;
    private final BusinessClock clock;
    private final GrnService grns;
    private final PurchaseEvents events;

    QcService(JdbcClient jdbc, AuditWriter audit, ReferenceData reference, DocumentNumberAllocator numbers, BusinessClock clock,
            GrnService grns, PurchaseEvents events) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.reference = reference;
        this.numbers = numbers;
        this.clock = clock;
        this.grns = grns;
        this.events = events;
    }

    @Transactional
    public QcResult post(long grnId, QcRequest r) {
        Grn g = jdbc.sql("SELECT " + Grn.COLUMNS + " FROM goods_receipt WHERE id=? FOR UPDATE").param(grnId).query(Grn.class).optional()
                .orElseThrow(() -> BusinessException.notFound("PUR-404-GRN", "Goods receipt " + grnId + " was not found."));
        CurrentUser.requireLocation(g.locationId());
        if (g.version() != r.version()) {
            throw PurchaseErrors.stale("Goods receipt " + g.grnNumber());
        }
        if (!"PENDING".equals(g.qcStatus())) {
            throw BusinessException.conflict("PUR-409-QC-STATUS", "Goods receipt " + g.grnNumber() + " has QC status " + g.qcStatus() + ".");
        }
        if (!"POSTED".equals(g.stockStatus())) {
            throw BusinessException.conflict("PUR-409-QC-STOCK-PENDING", "Inventory has not yet confirmed receipt " + g.grnNumber()
                    + " (stock status " + g.stockStatus() + "). Inspect after the stock shows in QC hold.");
        }
        Map<Long, GrnLine> qcLines = grns.lines(grnId).stream().filter(l -> "QC_HOLD".equals(l.targetZone()))
                .collect(Collectors.toMap(GrnLine::id, Function.identity()));
        Map<Long, List<Roll>> rollsByLine = grns.rolls(grnId).stream().collect(Collectors.groupingBy(Roll::goodsReceiptLineId));
        Map<Long, BigDecimal[]> totals = new HashMap<>();
        Set<String> seenRolls = new HashSet<>();
        Map<String, Boolean> rollDecisions = new HashMap<>();
        for (QcLineInput in : r.lines()) {
            GrnLine line = qcLines.get(in.goodsReceiptLineId());
            if (line == null) {
                throw BusinessException.unprocessable("PUR-422-QC-LINE", "Receipt line " + in.goodsReceiptLineId() + " is not waiting for QC on this receipt.");
            }
            if (in.acceptedQty().add(in.rejectedQty()).compareTo(in.inspectedQty()) != 0) {
                throw BusinessException.unprocessable("PUR-422-QC-SUM", "Accepted plus rejected must equal the inspected quantity (line " + line.lineNo() + ").");
            }
            if (in.rejectedQty().signum() > 0 && trim(in.rejectReasonCode()) == null) {
                throw BusinessException.unprocessable("PUR-422-QC-REASON", "Give a rejection reason for line " + line.lineNo() + ".");
            }
            List<Roll> rolls = rollsByLine.getOrDefault(line.id(), List.of());
            if (!rolls.isEmpty()) {
                Roll roll = rolls.stream().filter(x -> x.rollBarcode().equals(in.rollBarcode())).findFirst()
                        .orElseThrow(() -> BusinessException.unprocessable("PUR-422-QC-ROLL",
                                "Line " + line.lineNo() + " is roll fabric: give the roll barcode for each inspected roll (" + in.rollBarcode() + " not found)."));
                if (!seenRolls.add(roll.rollBarcode())) {
                    throw BusinessException.unprocessable("PUR-422-QC-ROLL-TWICE", "Roll " + roll.rollBarcode() + " is listed twice.");
                }
                boolean whole = in.inspectedQty().compareTo(roll.measuredLength()) == 0
                        && (in.acceptedQty().signum() == 0 || in.rejectedQty().signum() == 0);
                if (!whole) {
                    throw BusinessException.unprocessable("PUR-422-QC-ROLL-WHOLE", "Roll " + roll.rollBarcode() + " (" + roll.measuredLength().toPlainString()
                            + " m) is accepted or rejected whole; cut damaged parts off later in inventory.");
                }
                rollDecisions.put(roll.rollBarcode(), in.acceptedQty().signum() > 0);
            } else if (in.rollBarcode() != null) {
                throw BusinessException.unprocessable("PUR-422-QC-NOT-ROLL", "Line " + line.lineNo() + " has no rolls.");
            }
            totals.merge(line.id(), new BigDecimal[] {in.inspectedQty(), in.acceptedQty(), in.rejectedQty()},
                    (a, b) -> new BigDecimal[] {a[0].add(b[0]), a[1].add(b[1]), a[2].add(b[2])});
        }
        List<String> incomplete = new ArrayList<>();
        for (GrnLine line : qcLines.values()) {
            BigDecimal[] t = totals.get(line.id());
            if (t == null || t[0].compareTo(line.receivedStockQty()) != 0) {
                incomplete.add("line " + line.lineNo() + " (received " + line.receivedStockQty().toPlainString() + ", inspected "
                        + (t == null ? "0" : t[0].toPlainString()) + ")");
            }
        }
        if (!incomplete.isEmpty()) {
            throw BusinessException.unprocessable("PUR-422-QC-INCOMPLETE", "Inspect the full received quantity: " + String.join("; ", incomplete) + ".");
        }

        RefLocation loc = reference.requireActiveLocation(g.locationId());
        String qcNumber = numbers.next("QC", loc.locationId(), loc.code(), BusinessClock.fyCode(clock.businessDate()), "Q");
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO qc_inspection (qc_number, goods_receipt_id, status, inspected_by, inspected_at, remarks)"
                + " VALUES (?,?,'POSTED',?,UTC_TIMESTAMP(6),?)").params(qcNumber, grnId, CurrentUser.id(), trim(r.remarks())).update(keys, "id");
        long qcId = keys.getKey().longValue();
        for (QcLineInput in : r.lines()) {
            jdbc.sql("INSERT INTO qc_inspection_line (qc_inspection_id, goods_receipt_line_id, roll_barcode, inspected_qty, accepted_qty,"
                            + " rejected_qty, reject_reason_code) VALUES (?,?,?,?,?,?,?)")
                    .params(qcId, in.goodsReceiptLineId(), trim(in.rollBarcode()), in.inspectedQty(), in.acceptedQty(), in.rejectedQty(),
                            trim(in.rejectReasonCode()))
                    .update();
        }
        for (Map.Entry<Long, BigDecimal[]> e : totals.entrySet()) {
            jdbc.sql("UPDATE goods_receipt_line SET accepted_stock_qty=?, rejected_stock_qty=? WHERE id=?")
                    .params(e.getValue()[1], e.getValue()[2], e.getKey()).update();
        }
        jdbc.sql("UPDATE goods_receipt SET qc_status='COMPLETED', updated_by=?, version=version+1 WHERE id=?")
                .params(CurrentUser.id(), grnId).update();
        GrnDetail detail = grns.detail(grnId);
        events.qcCompleted(qcId, qcNumber, detail, rollDecisions);
        BigDecimal rejected = totals.values().stream().map(t -> t[2]).reduce(BigDecimal.ZERO, BigDecimal::add);
        audit.record("QC_POSTED", "qc_inspection", qcId, g.locationId(), null, trim(r.remarks()),
                Map.of("grnNumber", g.grnNumber(), "qcNumber", qcNumber, "rejectedQty", rejected));
        return new QcResult(qcId, qcNumber, detail);
    }
}
