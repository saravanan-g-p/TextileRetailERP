package com.tre.sales.event;

import com.tre.commons.outbox.OutboxWriter;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sales events, written to the outbox in the business transaction (contracts in inventory-service/README.md).
 * <ul>
 *   <li>{@code sales.invoice-posted} - stock to issue for a posted invoice, key = invoice id. Inventory answers with
 *       {@code inventory.stock-issued} and, for lines it cannot issue, {@code inventory.sale-issue-failed}.</li>
 *   <li>{@code sales.bill-abandoned} - reservations of an abandoned draft bill to release, key = bill id.</li>
 *   <li>{@code sales.return-posted} - goods a customer brought back, to receive into RETURNS, DAMAGED or REJECTED;
 *       key = original invoice id (so it follows the invoice's issue on the same partition). Inventory answers with
 *       {@code inventory.stock-received} sourceType SALE_RETURN.</li>
 *   <li>{@code sales.invoice-voided} - a same-day void: inventory puts every issue of the invoice back; key = invoice id.
 *       Answer: {@code inventory.stock-received} sourceType SALE_VOID.</li>
 * </ul>
 */
@Component
public class SalesEvents {

    public static final String INVOICE_POSTED = "sales.invoice-posted";
    public static final String BILL_ABANDONED = "sales.bill-abandoned";
    public static final String RETURN_POSTED = "sales.return-posted";
    public static final String INVOICE_VOIDED = "sales.invoice-voided";
    public static final String INVOICE_TOPIC = "tre." + INVOICE_POSTED + ".v1";
    public static final String RETURN_TOPIC = "tre." + RETURN_POSTED + ".v1";
    public static final String VOID_TOPIC = "tre." + INVOICE_VOIDED + ".v1";
    public static final String ABANDONED_TOPIC = "tre." + BILL_ABANDONED + ".v1";

    private final OutboxWriter outbox;

    SalesEvents(OutboxWriter outbox) {
        this.outbox = outbox;
    }

    public record StockLine(long lineId, long variantId, BigDecimal stockQty, Long reservationId, String rollBarcode) {
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void invoicePosted(long invoiceId, String invoiceNumber, long locationId, LocalDate businessDate, List<StockLine> lines) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("invoiceId", invoiceId);
        p.put("invoiceNumber", invoiceNumber);
        p.put("locationId", locationId);
        p.put("businessDate", businessDate.toString());
        List<Map<String, Object>> out = new ArrayList<>();
        for (StockLine l : lines) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("lineId", l.lineId());
            m.put("variantId", l.variantId());
            m.put("stockQty", l.stockQty().toPlainString());
            m.put("reservationId", l.reservationId());
            m.put("rollBarcode", l.rollBarcode());
            out.add(m);
        }
        p.put("lines", out);
        String id = String.valueOf(invoiceId);
        outbox.publish(INVOICE_POSTED, 1, "sales_invoice", id, id, p);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void billAbandoned(long billId, String billUuid, String reason, List<Long> reservationIds) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("billId", billId);
        p.put("billUuid", billUuid);
        p.put("reason", reason);
        p.put("reservationIds", reservationIds);
        String id = String.valueOf(billId);
        outbox.publish(BILL_ABANDONED, 1, "bill", id, id, p);
    }

    public record ReturnStockLine(long returnLineId, Long originalInvoiceLineId, long variantId, BigDecimal quantity, String targetZone) {
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void returnPosted(long returnId, String returnNumber, long locationId, LocalDate businessDate, Long invoiceId,
            List<ReturnStockLine> lines) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("returnId", returnId);
        p.put("returnNumber", returnNumber);
        p.put("locationId", locationId);
        p.put("businessDate", businessDate.toString());
        p.put("originalInvoiceId", invoiceId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (ReturnStockLine l : lines) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("returnLineId", l.returnLineId());
            m.put("originalInvoiceLineId", l.originalInvoiceLineId());
            m.put("variantId", l.variantId());
            m.put("quantity", l.quantity().toPlainString());
            m.put("targetZone", l.targetZone());
            out.add(m);
        }
        p.put("lines", out);
        String key = String.valueOf(invoiceId == null ? returnId : invoiceId);
        outbox.publish(RETURN_POSTED, 1, "sales_return", String.valueOf(returnId), key, p);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void invoiceVoided(long invoiceId, String invoiceNumber, long locationId, LocalDate businessDate) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("invoiceId", invoiceId);
        p.put("invoiceNumber", invoiceNumber);
        p.put("locationId", locationId);
        p.put("businessDate", businessDate.toString());
        String id = String.valueOf(invoiceId);
        outbox.publish(INVOICE_VOIDED, 1, "sales_invoice", id, id, p);
    }
}
