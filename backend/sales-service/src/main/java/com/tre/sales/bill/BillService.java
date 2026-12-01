package com.tre.sales.bill;

import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.reference.ReferenceData;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.time.BusinessClock;
import com.tre.sales.SalesErrors;
import com.tre.sales.bill.BillDtos.AbandonRequest;
import com.tre.sales.bill.BillDtos.AddLineRequest;
import com.tre.sales.bill.BillDtos.Bill;
import com.tre.sales.bill.BillDtos.BillLine;
import com.tre.sales.bill.BillDtos.BillView;
import com.tre.sales.bill.BillDtos.DiscountRequest;
import com.tre.sales.bill.BillDtos.LineView;
import com.tre.sales.config.SalesProperties;
import com.tre.sales.customer.CustomerService;
import com.tre.sales.customer.CustomerService.Customer;
import com.tre.sales.event.SalesEvents;
import com.tre.sales.invoice.InvoiceCalculator;
import com.tre.sales.invoice.InvoiceCalculator.LineAmounts;
import com.tre.sales.invoice.InvoiceCalculator.LineInput;
import com.tre.sales.override.OverrideService;
import com.tre.sales.override.OverrideTokens.Grant;
import com.tre.sales.remote.CatalogClient.Variant;
import com.tre.sales.remote.InventoryClient.Reservation;
import com.tre.sales.remote.InventoryClient.Roll;
import com.tre.sales.remote.Remote;
import com.tre.sales.remote.Remote.PriceQuote;
import com.tre.sales.shift.ShiftService;
import com.tre.sales.shift.ShiftService.Shift;
import com.tre.sales.terminal.TerminalService;
import com.tre.sales.terminal.TerminalService.Terminal;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Draft POS bills: scanning, quantities, discounts, customer, abandon. Remote calls (catalog, inventory) are made
 * outside database transactions; each change is then applied in a short transaction that locks the bill row.
 * Stock is reserved per line at inventory (refType POS_BILL_LINE, refId = line uuid), so a repeated call never
 * reserves twice.
 */
@Service
public class BillService {

    static final String BILL_COLUMNS = "id, bill_uuid, terminal_id, shift_id, location_id, customer_id, cashier_user_id, price_list_id,"
            + " bill_discount_pct, bill_discount_override_id, status, started_at, last_activity_at, abandoned_reason, version";
    static final String LINE_COLUMNS = "id, bill_id, line_no, line_uuid, variant_id, scanned_code, roll_id, quantity, uom_code, unit_mrp,"
            + " unit_price, line_discount_pct, discount_override_id, reservation_id, CAST(catalog_snapshot AS CHAR) AS catalog_snapshot,"
            + " added_at";
    private static final Logger log = LoggerFactory.getLogger(BillService.class);

    /** What the line was priced and taxed on, frozen at scan time (bill_line.catalog_snapshot). */
    public record Snapshot(long priceListId, Long priceItemId, boolean branchOverride, String skuCode, String description,
            String categoryCode, String hsnCode, String trackingType, int uomDecimals, BigDecimal minCutLength, BigDecimal cutIncrement,
            boolean remnant, String zone, String rollBarcode, String fetchedAt) {
    }

    private final JdbcClient jdbc;
    private final Remote remote;
    private final TerminalService terminals;
    private final ShiftService shifts;
    private final CustomerService customers;
    private final ReferenceData reference;
    private final BusinessClock clock;
    private final OverrideService overrides;
    private final DiscountLimits limits;
    private final SalesEvents events;
    private final AuditWriter audit;
    private final ObjectMapper mapper;
    private final SalesProperties properties;
    private final TransactionTemplate tx;

    BillService(JdbcClient jdbc, Remote remote, TerminalService terminals, ShiftService shifts, CustomerService customers,
            ReferenceData reference, BusinessClock clock, OverrideService overrides, DiscountLimits limits, SalesEvents events,
            AuditWriter audit, ObjectMapper mapper, SalesProperties properties, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.remote = remote;
        this.terminals = terminals;
        this.shifts = shifts;
        this.customers = customers;
        this.reference = reference;
        this.clock = clock;
        this.overrides = overrides;
        this.limits = limits;
        this.events = events;
        this.audit = audit;
        this.mapper = mapper;
        this.properties = properties;
        this.tx = new TransactionTemplate(txManager);
    }

