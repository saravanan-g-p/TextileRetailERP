package com.tre.sales.invoice;

import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.reference.ReferenceData;
import com.tre.commons.time.BusinessClock;
import com.tre.sales.event.SalesEvents;
import com.tre.sales.invoice.InvoiceDtos.InvoiceDetail;
import com.tre.sales.override.OverrideService;
import com.tre.sales.override.OverrideTokens.Grant;
import com.tre.sales.shift.ShiftService;
import com.tre.sales.shift.ShiftService.Shift;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Same-day void of a posted invoice (BR-POS-05), for a sale keyed wrongly and paid back at once. Needs a supervisor's
 * INVOICE_VOID approval (permission POS_VOID). Allowed only while:
 * <ul>
 *   <li>the invoice is POSTED (nothing returned) and its stock was issued (ISSUED), so inventory has something to reverse;</li>
 *   <li>{@code pos.void.same-day-only} is on and the invoice is from today, and the invoice's shift is still open, so the
 *       money goes back from the drawer it came into;</li>
 *   <li>no credit note paid for it (a redemption cannot be undone in R1; take a return instead, DEC-T67).</li>
 * </ul>
 * The invoice keeps its number (the series stays gap-free) with status VOIDED. Its tenders no longer count in the
 * shift's expected cash. Card and UPI payments are reversed on the payment terminal by the cashier. Inventory puts the
 * stock back from {@code sales.invoice-voided} and answers with stock-received (stock status REVERSED).
 */
@Service
public class InvoiceVoidService {

    public record VoidRequest(@NotBlank @Size(max = 30) @Pattern(regexp = "[A-Z0-9_]+") String reasonCode, String overrideToken) {
    }

    private record Row(long id, String invoiceNumber, long locationId, long shiftId, LocalDate invoiceDate, String status, String stockStatus,
            BigDecimal netTotal) {
    }

    private final JdbcClient jdbc;
    private final ShiftService shifts;
    private final OverrideService overrides;
    private final ReferenceData reference;
    private final BusinessClock clock;
    private final SalesEvents events;
    private final AuditWriter audit;
    private final InvoiceService invoices;

    InvoiceVoidService(JdbcClient jdbc, ShiftService shifts, OverrideService overrides, ReferenceData reference, BusinessClock clock,
            SalesEvents events, AuditWriter audit, InvoiceService invoices) {
        this.jdbc = jdbc;
        this.shifts = shifts;
        this.overrides = overrides;
        this.reference = reference;
        this.clock = clock;
        this.events = events;
        this.audit = audit;
        this.invoices = invoices;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public InvoiceDetail voidInvoice(long invoiceId, VoidRequest r) {
        Row inv = jdbc.sql("SELECT id, invoice_number, location_id, shift_id, invoice_date, status, stock_status, net_total FROM sales_invoice"
                + " WHERE id=?").param(invoiceId).query(Row.class).optional()
                .orElseThrow(() -> BusinessException.notFound("SAL-404-INVOICE", "Invoice " + invoiceId + " does not exist."));
        Shift shift = shifts.lock(inv.shiftId());
        ShiftService.requireOperator(shift);
        inv = jdbc.sql("SELECT id, invoice_number, location_id, shift_id, invoice_date, status, stock_status, net_total FROM sales_invoice"
                + " WHERE id=? FOR UPDATE").param(invoiceId).query(Row.class).single();
        if (!"POSTED".equals(inv.status())) {
            throw BusinessException.conflict("SAL-409-VOID-STATUS", "Invoice " + inv.invoiceNumber() + " is " + inv.status()
                    + "; only an invoice with nothing returned can be voided.");
        }
        if (!"ISSUED".equals(inv.stockStatus())) {
            throw BusinessException.conflict("SAL-409-STOCK-NOT-ISSUED", "Stock of invoice " + inv.invoiceNumber() + " is "
                    + inv.stockStatus() + ". " + ("PENDING".equals(inv.stockStatus()) ? "Try again in a minute."
                    : "The branch manager must clear the stock exception first."));
        }
        LocalDate day = clock.businessDate();
        if (reference.booleanSetting("pos.void.same-day-only", day, inv.locationId()) && !inv.invoiceDate().equals(day)) {
            throw BusinessException.unprocessable("SAL-422-VOID-DAY", "Only today's invoices can be voided. Take a return instead.");
        }
        if (!"OPEN".equals(shift.status())) {
            throw BusinessException.unprocessable("SAL-422-VOID-SHIFT-CLOSED", "The shift of this invoice is closed. Take a return instead.");
        }
        Integer cn = jdbc.sql("SELECT COUNT(*) FROM tender WHERE sales_invoice_id=? AND credit_note_id IS NOT NULL").param(inv.id())
                .query(Integer.class).single();
        if (cn > 0) {
            throw BusinessException.unprocessable("SAL-422-VOID-CREDIT-NOTE", "A credit note paid for this invoice. Take a return instead.");
        }
        BigDecimal cash = jdbc.sql("SELECT COALESCE(SUM(t.amount),0) FROM tender t JOIN payment_method m ON m.id=t.payment_method_id"
                + " WHERE t.sales_invoice_id=? AND m.is_cash").param(inv.id()).query(BigDecimal.class).single();
        BigDecimal drawer = shifts.expectedCash(shift);
        if (cash.compareTo(drawer) > 0) {
            throw BusinessException.unprocessable("SAL-422-DRAWER-SHORT", "The drawer should hold " + drawer.toPlainString()
                    + ", less than the cash to give back (" + cash.toPlainString() + ").");
        }
        if (r.overrideToken() == null || r.overrideToken().isBlank()) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "SAL-403-VOID-APPROVAL", "A supervisor must approve voiding invoice "
                    + inv.invoiceNumber() + ".", Map.of("overrideAction", "INVOICE_VOID", "referenceType", "SALES_INVOICE",
                    "referenceId", inv.invoiceNumber()));
        }
        Grant g = overrides.check(r.overrideToken(), "INVOICE_VOID", "SALES_INVOICE", inv.invoiceNumber(), inv.locationId(), null);
        long overrideId = overrides.consume(g, null, inv.netTotal());
        jdbc.sql("UPDATE sales_invoice SET status='VOIDED', voided_at=?, void_override_id=?, void_reason_code=?, version=version+1"
                + " WHERE id=?").params(clock.nowUtc(), overrideId, r.reasonCode(), inv.id()).update();
        events.invoiceVoided(inv.id(), inv.invoiceNumber(), inv.locationId(), day);
        audit.record("INVOICE_VOIDED", "sales_invoice", inv.id(), inv.locationId(), r.reasonCode(), inv.invoiceNumber(),
                Map.of("net", inv.netTotal(), "cashBack", cash, "approvedBy", g.approvedBy()));
        return invoices.detailInternal(inv.id(), List.of(), null);
    }
}
