package com.tre.sales.shift;

import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.numbering.DocumentNumberAllocator;
import com.tre.commons.reference.RefLocation;
import com.tre.commons.reference.ReferenceData;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.time.BusinessClock;
import com.tre.sales.SalesErrors;
import com.tre.sales.terminal.TerminalService;
import com.tre.sales.terminal.TerminalService.Terminal;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cashier shifts (BR-POS-06): one open shift per terminal and per cashier. Expected cash = opening float + cash
 * receipts - cash refunds + pay-ins - pay-outs - bank deposits. Closing records the counted cash; the variance is a
 * stored column computed by the database.
 */
@Service
public class ShiftService {

    static final String COLUMNS = "id, shift_number, terminal_id, location_id, cashier_user_id, business_date, opened_at,"
            + " opening_float, closed_at, expected_cash, counted_cash, cash_variance, closed_by, status, version";

    public record Shift(long id, String shiftNumber, long terminalId, long locationId, String cashierUserId, LocalDate businessDate,
            LocalDateTime openedAt, BigDecimal openingFloat, LocalDateTime closedAt, BigDecimal expectedCash, BigDecimal countedCash,
            BigDecimal cashVariance, String closedBy, String status, int version) {
    }

    public record OpenRequest(@NotNull Long terminalId,
            @NotNull @DecimalMin("0.00") @DecimalMax("1000000.00") @Digits(integer = 9, fraction = 2) BigDecimal openingFloat) {
    }

    public record CloseRequest(@NotNull @DecimalMin("0.00") @Digits(integer = 12, fraction = 2) BigDecimal countedCash,
            @NotNull Integer version, @Size(max = 500) String note) {
    }

    public record CashMovementRequest(@NotBlank @Pattern(regexp = "PAY_IN|PAY_OUT|BANK_DEPOSIT") String movementType,
            @NotNull @DecimalMin("0.01") @Digits(integer = 12, fraction = 2) BigDecimal amount,
            @Size(max = 60) String reference, @Size(max = 30) String reasonCode) {
    }

    public record CashMovement(long id, long shiftId, String movementType, BigDecimal amount, String reference, String reasonCode,
            String recordedBy, LocalDateTime recordedAt) {
    }

    public record TenderTotal(String methodCode, String direction, long count, BigDecimal amount) {
    }

    /** Shift with its live position: tenders by method, cash movements and the cash expected in the drawer now. */
    public record ShiftSummary(Shift shift, Terminal terminal, long invoiceCount, BigDecimal salesTotal, List<TenderTotal> tenders,
            List<CashMovement> cashMovements, BigDecimal expectedCashNow, long openDraftBills) {
    }

    private final JdbcClient jdbc;
    private final TerminalService terminals;
    private final ReferenceData reference;
    private final DocumentNumberAllocator numbers;
    private final BusinessClock clock;
    private final AuditWriter audit;

    ShiftService(JdbcClient jdbc, TerminalService terminals, ReferenceData reference, DocumentNumberAllocator numbers,
            BusinessClock clock, AuditWriter audit) {
        this.jdbc = jdbc;
        this.terminals = terminals;
        this.reference = reference;
        this.numbers = numbers;
        this.clock = clock;
        this.audit = audit;
    }

    @Transactional
    public ShiftSummary open(OpenRequest r) {
        Terminal t = terminals.requireActive(r.terminalId());
        RefLocation loc = reference.requireActiveLocation(t.locationId());
        String me = CurrentUser.id();
        Integer mine = jdbc.sql("SELECT COUNT(*) FROM shift WHERE cashier_user_id=? AND status='OPEN'").param(me).query(Integer.class).single();
        if (mine > 0) {
            throw BusinessException.conflict("SAL-409-SHIFT-CASHIER-OPEN", "You already have an open shift. Close it before opening another.");
        }
        LocalDate day = clock.businessDate();
        String number = numbers.next("SHIFT", loc.locationId(), loc.code(), BusinessClock.fyCode(day), "H");
        var keys = new GeneratedKeyHolder();
        try {
            jdbc.sql("INSERT INTO shift (shift_number, terminal_id, location_id, cashier_user_id, business_date, opened_at, opening_float)"
                            + " VALUES (?,?,?,?,?,?,?)")
                    .params(number, t.id(), t.locationId(), me, day, clock.nowUtc(), r.openingFloat()).update(keys);
        } catch (DuplicateKeyException e) {
            throw BusinessException.conflict("SAL-409-SHIFT-OPEN", "Terminal " + t.code() + " already has an open shift.");
        }
        long id = keys.getKey().longValue();
        audit.record("SHIFT_OPENED", "shift", id, t.locationId(), null, null, Map.of("terminal", t.code(), "float", r.openingFloat()));
        return summary(id);
    }