    // ------------------------------------------------------------------ scan

    public BillView addLine(String billUuid, AddLineRequest r) {
        String uuid = billUuid.toLowerCase(Locale.ROOT);
        String lineUuid = r.lineUuid().toLowerCase(Locale.ROOT);
        Optional<Bill> existing = find(uuid);
        Context ctx = existing.map(this::contextOf).orElseGet(() -> newContext(r));
        if (existing.isPresent()) {
            requireDraftOwner(existing.get());
            Optional<BillLine> same = line(lineUuid);
            if (same.isPresent()) {
                if (same.get().billId() != existing.get().id()) {
                    throw BusinessException.conflict("SAL-409-LINE-UUID", "This line id is already used on another bill.");
                }
                return view(uuid);
            }
            Integer count = jdbc.sql("SELECT COUNT(*) FROM bill_line WHERE bill_id=?").param(existing.get().id()).query(Integer.class).single();
            if (count >= properties.maxLinesPerBill()) {
                throw BusinessException.unprocessable("SAL-422-BILL-FULL", "A bill can hold at most " + properties.maxLinesPerBill()
                        + " lines. Finish this bill and start another.");
            }
        }
        Scan scan = resolve(r.scannedCode().strip(), ctx.locationId());
        PriceQuote quote = remote.price(scan.variant().variantId(), ctx.locationId(), clock.nowUtc());
        if (existing.isPresent() && existing.get().priceListId() != quote.priceListId()) {
            throw BusinessException.conflict("SAL-409-PRICE-LIST", "The price list changed while this bill was open. Start a new bill.");
        }
        BigDecimal qty = checkQuantity(scan.variant(), scan.roll(), r.quantity());
        boolean remnant = scan.roll() != null && ("REMNANT".equals(scan.roll().zone()) || "REMNANT".equals(scan.roll().status()));
        BigDecimal price = remnant && quote.price().remnantPrice() != null ? quote.price().remnantPrice() : quote.price().sellingPrice();
        String zone = scan.roll() == null ? "SALEABLE" : scan.roll().zone();
        Snapshot snap = new Snapshot(quote.priceListId(), quote.price().priceItemId(), quote.price().branchOverride(),
                scan.variant().skuCode(), scan.variant().description(), scan.variant().categoryCode(), scan.variant().hsnCode(),
                scan.variant().trackingType(), scan.variant().uomDecimals(), scan.variant().minCutLength(), scan.variant().cutIncrement(),
                remnant, zone, scan.roll() == null ? null : scan.roll().rollBarcode(), clock.nowUtc().toString());

        Reservation res = remote.reserve(lineUuid, scan.variant().variantId(), ctx.locationId(), zone,
                scan.roll() == null ? null : scan.roll().rollBarcode(), qty);
        try {
            tx.executeWithoutResult(s -> {
                Bill bill = existing.isPresent() ? lockDraft(uuid) : createBill(uuid, ctx, quote.priceListId());
                int lineNo = jdbc.sql("SELECT COALESCE(MAX(line_no),0)+1 FROM bill_line WHERE bill_id=?").param(bill.id())
                        .query(Integer.class).single();
                jdbc.sql("INSERT INTO bill_line (bill_id, line_no, line_uuid, variant_id, scanned_code, roll_id, quantity, uom_code,"
                                + " unit_mrp, unit_price, reservation_id, catalog_snapshot) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)")
                        .params(bill.id(), lineNo, lineUuid, scan.variant().variantId(), r.scannedCode().strip(),
                                scan.roll() == null ? null : scan.roll().id(), qty, scan.variant().stockUom(),
                                scan.variant().mrpApplicable() ? quote.price().mrp() : null, price, res.id(), mapper.writeValueAsString(snap))
                        .update();
                touch(bill.id());
            });
        } catch (RuntimeException e) {
            releaseQuietly(res.id(), "BILL_LINE_FAILED");
            if (e instanceof DuplicateKeyException) {
                throw BusinessException.conflict("SAL-409-LINE-UUID", "This line id is already used. Scan again.");
            }
            throw e;
        }
        return view(uuid);
    }

