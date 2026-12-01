package com.tre.sales.returns;

import com.tre.commons.api.PageResponse;
import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.numbering.DocumentNumberAllocator;
import com.tre.commons.reference.RefLocation;
import com.tre.commons.reference.ReferenceData;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.time.BusinessClock;
import com.tre.sales.creditnote.CreditNoteService;
import com.tre.sales.creditnote.CreditNoteService.CreditNote;
import com.tre.sales.event.SalesEvents;
import com.tre.sales.event.SalesEvents.ReturnStockLine;
import com.tre.sales.override.OverrideService;
import com.tre.sales.override.OverrideTokens.Grant;
import com.tre.sales.returns.ReturnCalculator.Amounts;
import com.tre.sales.returns.ReturnDtos.QuoteLine;
import com.tre.sales.returns.ReturnDtos.RefundInput;
import com.tre.sales.returns.ReturnDtos.RefundTender;
import com.tre.sales.returns.ReturnDtos.ReturnDetail;
import com.tre.sales.returns.ReturnDtos.ReturnLineInput;
import com.tre.sales.returns.ReturnDtos.ReturnQuote;
import com.tre.sales.returns.ReturnDtos.ReturnRequest;
import com.tre.sales.returns.ReturnDtos.ReturnableInvoice;
import com.tre.sales.returns.ReturnDtos.ReturnableLine;
import com.tre.sales.returns.ReturnDtos.SalesReturn;
import com.tre.sales.returns.ReturnDtos.SalesReturnLine;
import com.tre.sales.shift.ShiftService;
import com.tre.sales.shift.ShiftService.Shift;
import com.tre.sales.terminal.TerminalService;
import com.tre.sales.terminal.TerminalService.Terminal;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Customer returns against a posted invoice (WITH_BILL), settled by refund, credit note or exchange (a credit note spent
 * on the next bill). Rules, all from settings so they can be changed without code:
 * <ul>
 *   <li>BR-RET-01 {@code return.window-days} after the invoice date (per category); later needs RETURN_OUTSIDE_WINDOW.</li>
 *   <li>BR-RET-04 {@code return.cut-fabric-returnable}: when false, cut fabric only comes back as DAMAGED or VENDOR_DEFECT.</li>
 *   <li>BR-RET-02 {@code return.cash-refund-limit}: more cash than this needs CASH_REFUND_ABOVE_LIMIT.</li>
 *   <li>BR-RET-05 value: the paid amount in proportion to the quantity ({@link ReturnCalculator}); GST follows the
 *       invoice line, so the credit note reverses exactly the tax that was charged.</li>
 * </ul>
 * The invoice must have its stock issued (stock_status ISSUED) and must not be voided. Returns without a bill are not in
 * R1 (DEC-T64). Goods go to RETURNS / DAMAGED / REJECTED through the {@code sales.return-posted} event.
 */
@Service
public class ReturnService {

    static final String DOC_TYPE = "SALES_RETURN";

    private record InvoiceRow(long id, String invoiceNumber, long locationId, LocalDate invoiceDate, Long customerId, String customerName,
            BigDecimal netTotal, String status, String stockStatus) {
    }

    private record LineRow(long id, int lineNo, long variantId, String skuCode, String description, String hsnCode, Long rollId,
            String uomCode, BigDecimal quantity, BigDecimal returnedQty, BigDecimal unitPrice, BigDecimal netAmount, BigDecimal taxableValue,
            BigDecimal gstRate, BigDecimal cgstAmount, BigDecimal sgstAmount, BigDecimal igstAmount, BigDecimal cessAmount,
            String categoryCode) {

        Amounts amounts() {
            return new Amounts(netAmount, taxableValue, cgstAmount, sgstAmount, igstAmount, cessAmount);
        }
    }

    private record Method(long id, String code, boolean isCash, boolean requiresReference, boolean allowsRefund, boolean active) {
    }

    /** One computed line of a return. */
    private record Computed(LineRow line, ReturnLineInput in, String zone, Amounts amounts) {
    }

    private record Plan(InvoiceRow invoice, List<Computed> lines, Amounts total, boolean outsideWindow, int windowDays) {
    }