    @Transactional
    public ShiftSummary close(long id, CloseRequest r) {
        Shift s = lock(id);
        requireOperator(s);
        if (!"OPEN".equals(s.status())) {
            throw BusinessException.conflict("SAL-409-SHIFT-CLOSED", "Shift " + s.shiftNumber() + " is already closed.");
        }
        if (s.version() != r.version()) {
            throw SalesErrors.stale("The shift");
        }
        Integer drafts = jdbc.sql("SELECT COUNT(*) FROM bill WHERE shift_id=? AND status='DRAFT'").param(id).query(Integer.class).single();
        if (drafts > 0) {
            throw BusinessException.conflict("SAL-409-SHIFT-DRAFTS",
                    drafts + " bill(s) on this shift are still open. Finish or abandon them before closing the shift.");
        }
        BigDecimal expected = expectedCash(s);
        jdbc.sql("UPDATE shift SET status='CLOSED', closed_at=?, expected_cash=?, counted_cash=?, closed_by=?, version=version+1 WHERE id=?")
                .params(clock.nowUtc(), expected, r.countedCash(), CurrentUser.id(), id).update();
        Map<String, Object> changes = new HashMap<>();
        changes.put("expected", expected);
        changes.put("counted", r.countedCash());
        changes.put("variance", r.countedCash().subtract(expected));
        audit.record("SHIFT_CLOSED", "shift", id, s.locationId(), null, SalesErrors.trim(r.note()), changes);
        return summary(id);
    }

    @Transactional
    public CashMovement addCashMovement(long shiftId, CashMovementRequest r) {
        Shift s = lock(shiftId);
        requireOperator(s);
        if (!"OPEN".equals(s.status())) {
            throw BusinessException.conflict("SAL-409-SHIFT-CLOSED", "Shift " + s.shiftNumber() + " is closed.");
        }
        String reason = SalesErrors.trim(r.reasonCode());
        if (!"PAY_IN".equals(r.movementType()) && reason == null) {
            throw BusinessException.unprocessable("SAL-422-CASH-REASON", "A reason is required for cash paid out or deposited.");
        }
        if (!"PAY_IN".equals(r.movementType()) && r.amount().compareTo(expectedCash(s)) > 0) {
            throw BusinessException.unprocessable("SAL-422-CASH-SHORT", "The drawer does not hold that much cash.");
        }
        var keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO cash_movement (shift_id, movement_type, amount, reference, reason_code, recorded_by) VALUES (?,?,?,?,?,?)")
                .params(shiftId, r.movementType(), r.amount(), SalesErrors.trim(r.reference()), reason, CurrentUser.id()).update(keys);
        long id = keys.getKey().longValue();
        audit.record("CASH_" + r.movementType(), "shift", shiftId, s.locationId(), reason, null, Map.of("amount", r.amount()));
        return jdbc.sql("SELECT id, shift_id, movement_type, amount, reference, reason_code, recorded_by, recorded_at FROM cash_movement"
                + " WHERE id=?").param(id).query(CashMovement.class).single();
    }

    public ShiftSummary summary(long id) {
        Shift s = get(id);
        CurrentUser.requireLocation(s.locationId());
        List<TenderTotal> tenders = jdbc.sql("SELECT m.code AS method_code, t.direction, COUNT(*) AS count, SUM(t.amount) AS amount"
                        + " FROM tender t JOIN payment_method m ON m.id = t.payment_method_id WHERE t.shift_id=?" + LIVE_TENDER
                        + " GROUP BY m.code, t.direction ORDER BY m.code, t.direction")
                .param(id).query(TenderTotal.class).list();
        List<CashMovement> moves = jdbc.sql("SELECT id, shift_id, movement_type, amount, reference, reason_code, recorded_by, recorded_at"
                + " FROM cash_movement WHERE shift_id=? ORDER BY id").param(id).query(CashMovement.class).list();
        Map<String, Object> inv = jdbc.sql("SELECT COUNT(*) AS n, COALESCE(SUM(net_total),0) AS total FROM sales_invoice"
                + " WHERE shift_id=? AND status <> 'VOIDED'").param(id).query().singleRow();
        long drafts = jdbc.sql("SELECT COUNT(*) FROM bill WHERE shift_id=? AND status='DRAFT'").param(id).query(Long.class).single();
        BigDecimal expected = "OPEN".equals(s.status()) ? expectedCash(s) : s.expectedCash();
        return new ShiftSummary(s, terminals.get(s.terminalId()), ((Number) inv.get("n")).longValue(), (BigDecimal) inv.get("total"),
                tenders, moves, expected, drafts);
    }

