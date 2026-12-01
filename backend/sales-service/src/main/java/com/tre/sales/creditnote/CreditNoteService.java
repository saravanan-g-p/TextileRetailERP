package com.tre.sales.creditnote;

import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.numbering.DocumentNumberAllocator;
import com.tre.commons.reference.RefLocation;
import com.tre.commons.reference.ReferenceData;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.time.BusinessClock;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Store credit given for returned goods (BR-RET-03). A credit note is issued by a return, valid for
 * {@code credit-note.validity-days} from the issue date, and redeemed as a CREDIT_NOTE tender on any later invoice of
 * the organization (one GSTIN, so any branch), in one or more parts. It is a bearer document in R1: the bill's customer
 * is not required to match (DEC-T66). The balance only goes down, under a row lock, so two terminals cannot spend the
 * same balance.
 */
@Service
public class CreditNoteService {

    static final String DOC_TYPE = "CREDIT_NOTE";
    static final String COLUMNS = "id, credit_note_number, fy_code, location_id, customer_id, sales_return_id, issued_amount, balance_amount,"
            + " issued_at, expires_on, status, version";

    public record CreditNote(long id, String creditNoteNumber, String fyCode, long locationId, Long customerId, long salesReturnId,
            BigDecimal issuedAmount, BigDecimal balanceAmount, LocalDateTime issuedAt, LocalDate expiresOn, String status, int version) {

        /** Status as of a date: an ACTIVE note past its expiry date reads EXPIRED (no job rewrites the row). */
        public String statusOn(LocalDate day) {
            return "ACTIVE".equals(status) && expiresOn.isBefore(day) ? "EXPIRED" : status;
        }
    }

    public record Redemption(long id, long creditNoteId, long salesInvoiceId, long tenderId, BigDecimal amount, long locationId,
            LocalDateTime redeemedAt, String redeemedBy) {
    }

    public record CreditNoteView(CreditNote creditNote, String currentStatus, List<Redemption> redemptions) {
    }

    private final JdbcClient jdbc;
    private final DocumentNumberAllocator numbers;
    private final ReferenceData reference;
    private final BusinessClock clock;
    private final AuditWriter audit;

    CreditNoteService(JdbcClient jdbc, DocumentNumberAllocator numbers, ReferenceData reference, BusinessClock clock, AuditWriter audit) {
        this.jdbc = jdbc;
        this.numbers = numbers;
        this.reference = reference;
        this.clock = clock;
        this.audit = audit;
    }

    /** Issues the credit note of a return (one per return). */
    @Transactional(propagation = Propagation.MANDATORY)
    public CreditNote issue(long returnId, RefLocation loc, Long customerId, BigDecimal amount, LocalDate day) {
        int days = reference.intSetting("credit-note.validity-days", day, loc.locationId());
        String fy = BusinessClock.fyCode(day);
        String number = numbers.next(DOC_TYPE, loc.locationId(), loc.code(), fy, "C");
        var keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO credit_note (credit_note_number, fy_code, location_id, customer_id, sales_return_id, issued_amount,"
                        + " balance_amount, issued_at, expires_on) VALUES (?,?,?,?,?,?,?,?,?)")
                .params(number, fy, loc.locationId(), customerId, returnId, amount, amount, clock.nowUtc(), day.plusDays(days))
                .update(keys);
        long id = keys.getKey().longValue();
        audit.record("CREDIT_NOTE_ISSUED", "credit_note", id, loc.locationId(), null, number,
                Map.of("amount", amount, "returnId", returnId, "expiresOn", day.plusDays(days).toString()));
        return get(id);
    }

    /** Locks a credit note for payment and checks that it can pay {@code amount} on {@code day}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public CreditNote lockForRedemption(String number, BigDecimal amount, LocalDate day) {
        String n = number == null ? "" : number.strip().toUpperCase(Locale.ROOT);
        CreditNote cn = jdbc.sql("SELECT " + COLUMNS + " FROM credit_note WHERE credit_note_number=? FOR UPDATE").param(n)
                .query(CreditNote.class).optional()
                .orElseThrow(() -> BusinessException.unprocessable("SAL-422-CREDIT-NOTE-UNKNOWN", "Credit note " + n + " does not exist."));
        String st = cn.statusOn(day);
        if (!"ACTIVE".equals(st)) {
            throw BusinessException.unprocessable("SAL-422-CREDIT-NOTE-" + st, "Credit note " + n + " is " + st.toLowerCase(Locale.ROOT)
                    .replace('_', ' ') + (st.equals("EXPIRED") ? " (valid until " + cn.expiresOn() + ")." : "."));
        }
        if (cn.balanceAmount().compareTo(amount) < 0) {
            throw BusinessException.unprocessable("SAL-422-CREDIT-NOTE-BALANCE", "Credit note " + n + " has "
                    + cn.balanceAmount().toPlainString() + " left, less than " + amount.toPlainString() + ".");
        }
        return cn;
    }

    /** Records a redemption against a locked credit note and lowers its balance. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void redeem(CreditNote cn, long invoiceId, long tenderId, BigDecimal amount, long locationId) {
        jdbc.sql("INSERT INTO credit_note_redemption (credit_note_id, sales_invoice_id, tender_id, amount, location_id, redeemed_by)"
                        + " VALUES (?,?,?,?,?,?)")
                .params(cn.id(), invoiceId, tenderId, amount, locationId, CurrentUser.id()).update();
        int rows = jdbc.sql("UPDATE credit_note SET balance_amount = balance_amount - ?, status = CASE WHEN balance_amount = 0 THEN"
                        + " 'FULLY_REDEEMED' ELSE status END, version = version + 1 WHERE id=? AND balance_amount >= ?")
                .params(amount, cn.id(), amount).update();
        if (rows == 0) {
            throw BusinessException.conflict("SAL-409-CREDIT-NOTE-BALANCE", "The credit note balance changed. Try the payment again.");
        }
        // An EXCHANGE return is linked to the first invoice its credit note pays for.
        jdbc.sql("UPDATE sales_return SET exchange_invoice_id=?, version=version+1 WHERE id=? AND settlement_mode='EXCHANGE'"
                + " AND exchange_invoice_id IS NULL").params(invoiceId, cn.salesReturnId()).update();
    }

    public CreditNote get(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM credit_note WHERE id=?").param(id).query(CreditNote.class).optional()
                .orElseThrow(() -> BusinessException.notFound("SAL-404-CREDIT-NOTE", "Credit note " + id + " does not exist."));
    }

    public java.util.Optional<CreditNote> forReturn(long returnId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM credit_note WHERE sales_return_id=?").param(returnId).query(CreditNote.class).optional();
    }

    /** Lookup at the counter: any branch may see a credit note, because any branch may accept it. */
    public CreditNoteView byNumber(String number) {
        String n = number == null ? "" : number.strip().toUpperCase(Locale.ROOT);
        Long id = jdbc.sql("SELECT id FROM credit_note WHERE credit_note_number=?").param(n).query(Long.class).optional()
                .orElseThrow(() -> BusinessException.notFound("SAL-404-CREDIT-NOTE", "Credit note " + n + " does not exist."));
        return view(id);
    }

    public CreditNoteView view(long id) {
        CreditNote cn = get(id);
        List<Redemption> r = jdbc.sql("SELECT id, credit_note_id, sales_invoice_id, tender_id, amount, location_id, redeemed_at, redeemed_by"
                + " FROM credit_note_redemption WHERE credit_note_id=? ORDER BY id").param(id).query(Redemption.class).list();
        return new CreditNoteView(cn, cn.statusOn(clock.businessDate()), r);
    }
}