    private static final String LINE_SQL = "SELECT l.id, l.line_no, l.variant_id, l.sku_code, l.description, l.hsn_code, l.roll_id, l.uom_code,"
            + " l.quantity, l.returned_qty, l.unit_price, l.net_amount, l.taxable_value, l.gst_rate, l.cgst_amount, l.sgst_amount, l.igst_amount,"
            + " l.cess_amount, JSON_UNQUOTE(JSON_EXTRACT(b.catalog_snapshot, '$.categoryCode')) AS category_code"
            + " FROM sales_invoice_line l JOIN bill_line b ON b.id = l.bill_line_id WHERE l.sales_invoice_id=? ORDER BY l.line_no";
    private static final String INVOICE_SQL = "SELECT id, invoice_number, location_id, invoice_date, customer_id, customer_name, net_total,"
            + " status, stock_status FROM sales_invoice WHERE id=?";

    private final JdbcClient jdbc;
    private final ReferenceData reference;
    private final BusinessClock clock;
    private final ShiftService shifts;
    private final TerminalService terminals;
    private final OverrideService overrides;
    private final CreditNoteService creditNotes;
    private final DocumentNumberAllocator numbers;
    private final SalesEvents events;
    private final AuditWriter audit;

    ReturnService(JdbcClient jdbc, ReferenceData reference, BusinessClock clock, ShiftService shifts, TerminalService terminals,
            OverrideService overrides, CreditNoteService creditNotes, DocumentNumberAllocator numbers, SalesEvents events, AuditWriter audit) {
        this.jdbc = jdbc;
        this.reference = reference;
        this.clock = clock;
        this.shifts = shifts;
        this.terminals = terminals;
        this.overrides = overrides;
        this.creditNotes = creditNotes;
        this.numbers = numbers;
        this.events = events;
        this.audit = audit;
    }

    /**
     * What can still come back on an invoice. Any branch may take a return (one GSTIN), so the lookup is not limited to
     * the caller's locations; only cashiers with POS_RETURN reach it.
     */
    public ReturnableInvoice returnable(String invoiceNumber) {
        Long id = jdbc.sql("SELECT id FROM sales_invoice WHERE invoice_number=?").param(invoiceNumber.strip().toUpperCase(Locale.ROOT))
                .query(Long.class).optional()
                .orElseThrow(() -> BusinessException.notFound("SAL-404-INVOICE", "Invoice " + invoiceNumber + " does not exist."));
        InvoiceRow inv = invoice(id, false);
        LocalDate day = clock.businessDate();
        List<LineRow> lines = lines(id);
        int window = windowDays(lines, day, inv.locationId());
        List<ReturnableLine> out = lines.stream().map(l -> new ReturnableLine(l.id(), l.lineNo(), l.skuCode(), l.description(), l.uomCode(),
                l.rollId() != null, l.quantity(), l.returnedQty(), l.quantity().subtract(l.returnedQty()), l.unitPrice(), l.netAmount())).toList();
        return new ReturnableInvoice(inv.id(), inv.invoiceNumber(), inv.invoiceDate(), inv.locationId(), inv.status(), inv.stockStatus(),
                inv.customerId(), inv.customerName(), inv.netTotal(), outside(inv, day, window), window, out);
    }

    /** The amounts a return would pay back, with every rule checked except approvals and tenders. */
    public ReturnQuote quote(ReturnRequest r) {
        LocalDate day = clock.businessDate();
        Plan plan = plan(r, day, false);
        BigDecimal limit = reference.decimalSetting("return.cash-refund-limit", day, plan.invoice().locationId());
        List<QuoteLine> lines = plan.lines().stream().map(c -> new QuoteLine(c.line().id(), c.in().quantity(), c.zone(),
                c.amounts().value())).toList();
        Amounts t = plan.total();
        return new ReturnQuote(t.value(), t.taxable(), t.cgst(), t.sgst(), t.igst(), t.cess(), plan.outsideWindow(), plan.windowDays(),
                limit, lines);
    }