    public Shift get(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM shift WHERE id=?").param(id).query(Shift.class).optional()
                .orElseThrow(() -> BusinessException.notFound("SAL-404-SHIFT", "Shift " + id + " does not exist."));
    }

    /** The open shift on a terminal, if any. */
    public java.util.Optional<Shift> currentOnTerminal(long terminalId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM shift WHERE terminal_id=? AND status='OPEN'").param(terminalId)
                .query(Shift.class).optional();
    }

    public List<Shift> search(Long locationId, LocalDate date, String status) {
        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + " FROM shift WHERE 1=1");
        Map<String, Object> p = new HashMap<>();
        if (locationId != null) {
            CurrentUser.requireLocation(locationId);
            sql.append(" AND location_id=:loc");
            p.put("loc", locationId);
        } else if (!CurrentUser.allLocations()) {
            if (CurrentUser.locationIds().isEmpty()) {
                return List.of();
            }
            sql.append(" AND location_id IN (:locs)");
            p.put("locs", CurrentUser.locationIds());
        }
        if (date != null) {
            sql.append(" AND business_date=:d");
            p.put("d", date);
        }
        if (status != null) {
            sql.append(" AND status=:s");
            p.put("s", status);
        }
        sql.append(" ORDER BY opened_at DESC LIMIT 200");
        return jdbc.sql(sql.toString()).params(p).query(Shift.class).list();
    }

    /** Locks the shift row (used by finalize, cash movements and close so expected cash is consistent). */
    public Shift lock(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM shift WHERE id=? FOR UPDATE").param(id).query(Shift.class).optional()
                .orElseThrow(() -> BusinessException.notFound("SAL-404-SHIFT", "Shift " + id + " does not exist."));
    }

    /** Tenders of a voided invoice no longer count: the money went back to the customer at the void. */
    static final String LIVE_TENDER = " AND NOT EXISTS (SELECT 1 FROM sales_invoice vi WHERE vi.id = t.sales_invoice_id AND vi.status='VOIDED')";

    /** Cash that should be in the drawer now: float + cash receipts - cash refunds + pay-ins - pay-outs/deposits. */
    public BigDecimal expectedCash(Shift s) {
        BigDecimal tender = jdbc.sql("SELECT COALESCE(SUM(CASE WHEN t.direction='RECEIPT' THEN t.amount ELSE -t.amount END),0)"
                        + " FROM tender t JOIN payment_method m ON m.id = t.payment_method_id WHERE t.shift_id=? AND m.is_cash" + LIVE_TENDER)
                .param(s.id()).query(BigDecimal.class).single();
        BigDecimal moves = jdbc.sql("SELECT COALESCE(SUM(CASE WHEN movement_type='PAY_IN' THEN amount ELSE -amount END),0)"
                + " FROM cash_movement WHERE shift_id=?").param(s.id()).query(BigDecimal.class).single();
        return s.openingFloat().add(tender).add(moves).setScale(2, java.math.RoundingMode.UNNECESSARY);
    }

    /**
     * The shift's own cashier may operate it; anyone else at the location must be a supervisor (holds
     * POS_DISCOUNT_OVERRIDE: floor supervisor, branch manager). Cashiers also hold POS_SHIFT_MANAGE, so that
     * permission alone must not let one cashier close another's drawer.
     */
    public static void requireOperator(Shift s) {
        CurrentUser.requireLocation(s.locationId());
        if (!s.cashierUserId().equals(CurrentUser.id()) && !CurrentUser.has("POS_DISCOUNT_OVERRIDE")) {
            throw BusinessException.forbidden("SAL-403-SHIFT-OWNER", "Only the shift's cashier or a supervisor can do this.");
        }
    }
}
