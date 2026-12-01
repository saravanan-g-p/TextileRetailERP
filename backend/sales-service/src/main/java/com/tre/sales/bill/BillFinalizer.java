package com.tre.sales.bill;

import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.numbering.DocumentNumberAllocator;
import com.tre.commons.reference.RefLocation;
import com.tre.commons.reference.ReferenceData;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.time.BusinessClock;
import com.tre.sales.bill.BillDtos.Bill;
import com.tre.sales.bill.BillDtos.BillLine;
import com.tre.sales.bill.BillDtos.FinalizeRequest;
import com.tre.sales.bill.BillDtos.TenderInput;
import com.tre.sales.bill.BillService.Snapshot;
import com.tre.sales.creditnote.CreditNoteService;
import com.tre.sales.creditnote.CreditNoteService.CreditNote;
import com.tre.sales.customer.CustomerService;
import com.tre.sales.customer.CustomerService.Customer;
import com.tre.sales.event.SalesEvents;
import com.tre.sales.event.SalesEvents.StockLine;
import com.tre.sales.invoice.InvoiceCalculator;
import com.tre.sales.invoice.InvoiceCalculator.LineAmounts;
import com.tre.sales.invoice.InvoiceCalculator.LineInput;
import com.tre.sales.invoice.InvoiceCalculator.Totals;
import com.tre.sales.invoice.InvoiceDtos.InvoiceDetail;
import com.tre.sales.invoice.InvoiceService;
import com.tre.sales.remote.CatalogClient.TaxRuleRow;
import com.tre.sales.remote.Remote;
import com.tre.sales.shift.ShiftService;
import com.tre.sales.shift.ShiftService.Shift;
import com.tre.tax.GapPolicy;
import com.tre.tax.SupplyType;
import com.tre.tax.TaxCalculationException;
import com.tre.tax.TaxLineResult;
import com.tre.tax.TaxRuleSet;
import com.tre.tax.TaxSlab;
import com.tre.tax.ValueBasis;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns a draft bill into a posted tax invoice in one transaction (called inside the idempotency transaction, so a
 * retried request returns the first invoice). Checks, in order: bill is DRAFT and the caller's, shift open, seller
 * GSTIN known, tax rules exist for every HSN, the payable total equals what the cashier saw, tenders add up exactly.
 * Stock is not checked here: the goods are at the counter and the lines hold reservations. Inventory issues stock
 * from the invoice-posted event and reports any line it cannot issue (stock_status EXCEPTION) for the branch manager.
 * A CREDIT_NOTE tender carries the credit note number as its reference; the note is locked, checked (active, not
 * expired, enough balance) and redeemed in the same transaction.
 */
@Service
public class BillFinalizer {

    static final String DOC_TYPE = "SALES_INVOICE";
    static final String CREDIT_NOTE = "CREDIT_NOTE";

    private final BillService bills;
    private final ShiftService shifts;
    private final CustomerService customers;
    private final ReferenceData reference;
    private final Remote remote;
    private final InvoiceCalculator calculator;
    private final DocumentNumberAllocator numbers;
    private final BusinessClock clock;
    private final SalesEvents events;
    private final AuditWriter audit;
    private final InvoiceService invoices;
    private final JdbcClient jdbc;
    private final CreditNoteService creditNotes;

    BillFinalizer(BillService bills, ShiftService shifts, CustomerService customers, ReferenceData reference, Remote remote,
            InvoiceCalculator calculator, DocumentNumberAllocator numbers, BusinessClock clock, SalesEvents events, AuditWriter audit,
            InvoiceService invoices, JdbcClient jdbc, CreditNoteService creditNotes) {
        this.creditNotes = creditNotes;
        this.bills = bills;
        this.shifts = shifts;
        this.customers = customers;
        this.reference = reference;
        this.remote = remote;
        this.calculator = calculator;
        this.numbers = numbers;
        this.clock = clock;
        this.events = events;
        this.audit = audit;
        this.invoices = invoices;
        this.jdbc = jdbc;
    }