    /** Posts the return in one transaction (called inside the idempotency transaction). */
    @Transactional(propagation = Propagation.MANDATORY)
    public ReturnDetail post(ReturnRequest r) {
        LocalDate day = clock.businessDate();
        Terminal terminal = terminals.requireActive(r.terminalId());
        Shift open = shifts.currentOnTerminal(terminal.id()).orElseThrow(() -> BusinessException.unprocessable("SAL-422-NO-OPEN-SHIFT",
                "Open a shift on terminal " + terminal.code() + " before taking a return."));
        if (!open.cashierUserId().equals(CurrentUser.id())) {
            throw BusinessException.forbidden("SAL-403-SHIFT-OWNER", "The open shift on " + terminal.code() + " belongs to another cashier.");
        }
        Shift shift = shifts.lock(open.id());
        if (!"OPEN".equals(shift.status())) {
            throw BusinessException.conflict("SAL-409-SHIFT-CLOSED", "The shift was closed. Open a new shift and try again.");
        }
        RefLocation loc = reference.requireActiveLocation(shift.locationId());
        Plan plan = plan(r, day, true);
        InvoiceRow inv = plan.invoice();
        Amounts total = plan.total();
        if (r.expectedValue() != null && r.expectedValue().compareTo(total.value()) != 0) {
            throw BusinessException.conflict("SAL-409-RETURN-VALUE-CHANGED", "The return value is " + total.value().toPlainString()
                    + ", not " + r.expectedValue().toPlainString() + ". Check it with the customer.");
        }

        Long windowOverrideId = null;
        if (plan.outsideWindow()) {
            Grant g = approval(r.windowOverrideToken(), "RETURN_OUTSIDE_WINDOW", inv, shift.locationId(), null,
                    "SAL-403-RETURN-WINDOW", "Invoice " + inv.invoiceNumber() + " is older than the " + plan.windowDays()
                            + "-day return window. A branch manager must approve the return.");
            windowOverrideId = overrides.consume(g, null, null);
        }

        String mode = r.settlementMode();
        List<Method> methods = List.of();
        if ("REFUND".equals(mode)) {
            methods = checkRefunds(r.refunds(), total.value());
            BigDecimal cash = BigDecimal.ZERO;
            for (int i = 0; i < methods.size(); i++) {
                if (methods.get(i).isCash()) {
                    cash = cash.add(r.refunds().get(i).amount());
                }
            }
            if (cash.signum() > 0) {
                BigDecimal limit = reference.decimalSetting("return.cash-refund-limit", day, shift.locationId());
                if (cash.compareTo(limit) > 0) {
                    Grant g = approval(r.cashRefundOverrideToken(), "CASH_REFUND_ABOVE_LIMIT", inv, shift.locationId(), cash,
                            "SAL-403-CASH-REFUND-LIMIT", "A cash refund of " + cash.toPlainString() + " is above the limit of "
                                    + limit.toPlainString() + ". A branch manager must approve it, or refund by card or UPI or give a credit note.");
                    overrides.consume(g, null, cash);
                }
                BigDecimal drawer = shifts.expectedCash(shift);
                if (cash.compareTo(drawer) > 0) {
                    throw BusinessException.unprocessable("SAL-422-DRAWER-SHORT", "The drawer should hold " + drawer.toPlainString()
                            + ", less than the cash refund of " + cash.toPlainString() + ".");
                }
            }
        } else if (r.refunds() != null && !r.refunds().isEmpty()) {
            throw BusinessException.badRequest("SAL-400-REFUNDS", "Refund payments are only sent with settlementMode REFUND.");
        }

        String fy = BusinessClock.fyCode(day);
        String number = numbers.next(DOC_TYPE, loc.locationId(), loc.code(), fy, "R");
        var keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO sales_return (return_number, fy_code, location_id, shift_id, original_invoice_id, return_type, customer_id,"
                        + " reason_code, override_id, taxable_total, cgst_total, sgst_total, igst_total, cess_total, return_value, settlement_mode,"
                        + " created_by) VALUES (?,?,?,?,?,'WITH_BILL',?,?,?,?,?,?,?,?,?,?,?)")
                .params(number, fy, loc.locationId(), shift.id(), inv.id(), inv.customerId(), r.reasonCode(), windowOverrideId,
                        total.taxable(), total.cgst(), total.sgst(), total.igst(), total.cess(), total.value(), mode, CurrentUser.id())
                .update(keys);
        long returnId = keys.getKey().longValue();

        List<ReturnStockLine> stock = new ArrayList<>();
        for (int i = 0; i < plan.lines().size(); i++) {
            Computed c = plan.lines().get(i);
            Amounts a = c.amounts();
            var lineKey = new GeneratedKeyHolder();
            jdbc.sql("INSERT INTO sales_return_line (sales_return_id, line_no, original_invoice_line_id, variant_id, roll_id, quantity,"
                            + " item_condition, target_zone, hsn_code, gst_rate, taxable_value, cgst_amount, sgst_amount, igst_amount, cess_amount,"
                            + " line_value) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
                    .params(returnId, i + 1, c.line().id(), c.line().variantId(), c.line().rollId(), c.in().quantity(), c.in().condition(),
                            c.zone(), c.line().hsnCode(), c.line().gstRate(), a.taxable(), a.cgst(), a.sgst(), a.igst(), a.cess(), a.value())
                    .update(lineKey);
            int rows = jdbc.sql("UPDATE sales_invoice_line SET returned_qty = returned_qty + ? WHERE id=? AND returned_qty + ? <= quantity")
                    .params(c.in().quantity(), c.line().id(), c.in().quantity()).update();
            if (rows == 0) {
                throw BusinessException.conflict("SAL-409-RETURNED", "Line " + c.line().lineNo() + " was returned meanwhile. Reload the invoice.");
            }
            stock.add(new ReturnStockLine(lineKey.getKey().longValue(), c.line().id(), c.line().variantId(), c.in().quantity(), c.zone()));
        }
        BigDecimal open2 = jdbc.sql("SELECT COALESCE(SUM(quantity - returned_qty),0) FROM sales_invoice_line WHERE sales_invoice_id=?")
                .param(inv.id()).query(BigDecimal.class).single();
        jdbc.sql("UPDATE sales_invoice SET status=?, version=version+1 WHERE id=?")
                .params(open2.signum() == 0 ? "FULLY_RETURNED" : "PARTIALLY_RETURNED", inv.id()).update();

        for (int i = 0; i < methods.size(); i++) {
            RefundInput in = r.refunds().get(i);
            jdbc.sql("INSERT INTO tender (direction, sales_return_id, payment_method_id, amount, reference_no, shift_id)"
                            + " VALUES ('REFUND',?,?,?,?,?)")
                    .params(returnId, methods.get(i).id(), in.amount(), trim(in.referenceNo()), shift.id()).update();
        }
        if (!"REFUND".equals(mode)) {
            creditNotes.issue(returnId, loc, inv.customerId(), total.value(), day);
        }
        events.returnPosted(returnId, number, loc.locationId(), day, inv.id(), stock);
        Map<String, Object> changes = new LinkedHashMap<>();
        changes.put("invoice", inv.invoiceNumber());
        changes.put("value", total.value());
        changes.put("settlement", mode);
        changes.put("lines", plan.lines().size());
        if (plan.outsideWindow()) {
            changes.put("outsideWindow", true);
        }
        audit.record("RETURN_POSTED", "sales_return", returnId, loc.locationId(), r.reasonCode(), number, changes);
        return detailInternal(returnId);
    }

    public ReturnDetail detail(long id) {
        SalesReturn sr = header(id);
        CurrentUser.requireLocation(sr.locationId());
        return detailInternal(id);
    }

    public PageResponse<SalesReturn> search(Long locationId, LocalDate from, LocalDate to, Long invoiceId, int page, int size) {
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
            where.append(" AND created_at >= :from");
            p.put("from", utcStart(from));
        }
        if (to != null) {
            where.append(" AND created_at < :to");
            p.put("to", utcStart(to.plusDays(1)));
        }
        if (invoiceId != null) {
            where.append(" AND original_invoice_id=:inv");
            p.put("inv", invoiceId);
        }
        int s = Math.min(Math.max(size, 1), 200);
        int pg = Math.max(page, 0);
        long total = jdbc.sql("SELECT COUNT(*) FROM sales_return" + where).params(p).query(Long.class).single();
        p.put("lim", s);
        p.put("off", (long) pg * s);
        List<SalesReturn> rows = jdbc.sql("SELECT " + ReturnDtos.RETURN_COLUMNS + " FROM sales_return" + where
                + " ORDER BY created_at DESC, id DESC LIMIT :lim OFFSET :off").params(p).query(SalesReturn.class).list();
        return PageResponse.of(rows, pg, s, total);
    }

