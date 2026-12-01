package com.tre.sales.invoice;

import com.tre.commons.api.PageResponse;
import com.tre.commons.error.BusinessException;
import com.tre.commons.reference.RefLocation;
import com.tre.commons.reference.ReferenceData;
import com.tre.commons.security.CurrentUser;
import com.tre.sales.invoice.InvoiceDtos.Invoice;
import com.tre.sales.invoice.InvoiceDtos.InvoiceDetail;
import com.tre.sales.invoice.InvoiceDtos.InvoiceLine;
import com.tre.sales.invoice.InvoiceDtos.TaxSummary;
import com.tre.sales.invoice.InvoiceDtos.Tender;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Posted invoices: read-only (an invoice is never edited or deleted). */
@Service
public class InvoiceService {

    private final JdbcClient jdbc;
    private final ReferenceData reference;

    InvoiceService(JdbcClient jdbc, ReferenceData reference) {
        this.jdbc = jdbc;
        this.reference = reference;
    }

    public InvoiceDetail detail(long id) {
        Invoice inv = invoice(id);
        CurrentUser.requireLocation(inv.locationId());
        return detailInternal(id, List.of(), null);
    }

    public InvoiceDetail byNumber(String number) {
        Long id = jdbc.sql("SELECT id FROM sales_invoice WHERE invoice_number=?").param(number.strip()).query(Long.class).optional()
                .orElseThrow(() -> BusinessException.notFound("SAL-404-INVOICE", "Invoice " + number + " does not exist."));
        return detail(id);
    }

    /** Detail without the location check: used inside finalize, where the bill check already ran. */
    public InvoiceDetail detailInternal(long id, List<String> warnings, BigDecimal changeDue) {
        Invoice inv = invoice(id);
        List<InvoiceLine> lines = jdbc.sql("SELECT " + InvoiceDtos.LINE_COLUMNS + " FROM sales_invoice_line WHERE sales_invoice_id=?"
                + " ORDER BY line_no").param(id).query(InvoiceLine.class).list();
        List<Tender> tenders = jdbc.sql("SELECT t.id, t.direction, m.code AS method_code, m.name AS method_name, t.amount, t.reference_no,"
                        + " t.recorded_at FROM tender t JOIN payment_method m ON m.id = t.payment_method_id WHERE t.sales_invoice_id=? ORDER BY t.id")
                .param(id).query(Tender.class).list();
        List<TaxSummary> summary = jdbc.sql("SELECT gst_rate, SUM(taxable_value) AS taxable_value, SUM(cgst_amount) AS cgst,"
                        + " SUM(sgst_amount) AS sgst, SUM(igst_amount) AS igst, SUM(cess_amount) AS cess FROM sales_invoice_line"
                        + " WHERE sales_invoice_id=? GROUP BY gst_rate ORDER BY gst_rate")
                .param(id).query(TaxSummary.class).list();
        RefLocation loc = reference.location(inv.locationId()).orElse(null);
        return new InvoiceDetail(inv, loc == null ? null : loc.name(), loc == null ? null : loc.code(), lines, tenders, summary,
                warnings, changeDue);
    }

    public PageResponse<Invoice> search(Long locationId, LocalDate from, LocalDate to, Long shiftId, String stockStatus, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        Map<String, Object> p = new HashMap<>();
        if (locationId != null) {
            CurrentUser.requireLocation(locationId);
            where.append(" AND location_id=:loc");
            p.put("loc", locationId);
        } else if (!CurrentUser.allLocations()) {
            if (CurrentUser.locationIds().isEmpty()) {
                return PageResponse.of(List.of(), page, size, 0);
            }
            where.append(" AND location_id IN (:locs)");
            p.put("locs", CurrentUser.locationIds());
        }
        if (from != null) {
            where.append(" AND invoice_date>=:from");
            p.put("from", from);
        }
        if (to != null) {
            where.append(" AND invoice_date<=:to");
            p.put("to", to);
        }
        if (shiftId != null) {
            where.append(" AND shift_id=:shift");
            p.put("shift", shiftId);
        }
        if (stockStatus != null) {
            where.append(" AND stock_status=:ss");
            p.put("ss", stockStatus);
        }
        int s = Math.min(Math.max(size, 1), 200);
        int pg = Math.max(page, 0);
        long total = jdbc.sql("SELECT COUNT(*) FROM sales_invoice" + where).params(p).query(Long.class).single();
        p.put("lim", s);
        p.put("off", (long) pg * s);
        List<Invoice> rows = jdbc.sql("SELECT " + InvoiceDtos.INVOICE_COLUMNS + " FROM sales_invoice" + where
                + " ORDER BY invoiced_at DESC, id DESC LIMIT :lim OFFSET :off").params(p).query(Invoice.class).list();
        return PageResponse.of(rows, pg, s, total);
    }

    private Invoice invoice(long id) {
        return jdbc.sql("SELECT " + InvoiceDtos.INVOICE_COLUMNS + " FROM sales_invoice WHERE id=?").param(id).query(Invoice.class).optional()
                .orElseThrow(() -> BusinessException.notFound("SAL-404-INVOICE", "Invoice " + id + " does not exist."));
    }
}