    public BillView changeQuantity(String billUuid, String lineUuid, BigDecimal quantity) {
        Bill bill = require(billUuid);
        requireDraftOwner(bill);
        BillLine l = requireLine(bill, lineUuid);
        Snapshot snap = snapshot(l);
        Variant v = remote.variant(l.variantId());
        Roll roll = snap.rollBarcode() == null ? null : remote.roll(snap.rollBarcode()).orElse(null);
        BigDecimal qty = checkQuantity(v, roll, quantity);
        if (qty.compareTo(l.quantity()) == 0) {
            return view(bill.billUuid());
        }
        Reservation res = remote.reserve(l.lineUuid(), l.variantId(), bill.locationId(), snap.zone(), snap.rollBarcode(), qty);
        tx.executeWithoutResult(s -> {
            Bill locked = lockDraft(bill.billUuid());
            int rows = jdbc.sql("UPDATE bill_line SET quantity=?, reservation_id=? WHERE id=? AND bill_id=?")
                    .params(qty, res.id(), l.id(), locked.id()).update();
            SalesErrors.requireUpdated(rows, "The bill line");
            touch(locked.id());
        });
        return view(bill.billUuid());
    }

    public BillView removeLine(String billUuid, String lineUuid) {
        Bill bill = require(billUuid);
        requireDraftOwner(bill);
        BillLine l = requireLine(bill, lineUuid);
        tx.executeWithoutResult(s -> {
            Bill locked = lockDraft(bill.billUuid());
            jdbc.sql("DELETE FROM bill_line WHERE id=? AND bill_id=?").params(l.id(), locked.id()).update();
            touch(locked.id());
            audit.record("BILL_LINE_REMOVED", "bill", locked.id(), locked.locationId(), null, null,
                    Map.of("sku", snapshot(l).skuCode(), "quantity", l.quantity()));
        });
        if (l.reservationId() != null) {
            releaseQuietly(l.reservationId(), "LINE_REMOVED");
        }
        return view(bill.billUuid());
    }

    // ------------------------------------------------------------------ discounts and customer

    public BillView discount(String billUuid, DiscountRequest r) {
        Bill bill = require(billUuid);
        requireDraftOwner(bill);
        boolean lineLevel = r.lineUuid() != null && !r.lineUuid().isBlank();
        BillLine line = lineLevel ? requireLine(bill, r.lineUuid()) : null;
        String category = line == null ? null : snapshot(line).categoryCode();
        var today = clock.businessDate();
        BigDecimal pct = r.percent().setScale(2, java.math.RoundingMode.UNNECESSARY);
        BigDecimal myLimit = limits.limitFor(CurrentUser.roles(), today, bill.locationId(), category);
        Grant grant = null;
        if (pct.compareTo(myLimit) > 0) {
            String action = lineLevel ? "LINE_DISCOUNT" : "BILL_DISCOUNT";
            String refType = lineLevel ? "BILL_LINE" : "BILL";
            String refId = lineLevel ? line.lineUuid() : bill.billUuid();
            if (r.overrideToken() == null || r.overrideToken().isBlank()) {
                throw new BusinessException(org.springframework.http.HttpStatus.FORBIDDEN, "SAL-403-DISCOUNT-LIMIT",
                        "A " + pct.toPlainString() + "% discount is above your limit of " + myLimit.toPlainString()
                                + "%. A supervisor must approve it.",
                        Map.of("limitPercent", myLimit, "overrideAction", action, "referenceType", refType, "referenceId", refId));
            }
            grant = overrides.check(r.overrideToken(), action, refType, refId, bill.locationId(), pct);
            BigDecimal supervisorLimit = limits.limitFor(grant.roles(), today, bill.locationId(), category);
            if (pct.compareTo(supervisorLimit) > 0) {
                throw BusinessException.forbidden("SAL-403-SUPERVISOR-LIMIT", grant.approvedByName() + " can approve up to "
                        + supervisorLimit.toPlainString() + "% only.");
            }
        }
        Grant approved = grant;
        tx.executeWithoutResult(s -> {
            Bill locked = lockDraft(bill.billUuid());
            Long overrideId = approved == null ? null : overrides.consume(approved, locked.id(), pct);
            if (lineLevel) {
                jdbc.sql("UPDATE bill_line SET line_discount_pct=?, discount_override_id=? WHERE id=? AND bill_id=?")
                        .params(pct, overrideId, line.id(), locked.id()).update();
            } else {
                jdbc.sql("UPDATE bill SET bill_discount_pct=?, bill_discount_override_id=? WHERE id=?")
                        .params(pct, overrideId, locked.id()).update();
            }
            touch(locked.id());
            Map<String, Object> changes = new HashMap<>();
            changes.put("percent", pct);
            changes.put("line", lineLevel ? line.lineUuid() : null);
            changes.put("approvedBy", approved == null ? null : approved.approvedBy());
            audit.record(lineLevel ? "LINE_DISCOUNT" : "BILL_DISCOUNT", "bill", locked.id(), locked.locationId(), null, null, changes);
        });
        return view(bill.billUuid());
    }