    ReturnDetail detailInternal(long id) {
        SalesReturn sr = header(id);
        List<SalesReturnLine> lines = jdbc.sql("SELECT " + ReturnDtos.LINE_COLUMNS + " FROM sales_return_line WHERE sales_return_id=?"
                + " ORDER BY line_no").param(id).query(SalesReturnLine.class).list();
        List<RefundTender> refunds = jdbc.sql("SELECT t.id, m.code AS method_code, t.amount, t.reference_no, t.recorded_at FROM tender t"
                + " JOIN payment_method m ON m.id = t.payment_method_id WHERE t.sales_return_id=? ORDER BY t.id").param(id)
                .query(RefundTender.class).list();
        String invNo = sr.originalInvoiceId() == null ? null : jdbc.sql("SELECT invoice_number FROM sales_invoice WHERE id=?")
                .param(sr.originalInvoiceId()).query(String.class).single();
        CreditNote cn = creditNotes.forReturn(id).orElse(null);
        return new ReturnDetail(sr, invNo, lines, refunds, cn);
    }

    // ---------------------------------------------------------------- rules

    private Plan plan(ReturnRequest r, LocalDate day, boolean lock) {
        InvoiceRow inv = invoice(r.invoiceId(), lock);
        if ("VOIDED".equals(inv.status())) {
            throw BusinessException.unprocessable("SAL-422-INVOICE-VOIDED", "Invoice " + inv.invoiceNumber() + " was voided.");
        }
        if (!"ISSUED".equals(inv.stockStatus())) {
            throw BusinessException.conflict("SAL-409-STOCK-NOT-ISSUED", "Stock of invoice " + inv.invoiceNumber() + " is "
                    + inv.stockStatus() + ", not issued yet. " + ("PENDING".equals(inv.stockStatus()) ? "Try again in a minute."
                    : "The branch manager must clear the stock exception first."));
        }
        List<LineRow> all = lines(inv.id());
        Map<Long, LineRow> byId = new HashMap<>();
        all.forEach(l -> byId.put(l.id(), l));
        Set<Long> seen = new HashSet<>();
        List<Computed> out = new ArrayList<>();
        Amounts total = Amounts.ZERO;
        int window = Integer.MAX_VALUE;
        for (ReturnLineInput in : r.lines()) {
            LineRow l = byId.get(in.invoiceLineId());
            if (l == null) {
                throw BusinessException.unprocessable("SAL-422-RETURN-LINE", "Line " + in.invoiceLineId() + " is not on invoice "
                        + inv.invoiceNumber() + ".");
            }
            if (!seen.add(l.id())) {
                throw BusinessException.badRequest("SAL-400-RETURN-LINE-TWICE", "Line " + l.lineNo() + " is listed twice.");
            }
            BigDecimal left = l.quantity().subtract(l.returnedQty());
            if (in.quantity().compareTo(left) > 0) {
                throw BusinessException.unprocessable("SAL-422-RETURN-QTY", "Only " + left.stripTrailingZeros().toPlainString() + " of line "
                        + l.lineNo() + " (" + l.skuCode() + ") can still be returned.");
            }
            int decimals = l.rollId() != null ? 3 : 0;
            if (in.quantity().stripTrailingZeros().scale() > decimals) {
                throw BusinessException.unprocessable("SAL-422-QTY-DECIMALS", l.skuCode() + " is returned in whole units.");
            }
            if (l.rollId() != null && "RESALEABLE".equals(in.condition())
                    && !booleanSetting("return.cut-fabric-returnable", day, inv.locationId(), l.categoryCode())) {
                throw BusinessException.unprocessable("SAL-422-CUT-FABRIC", "Cut fabric is taken back only as damaged or with a vendor "
                        + "defect (BR-RET-04).");
            }
            window = Math.min(window, intSetting("return.window-days", day, inv.locationId(), l.categoryCode()));
            Amounts earlier = earlierReturns(l.id());
            Amounts a = ReturnCalculator.forQuantity(l.quantity(), l.returnedQty(), in.quantity(), l.amounts(), earlier);
            if (a.value().signum() <= 0 || a.taxable().signum() < 0) {
                throw BusinessException.unprocessable("SAL-422-RETURN-ZERO", "Line " + l.lineNo() + " has no value left to return.");
            }
            out.add(new Computed(l, in, zone(in.condition()), a));
            total = new Amounts(total.value().add(a.value()), total.taxable().add(a.taxable()), total.cgst().add(a.cgst()),
                    total.sgst().add(a.sgst()), total.igst().add(a.igst()), total.cess().add(a.cess()));
        }
        return new Plan(inv, out, total, outside(inv, day, window), window);
    }