    private record Method(long id, String code, boolean isCash, boolean requiresReference, boolean active) {
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public InvoiceDetail finalize(String billUuid, FinalizeRequest r) {
        String uuid = billUuid.toLowerCase(Locale.ROOT);
        Bill bill = bills.require(uuid);
        BillService.requireDraftOwner(bill);
        LocalDate day = clock.businessDate();
        List<BillLine> preLines = bills.lines(bill.id());
        // Tax rules are read before any lock; they are effective-dated and do not change for a posted date.
        Map<String, List<TaxRuleRow>> rules = new HashMap<>();
        for (BillLine l : preLines) {
            String hsn = bills.snapshot(l).hsnCode();
            rules.computeIfAbsent(hsn, h -> remote.taxRules(h, day));
        }

        Bill locked = bills.lockDraft(uuid);
        if (locked.version() != bill.version()) {
            throw BusinessException.conflict("SAL-409-BILL-CHANGED", "The bill changed while it was being finalized. Check it and pay again.");
        }
        Shift shift = shifts.lock(locked.shiftId());
        if (!"OPEN".equals(shift.status())) {
            throw BusinessException.conflict("SAL-409-SHIFT-CLOSED", "The shift of this bill is closed. Start a new bill on an open shift.");
        }
        List<BillLine> lines = bills.lines(locked.id());
        if (lines.isEmpty()) {
            throw BusinessException.unprocessable("SAL-422-BILL-EMPTY", "The bill has no items.");
        }
        RefLocation loc = reference.requireActiveLocation(locked.locationId());
        if (loc.gstin() == null || loc.stateCode() == null) {
            throw BusinessException.unprocessable("SAL-422-SELLER-GSTIN", "Branch " + loc.code() + " has no GSTIN in the organization setup.");
        }
        Customer customer = locked.customerId() == null ? null : customers.get(locked.customerId());
        boolean b2b = customer != null && customer.business();
        String placeOfSupply = b2b ? customer.stateCode() : loc.stateCode();
        SupplyType supply = placeOfSupply.equals(loc.stateCode()) ? SupplyType.INTRA_STATE : SupplyType.INTER_STATE;
        GapPolicy gap = gapPolicy(day, loc.locationId());
        boolean round = reference.booleanSetting("pos.rounding.invoice-to-rupee", day, loc.locationId());

        List<Snapshot> snaps = new ArrayList<>();
        List<LineInput> inputs = new ArrayList<>();
        for (BillLine l : lines) {
            Snapshot s = bills.snapshot(l);
            snaps.add(s);
            List<TaxRuleRow> rows = rules.get(s.hsnCode());
            if (rows == null) { // line added between the two reads: the version check above makes this unreachable
                throw BusinessException.conflict("SAL-409-BILL-CHANGED", "The bill changed while it was being finalized.");
            }
            inputs.add(new LineInput(l.lineUuid(), l.quantity(), l.unitPrice(), l.lineDiscountPct(), ruleSet(s.hsnCode(), rows)));
        }
        InvoiceCalculator.Result calc;
        try {
            calc = calculator.calculate(inputs, locked.billDiscountPct(), round, supply, gap);
        } catch (TaxCalculationException e) {
            throw BusinessException.unprocessable("SAL-422-TAX", e.getMessage() + ". Ask the pricing team to correct the price.");
        }
        Totals t = calc.totals();
        if (r.expectedNetTotal() != null && r.expectedNetTotal().compareTo(t.net()) != 0) {
            throw BusinessException.conflict("SAL-409-TOTAL-CHANGED", "The bill total is " + t.net().toPlainString() + ", not "
                    + r.expectedNetTotal().toPlainString() + ". Check the bill with the customer.");
        }
        List<Method> methods = checkTenders(r.tenders(), t.net());
        // Credit notes paying for this bill are locked now (number -> note), before anything is written.
        Map<String, BigDecimal> perNote = new LinkedHashMap<>();
        for (int i = 0; i < methods.size(); i++) {
            if (CREDIT_NOTE.equals(methods.get(i).code())) {
                perNote.merge(r.tenders().get(i).referenceNo().strip().toUpperCase(Locale.ROOT), r.tenders().get(i).amount(), BigDecimal::add);
            }
        }
        Map<String, CreditNote> notes = new HashMap<>();
        perNote.forEach((no, amount) -> notes.put(no, creditNotes.lockForRedemption(no, amount, day)));

        String fy = com.tre.commons.time.BusinessClock.fyCode(day);
        String number = numbers.next(DOC_TYPE, loc.locationId(), loc.code(), fy, "S");
        var keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO sales_invoice (invoice_number, fy_code, location_id, seller_gstin, seller_state_code, terminal_id, shift_id,"
                        + " bill_id, invoice_date, invoiced_at, invoice_type, customer_id, customer_name, customer_gstin, place_of_supply_state,"
                        + " supply_type, gross_amount, line_discount_total, bill_discount_total, taxable_total, cgst_total, sgst_total,"
                        + " igst_total, cess_total, round_off, net_total, cashier_user_id)"
                        + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
                .params(number, fy, loc.locationId(), loc.gstin(), loc.stateCode(), locked.terminalId(), shift.id(), locked.id(), day,
                        clock.nowUtc(), b2b ? "B2B" : "B2C", customer == null ? null : customer.id(),
                        customer == null ? null : b2b ? customer.legalName() : customer.name(), b2b ? customer.gstin() : null,
                        placeOfSupply, supply.name(), t.gross(), t.lineDiscount(), t.billDiscount(), t.taxable(), t.cgst(), t.sgst(),
                        t.igst(), t.cess(), t.roundOff(), t.net(), CurrentUser.id())
                .update(keys);
        long invoiceId = keys.getKey().longValue();

        List<StockLine> stock = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            BillLine l = lines.get(i);
            Snapshot s = snaps.get(i);
            LineAmounts a = calc.lines().get(i);
            TaxLineResult tax = a.tax();
            long ruleId = ruleId(rules.get(s.hsnCode()), tax, a.net(), l.quantity());
            var lineKey = new GeneratedKeyHolder();
            jdbc.sql("INSERT INTO sales_invoice_line (sales_invoice_id, line_no, bill_line_id, variant_id, sku_code, description, hsn_code,"
                            + " roll_id, roll_barcode, uom_code, quantity, unit_mrp, unit_price, gross_amount, line_discount_amount,"
                            + " bill_discount_share, net_amount, taxable_value, tax_rule_id, gst_rate, cgst_amount, sgst_amount, igst_amount,"
                            + " cess_amount, reservation_id, discount_override_id) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
                    .params(invoiceId, i + 1, l.id(), l.variantId(), s.skuCode(), s.description(), s.hsnCode(), l.rollId(), s.rollBarcode(),
                            l.uomCode(), l.quantity(), l.unitMrp(), l.unitPrice(), a.gross(), a.lineDiscount(), a.billDiscountShare(), a.net(),
                            tax.taxableValue(), ruleId, tax.gstRate(), tax.cgstAmount(), tax.sgstAmount(), tax.igstAmount(), tax.cessAmount(),
                            l.reservationId(), l.discountOverrideId())
                    .update(lineKey);
            stock.add(new StockLine(lineKey.getKey().longValue(), l.variantId(), l.quantity(), l.reservationId(), s.rollBarcode()));
        }
        for (int i = 0; i < r.tenders().size(); i++) {
            TenderInput in = r.tenders().get(i);
            CreditNote note = CREDIT_NOTE.equals(methods.get(i).code()) ? notes.get(in.referenceNo().strip().toUpperCase(Locale.ROOT)) : null;
            var tenderKey = new GeneratedKeyHolder();
            jdbc.sql("INSERT INTO tender (direction, sales_invoice_id, payment_method_id, amount, reference_no, credit_note_id, shift_id)"
                            + " VALUES ('RECEIPT',?,?,?,?,?,?)")
                    .params(invoiceId, methods.get(i).id(), in.amount(),
                            note == null ? blankToNull(in.referenceNo()) : note.creditNoteNumber(), note == null ? null : note.id(), shift.id())
                    .update(tenderKey);
            if (note != null) {
                creditNotes.redeem(note, invoiceId, tenderKey.getKey().longValue(), in.amount(), loc.locationId());
            }
        }
        jdbc.sql("UPDATE bill SET status='POSTED', last_activity_at=?, version=version+1 WHERE id=?").params(clock.nowUtc(), locked.id()).update();
        events.invoicePosted(invoiceId, number, loc.locationId(), day, stock);
        Map<String, Object> changes = new LinkedHashMap<>();
        changes.put("net", t.net());
        changes.put("lines", lines.size());
        changes.put("type", b2b ? "B2B" : "B2C");
        if (!calc.warnings().isEmpty()) {
            changes.put("slabGap", calc.warnings());
        }
        audit.record("INVOICE_POSTED", "sales_invoice", invoiceId, loc.locationId(), null, number, changes);

        BigDecimal change = null;
        if (r.cashReceived() != null) {
            BigDecimal cash = BigDecimal.ZERO;
            for (int i = 0; i < methods.size(); i++) {
                if (methods.get(i).isCash()) {
                    cash = cash.add(r.tenders().get(i).amount());
                }
            }
            if (r.cashReceived().compareTo(cash) < 0) {
                throw BusinessException.unprocessable("SAL-422-CASH-SHORT", "Cash received is less than the cash payment.");
            }
            change = r.cashReceived().subtract(cash);
        }
        return invoices.detailInternal(invoiceId, calc.warnings(), change);
    }

    private List<Method> checkTenders(List<TenderInput> tenders, BigDecimal net) {
        List<Method> out = new ArrayList<>();
        BigDecimal sum = BigDecimal.ZERO;
        for (TenderInput in : tenders) {
            Method m = jdbc.sql("SELECT id, code, is_cash, requires_reference, active FROM payment_method WHERE code=?")
                    .param(in.methodCode().strip().toUpperCase(Locale.ROOT)).query(Method.class).optional()
                    .filter(Method::active)
                    .orElseThrow(() -> BusinessException.unprocessable("SAL-422-PAYMENT-METHOD", "Payment method " + in.methodCode()
                            + " is not available."));
            if (m.requiresReference() && blankToNull(in.referenceNo()) == null) {
                throw BusinessException.unprocessable("SAL-422-TENDER-REFERENCE", m.code() + " payments need the approval or UTR reference "
                        + "(BR-POS-04).");
            }
            out.add(m);
            sum = sum.add(in.amount());
        }
        if (sum.compareTo(net) != 0) {
            throw BusinessException.unprocessable("SAL-422-TENDER-TOTAL", "Payments add up to " + sum.setScale(2).toPlainString()
                    + " but the bill total is " + net.toPlainString() + ".");
        }
        return out;
    }

    /** BR-TAX-09 is provisional: the policy comes only from the setting, never from code (missing setting = error). */
    private GapPolicy gapPolicy(LocalDate day, long locationId) {
        String v = reference.stringSetting("tax.inclusive-slab-gap.policy", day, locationId);
        try {
            return GapPolicy.valueOf(v);
        } catch (IllegalArgumentException e) {
            throw BusinessException.unprocessable("SAL-422-GAP-POLICY", "Setting tax.inclusive-slab-gap.policy has an unknown value " + v + ".");
        }
    }

    static TaxRuleSet ruleSet(String hsn, List<TaxRuleRow> rows) {
        return new TaxRuleSet(hsn, ValueBasis.valueOf(rows.getFirst().valueBasis()),
                rows.stream().map(x -> new TaxSlab(x.slabMin(), x.slabMax(), x.gstRate(), x.cessRate())).toList());
    }

    /** The catalog tax_rule row the calculator used: same rates; when several slabs share them, the one holding the value. */
    static long ruleId(List<TaxRuleRow> rows, TaxLineResult tax, BigDecimal net, BigDecimal qty) {
        List<TaxRuleRow> same = rows.stream().filter(x -> x.gstRate().compareTo(tax.gstRate()) == 0
                && (x.cessRate() == null ? BigDecimal.ZERO : x.cessRate()).compareTo(tax.cessRate()) == 0).toList();
        if (same.isEmpty()) {
            throw new IllegalStateException("No tax rule row matches rate " + tax.gstRate());
        }
        BigDecimal perUnit = tax.taxableValue().divide(qty, 4, java.math.RoundingMode.HALF_UP);
        return same.stream().filter(x -> perUnit.compareTo(x.slabMin()) >= 0 && (x.slabMax() == null || perUnit.compareTo(x.slabMax()) <= 0))
                .findFirst().orElse(same.getFirst()).id();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