    public BillView setCustomer(String billUuid, Long customerId) {
        Bill bill = require(billUuid);
        requireDraftOwner(bill);
        if (customerId != null) {
            customers.get(customerId);
        }
        tx.executeWithoutResult(s -> {
            Bill locked = lockDraft(bill.billUuid());
            jdbc.sql("UPDATE bill SET customer_id=? WHERE id=?").params(customerId, locked.id()).update();
            touch(locked.id());
        });
        return view(bill.billUuid());
    }

    public BillView abandon(String billUuid, AbandonRequest r) {
        Bill bill = require(billUuid);
        if ("ABANDONED".equals(bill.status())) {
            return view(bill.billUuid());
        }
        requireDraftOwner(bill);
        tx.executeWithoutResult(s -> abandonLocked(bill.billUuid(), r.reason()));
        return view(bill.billUuid());
    }

    /** Used by the clean-up job (system actor) and by abandon. Publishes bill-abandoned so inventory releases stock. */
    boolean abandonLocked(String billUuid, String reason) {
        Bill locked = jdbc.sql("SELECT " + BILL_COLUMNS + " FROM bill WHERE bill_uuid=? FOR UPDATE").param(billUuid).query(Bill.class).single();
        if (!"DRAFT".equals(locked.status())) {
            return false;
        }
        jdbc.sql("UPDATE bill SET status='ABANDONED', abandoned_reason=?, version=version+1 WHERE id=?").params(reason, locked.id()).update();
        List<Long> reservations = jdbc.sql("SELECT reservation_id FROM bill_line WHERE bill_id=? AND reservation_id IS NOT NULL ORDER BY id")
                .param(locked.id()).query(Long.class).list();
        events.billAbandoned(locked.id(), locked.billUuid(), reason, reservations);
        audit.record("BILL_ABANDONED", "bill", locked.id(), locked.locationId(), reason, null, Map.of("lines", reservations.size()));
        return true;
    }

    // ------------------------------------------------------------------ reads