    private static boolean outside(InvoiceRow inv, LocalDate day, int windowDays) {
        return ChronoUnit.DAYS.between(inv.invoiceDate(), day) > windowDays;
    }

    private int windowDays(List<LineRow> lines, LocalDate day, long locationId) {
        int w = Integer.MAX_VALUE;
        for (LineRow l : lines) {
            w = Math.min(w, intSetting("return.window-days", day, locationId, l.categoryCode()));
        }
        return w == Integer.MAX_VALUE ? reference.intSetting("return.window-days", day, locationId) : w;
    }

    private int intSetting(String key, LocalDate day, long locationId, String category) {
        return reference.setting(key, day, locationId, category, null).map(n -> n.asInt())
                .orElseThrow(() -> BusinessException.unprocessable("SAL-422-SETTING", "Setting " + key + " is missing."));
    }

    private boolean booleanSetting(String key, LocalDate day, long locationId, String category) {
        return reference.setting(key, day, locationId, category, null).map(n -> n.asBoolean())
                .orElseThrow(() -> BusinessException.unprocessable("SAL-422-SETTING", "Setting " + key + " is missing."));
    }

    static String zone(String condition) {
        return switch (condition) {
            case "RESALEABLE" -> "RETURNS";
            case "DAMAGED" -> "DAMAGED";
            case "VENDOR_DEFECT" -> "REJECTED";
            default -> throw new IllegalArgumentException(condition);
        };
    }

