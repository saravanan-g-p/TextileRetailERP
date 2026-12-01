package com.tre.purchase.event;

import com.tre.commons.outbox.OutboxWriter;
import com.tre.purchase.order.OrderDtos.OrderDetail;
import com.tre.purchase.order.OrderDtos.OrderLine;
import com.tre.purchase.receipt.ReceiptDtos.GrnDetail;
import com.tre.purchase.receipt.ReceiptDtos.GrnLine;
import com.tre.purchase.receipt.ReceiptDtos.Roll;
import com.tre.purchase.remote.CatalogClient.Variant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Purchase events (written to the outbox in the business transaction).
 * <ul>
 *   <li>{@code purchase.po-changed} - full snapshot of an approved / receiving / closed PO, compacted, key = PO id
 *       (inventory and reports derive "on order").</li>
 *   <li>{@code purchase.grn-posted} - stock to add at the receiving location, key = GRN id; inventory answers with
 *       {@code inventory.stock-received} or {@code inventory.stock-receipt-rejected}.</li>
 *   <li>{@code purchase.qc-completed} - QC_HOLD stock to release or reject, key = GRN id.</li>
 * </ul>
 */
@Component
public class PurchaseEvents {

    public static final String PO_EVENT = "purchase.po-changed";
    public static final String GRN_EVENT = "purchase.grn-posted";
    public static final String QC_EVENT = "purchase.qc-completed";
    public static final String PO_TOPIC = "tre." + PO_EVENT + ".v1";
    public static final String GRN_TOPIC = "tre." + GRN_EVENT + ".v1";
    public static final String QC_TOPIC = "tre." + QC_EVENT + ".v1";

    private final OutboxWriter outbox;

    PurchaseEvents(OutboxWriter outbox) {
        this.outbox = outbox;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void orderChanged(OrderDetail d) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("purchaseOrderId", d.order().id());
        p.put("poNumber", d.order().poNumber());
        p.put("vendorId", d.order().vendorId());
        p.put("shipToLocationId", d.order().shipToLocationId());
        p.put("status", d.order().status());
        p.put("poDate", d.order().poDate().toString());
        p.put("expectedDate", d.order().expectedDate() == null ? null : d.order().expectedDate().toString());
        p.put("grandTotal", d.order().grandTotal());
        List<Map<String, Object>> lines = new ArrayList<>();
        for (OrderLine l : d.lines()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("purchaseOrderLineId", l.id());
            m.put("variantId", l.variantId());
            m.put("stockUom", l.stockUomCode());
            m.put("orderedQty", l.stockQty());
            m.put("receivedQty", l.receivedStockQty());
            m.put("openQty", "OPEN".equals(l.status()) || "PARTIALLY_RECEIVED".equals(l.status()) ? l.openQty() : java.math.BigDecimal.ZERO);
            m.put("status", l.status());
            lines.add(m);
        }
        p.put("lines", lines);
        p.put("version", d.order().version());
        String id = String.valueOf(d.order().id());
        outbox.publish(PO_EVENT, 1, "purchase_order", id, id, p);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void grnPosted(GrnDetail d, Map<Long, Variant> variants) {
        Map<Long, List<Roll>> rolls = d.rolls().stream().collect(Collectors.groupingBy(Roll::goodsReceiptLineId));
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("grnId", d.grn().id());
        p.put("grnNumber", d.grn().grnNumber());
        p.put("locationId", d.grn().locationId());
        p.put("vendorId", d.grn().vendorId());
        p.put("purchaseOrderId", d.grn().purchaseOrderId());
        p.put("receivedDate", d.grn().receivedDate().toString());
        List<Map<String, Object>> lines = new ArrayList<>();
        for (GrnLine l : d.lines()) {
            Variant v = variants.get(l.variantId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("grnLineId", l.id());
            m.put("variantId", l.variantId());
            m.put("stockUom", l.stockUomCode());
            m.put("trackingType", v == null ? null : v.trackingType());
            m.put("quantity", l.receivedStockQty());
            m.put("unitCost", l.unitCost());
            m.put("zone", l.targetZone());
            m.put("rolls", rolls.getOrDefault(l.id(), List.of()).stream().map(r -> {
                Map<String, Object> rm = new LinkedHashMap<>();
                rm.put("rollBarcode", r.rollBarcode());
                rm.put("length", r.measuredLength());
                rm.put("labelledLength", r.labelledLength());
                rm.put("widthCm", r.widthCm());
                rm.put("vendorRollRef", r.vendorRollRef());
                return rm;
            }).toList());
            lines.add(m);
        }
        p.put("lines", lines);
        String id = String.valueOf(d.grn().id());
        outbox.publish(GRN_EVENT, 1, "goods_receipt", id, id, p);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void qcCompleted(long qcId, String qcNumber, GrnDetail d, Map<String, Boolean> rollAccepted) {
        Map<Long, List<Roll>> rolls = d.rolls().stream().collect(Collectors.groupingBy(Roll::goodsReceiptLineId));
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("qcInspectionId", qcId);
        p.put("qcNumber", qcNumber);
        p.put("grnId", d.grn().id());
        p.put("grnNumber", d.grn().grnNumber());
        p.put("locationId", d.grn().locationId());
        List<Map<String, Object>> lines = new ArrayList<>();
        for (GrnLine l : d.lines()) {
            if (!"QC_HOLD".equals(l.targetZone())) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("grnLineId", l.id());
            m.put("variantId", l.variantId());
            m.put("acceptedQty", l.acceptedStockQty());
            m.put("rejectedQty", l.rejectedStockQty());
            m.put("rolls", rolls.getOrDefault(l.id(), List.of()).stream()
                    .map(r -> Map.of("rollBarcode", r.rollBarcode(), "accepted", Boolean.TRUE.equals(rollAccepted.get(r.rollBarcode()))))
                    .toList());
            lines.add(m);
        }
        p.put("lines", lines);
        String id = String.valueOf(d.grn().id());
        outbox.publish(QC_EVENT, 1, "goods_receipt", id, id, p);
    }
}