    public BillView view(String billUuid) {
        Bill bill = require(billUuid);
        CurrentUser.requireLocation(bill.locationId());
        List<BillLine> lines = lines(bill.id());
        List<LineInput> inputs = new ArrayList<>();
        for (BillLine l : lines) {
            inputs.add(new LineInput(l.lineUuid(), l.quantity(), l.unitPrice(), l.lineDiscountPct(), null));
        }
        boolean round = reference.booleanSetting("pos.rounding.invoice-to-rupee", clock.businessDate(), bill.locationId());
        InvoiceCalculator.Result calc = InvoiceCalculator.preview(inputs, bill.billDiscountPct(), round);
        List<LineView> views = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            BillLine l = lines.get(i);
            LineAmounts a = calc.lines().get(i);
            Snapshot s = snapshot(l);
            views.add(new LineView(l.lineUuid(), l.lineNo(), l.variantId(), s.skuCode(), s.description(), s.hsnCode(), l.scannedCode(),
                    s.rollBarcode(), s.remnant(), l.quantity(), l.uomCode(), l.unitMrp(), l.unitPrice(), l.lineDiscountPct(),
                    l.discountOverrideId() != null, a.gross(), a.lineDiscount(), a.billDiscountShare(), a.net(), l.reservationId()));
        }
        Customer customer = bill.customerId() == null ? null : customers.get(bill.customerId());
        BigDecimal myLimit = limits.limitFor(CurrentUser.roles(), clock.businessDate(), bill.locationId(), null);
        return new BillView(bill, customer, views, calc.totals(), myLimit);
    }

    public List<Bill> openBills(long terminalId) {
        Terminal t = terminals.get(terminalId);
        CurrentUser.requireLocation(t.locationId());
        return jdbc.sql("SELECT " + BILL_COLUMNS + " FROM bill WHERE terminal_id=? AND status='DRAFT' ORDER BY started_at")
                .param(terminalId).query(Bill.class).list();
    }

    // ------------------------------------------------------------------ helpers shared with finalize

    Optional<Bill> find(String billUuid) {
        return jdbc.sql("SELECT " + BILL_COLUMNS + " FROM bill WHERE bill_uuid=?").param(billUuid.toLowerCase(Locale.ROOT))
                .query(Bill.class).optional();
    }

    Bill require(String billUuid) {
        return find(billUuid).orElseThrow(() -> BusinessException.notFound("SAL-404-BILL", "Bill " + billUuid + " does not exist."));
    }

    Bill lockDraft(String billUuid) {
        Bill b = jdbc.sql("SELECT " + BILL_COLUMNS + " FROM bill WHERE bill_uuid=? FOR UPDATE").param(billUuid).query(Bill.class)
                .optional().orElseThrow(() -> BusinessException.notFound("SAL-404-BILL", "Bill " + billUuid + " does not exist."));
        if (!"DRAFT".equals(b.status())) {
            throw BusinessException.conflict("SAL-409-BILL-NOT-DRAFT", "This bill is already " + b.status().toLowerCase(Locale.ROOT) + ".");
        }
        return b;
    }

    List<BillLine> lines(long billId) {
        return jdbc.sql("SELECT " + LINE_COLUMNS + " FROM bill_line WHERE bill_id=? ORDER BY line_no").param(billId)
                .query(BillLine.class).list();
    }

    Snapshot snapshot(BillLine l) {
        return mapper.readValue(l.catalogSnapshot(), Snapshot.class);
    }

    static void requireDraftOwner(Bill b) {
        CurrentUser.requireLocation(b.locationId());
        if (!"DRAFT".equals(b.status())) {
            throw BusinessException.conflict("SAL-409-BILL-NOT-DRAFT", "This bill is already " + b.status().toLowerCase(Locale.ROOT) + ".");
        }
        if (!b.cashierUserId().equals(CurrentUser.id())) {
            throw BusinessException.forbidden("SAL-403-BILL-OWNER", "Only the cashier who started this bill can change it.");
        }
    }

    private Optional<BillLine> line(String lineUuid) {
        return jdbc.sql("SELECT " + LINE_COLUMNS + " FROM bill_line WHERE line_uuid=?").param(lineUuid).query(BillLine.class).optional();
    }

    private BillLine requireLine(Bill bill, String lineUuid) {
        return line(lineUuid.toLowerCase(Locale.ROOT)).filter(l -> l.billId() == bill.id())
                .orElseThrow(() -> BusinessException.notFound("SAL-404-LINE", "Line " + lineUuid + " is not on this bill."));
    }

    private record Context(long terminalId, long shiftId, long locationId, Long customerId) {
    }

    private record Scan(Variant variant, Roll roll) {
    }

    private Context contextOf(Bill b) {
        return new Context(b.terminalId(), b.shiftId(), b.locationId(), b.customerId());
    }

    private Context newContext(AddLineRequest r) {
        if (r.terminalId() == null) {
            throw BusinessException.badRequest("SAL-400-TERMINAL", "terminalId is required for the first item of a bill.");
        }
        Terminal t = terminals.requireActive(r.terminalId());
        Shift s = shifts.currentOnTerminal(t.id()).orElseThrow(() ->
                BusinessException.unprocessable("SAL-422-NO-OPEN-SHIFT", "Open a shift on terminal " + t.code() + " before billing."));
        if (!s.cashierUserId().equals(CurrentUser.id())) {
            throw BusinessException.forbidden("SAL-403-SHIFT-OWNER", "The open shift on " + t.code() + " belongs to another cashier.");
        }
        reference.requireActiveLocation(t.locationId());
        if (r.customerId() != null) {
            customers.get(r.customerId());
        }
        return new Context(t.id(), s.id(), t.locationId(), r.customerId());
    }

    private Bill createBill(String uuid, Context ctx, long priceListId) {
        try {
            jdbc.sql("INSERT INTO bill (bill_uuid, terminal_id, shift_id, location_id, customer_id, cashier_user_id, price_list_id)"
                            + " VALUES (?,?,?,?,?,?,?)")
                    .params(uuid, ctx.terminalId(), ctx.shiftId(), ctx.locationId(), ctx.customerId(), CurrentUser.id(), priceListId)
                    .update();
        } catch (DuplicateKeyException e) {
            // Two first scans raced; the other one created the bill.
        }
        return lockDraft(uuid);
    }

    private Scan resolve(String code, long locationId) {
        String upper = code.toUpperCase(Locale.ROOT);
        if (upper.startsWith("RG") || upper.startsWith("RC")) {
            Optional<Roll> roll = remote.roll(upper);
            if (roll.isPresent()) {
                Roll r = roll.get();
                if (r.locationId() != locationId) {
                    throw BusinessException.unprocessable("SAL-422-ROLL-LOCATION", "Roll " + upper + " is not at this branch.");
                }
                if (!"SALEABLE".equals(r.zone()) && !"REMNANT".equals(r.zone())) {
                    throw BusinessException.unprocessable("SAL-422-ROLL-ZONE", "Roll " + upper + " is in " + r.zone() + " and cannot be sold.");
                }
                if ("CLOSED".equals(r.status())) {
                    throw BusinessException.unprocessable("SAL-422-ROLL-CLOSED", "Roll " + upper + " is used up.");
                }
                return new Scan(remote.variant(r.variantId()), r);
            }
        }
        Variant v = remote.lookup(code).orElseThrow(() ->
                BusinessException.unprocessable("SAL-422-UNKNOWN-CODE", "No item or roll has barcode " + code + "."));
        if (v.rollTracked()) {
            throw BusinessException.unprocessable("SAL-422-SCAN-ROLL", "Fabric sold by length is billed from its roll: scan the roll barcode.");
        }
        return new Scan(v, null);
    }

    /** Quantity rules: unit decimals, and for fabric the minimum cut and cut increment unless the rest of the roll is taken. */
    static BigDecimal checkQuantity(Variant v, Roll roll, BigDecimal requested) {
        BigDecimal q = requested.stripTrailingZeros();
        if (q.scale() > v.uomDecimals()) {
            throw BusinessException.unprocessable("SAL-422-QTY-DECIMALS", v.stockUom() + " allows "
                    + (v.uomDecimals() == 0 ? "whole numbers only." : v.uomDecimals() + " decimals."));
        }
        q = q.setScale(Math.max(0, v.uomDecimals()), java.math.RoundingMode.UNNECESSARY);
        if (roll != null) {
            if (q.compareTo(roll.availableLength()) > 0) {
                throw BusinessException.unprocessable("SAL-422-ROLL-SHORT", "Roll " + roll.rollBarcode() + " has only "
                        + roll.availableLength().stripTrailingZeros().toPlainString() + " " + v.stockUom() + " free.");
            }
            boolean wholeRest = q.compareTo(roll.remainingLength()) == 0;
            if (!wholeRest && v.minCutLength() != null && q.compareTo(v.minCutLength()) < 0) {
                throw BusinessException.unprocessable("SAL-422-MIN-CUT", "The minimum cut is "
                        + v.minCutLength().stripTrailingZeros().toPlainString() + " " + v.stockUom() + ".");
            }
            if (!wholeRest && v.cutIncrement() != null && v.cutIncrement().signum() > 0
                    && q.remainder(v.cutIncrement()).signum() != 0) {
                throw BusinessException.unprocessable("SAL-422-CUT-STEP", "Cut in steps of "
                        + v.cutIncrement().stripTrailingZeros().toPlainString() + " " + v.stockUom() + ".");
            }
        }
        return q;
    }

    private void touch(long billId) {
        jdbc.sql("UPDATE bill SET last_activity_at=?, version=version+1 WHERE id=?").params(clock.nowUtc(), billId).update();
    }

    private void releaseQuietly(long reservationId, String reason) {
        try {
            remote.release(reservationId, reason);
        } catch (RuntimeException e) {
            // The reservation expires on its own TTL at inventory; nothing is lost.
            log.warn("event.action=reservation.release-failed reservationId={} reason={} error={}", reservationId, reason, e.toString());
        }
    }

    LocalDateTime now() {
        return clock.nowUtc();
    }
}