    /** A missing token answers 403 with what the POS needs to ask a manager; a token is checked and bound to the invoice. */
    private Grant approval(String token, String action, InvoiceRow inv, long locationId, BigDecimal value, String code, String message) {
        if (token == null || token.isBlank()) {
            throw new BusinessException(HttpStatus.FORBIDDEN, code, message,
                    Map.of("overrideAction", action, "referenceType", "SALES_INVOICE", "referenceId", inv.invoiceNumber()));
        }
        return overrides.check(token, action, "SALES_INVOICE", inv.invoiceNumber(), locationId, value);
    }

    private List<Method> checkRefunds(List<RefundInput> refunds, BigDecimal value) {
        if (refunds == null || refunds.isEmpty()) {
            throw BusinessException.badRequest("SAL-400-REFUNDS", "A refund needs at least one payment line.");
        }
        List<Method> out = new ArrayList<>();
        BigDecimal sum = BigDecimal.ZERO;
        for (RefundInput in : refunds) {
            Method m = jdbc.sql("SELECT id, code, is_cash, requires_reference, allows_refund, active FROM payment_method WHERE code=?")
                    .param(in.methodCode().strip().toUpperCase(Locale.ROOT)).query(Method.class).optional()
                    .filter(x -> x.active() && x.allowsRefund())
                    .orElseThrow(() -> BusinessException.unprocessable("SAL-422-REFUND-METHOD", "Refunds cannot be paid by "
                            + in.methodCode() + "."));
            if (m.requiresReference() && trim(in.referenceNo()) == null) {
                throw BusinessException.unprocessable("SAL-422-TENDER-REFERENCE", m.code() + " refunds need the approval or UTR reference.");
            }
            out.add(m);
            sum = sum.add(in.amount());
        }
        if (sum.compareTo(value) != 0) {
            throw BusinessException.unprocessable("SAL-422-REFUND-TOTAL", "Refund payments add up to " + sum.setScale(2).toPlainString()
                    + " but the return value is " + value.toPlainString() + ".");
        }
        return out;
    }

    private InvoiceRow invoice(long id, boolean lock) {
        return jdbc.sql(INVOICE_SQL + (lock ? " FOR UPDATE" : "")).param(id).query(InvoiceRow.class).optional()
                .orElseThrow(() -> BusinessException.notFound("SAL-404-INVOICE", "Invoice " + id + " does not exist."));
    }

    private List<LineRow> lines(long invoiceId) {
        return jdbc.sql(LINE_SQL).param(invoiceId).query(LineRow.class).list();
    }

    private Amounts earlierReturns(long invoiceLineId) {
        return jdbc.sql("SELECT COALESCE(SUM(line_value),0) AS value, COALESCE(SUM(taxable_value),0) AS taxable,"
                        + " COALESCE(SUM(cgst_amount),0) AS cgst, COALESCE(SUM(sgst_amount),0) AS sgst, COALESCE(SUM(igst_amount),0) AS igst,"
                        + " COALESCE(SUM(cess_amount),0) AS cess FROM sales_return_line WHERE original_invoice_line_id=?")
                .param(invoiceLineId).query(Amounts.class).single();
    }

    private SalesReturn header(long id) {
        return jdbc.sql("SELECT " + ReturnDtos.RETURN_COLUMNS + " FROM sales_return WHERE id=?").param(id).query(SalesReturn.class)
                .optional().orElseThrow(() -> BusinessException.notFound("SAL-404-RETURN", "Return " + id + " does not exist."));
    }

    /** created_at is UTC; a business day starts at midnight Asia/Kolkata. */
    private static java.time.LocalDateTime utcStart(LocalDate d) {
        return d.atStartOfDay(BusinessClock.BUSINESS_ZONE).withZoneSameInstant(java.time.ZoneOffset.UTC).toLocalDateTime();
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
