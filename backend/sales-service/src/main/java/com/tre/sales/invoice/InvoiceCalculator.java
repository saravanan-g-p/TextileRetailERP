package com.tre.sales.invoice;

import com.tre.tax.GapPolicy;
import com.tre.tax.Money;
import com.tre.tax.MoneyAllocator;
import com.tre.tax.PriceMode;
import com.tre.tax.SupplyType;
import com.tre.tax.TaxCalculator;
import com.tre.tax.TaxLineRequest;
import com.tre.tax.TaxLineResult;
import com.tre.tax.TaxPolicy;
import com.tre.tax.TaxRuleSet;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Bill arithmetic, kept free of I/O so every rule is unit-tested. Prices are GST-inclusive (BR-PRC-01).
 * <ol>
 *   <li>gross = quantity x unit price, rounded to the paisa</li>
 *   <li>line discount = gross x line % (rounded); after-line = gross - line discount</li>
 *   <li>bill discount = sum(after-line) x bill % (rounded), apportioned to lines by after-line value with the
 *       largest-remainder method so the shares add up exactly (BR-RET-05 refund ceiling uses these shares)</li>
 *   <li>net = after-line - share; GST is back-calculated from net per line with tre-tax-core (slab on post-discount
 *       per-unit taxable value, BR-TAX-04; slab gap per the configured BR-TAX-09 policy)</li>
 *   <li>invoice round-off to the rupee when the setting is on (BR-PRC-03)</li>
 * </ol>
 */
public final class InvoiceCalculator {

    private final TaxCalculator tax;

    public InvoiceCalculator(TaxCalculator tax) {
        this.tax = tax;
    }

    public record LineInput(String ref, BigDecimal quantity, BigDecimal unitPrice, BigDecimal lineDiscountPct, TaxRuleSet rules) {
    }

    public record LineAmounts(String ref, BigDecimal gross, BigDecimal lineDiscount, BigDecimal billDiscountShare, BigDecimal net,
            TaxLineResult tax) {
    }

    public record Totals(BigDecimal gross, BigDecimal lineDiscount, BigDecimal billDiscount, BigDecimal taxable, BigDecimal cgst,
            BigDecimal sgst, BigDecimal igst, BigDecimal cess, BigDecimal roundOff, BigDecimal net) {
    }

    public record Result(List<LineAmounts> lines, Totals totals, List<String> warnings) {
    }

    /** Amounts before tax: what the customer pays does not depend on the GST rate because prices are inclusive. */
    public static Result preview(List<LineInput> lines, BigDecimal billDiscountPct, boolean roundToRupee) {
        return compute(lines, billDiscountPct, roundToRupee, null, null);
    }

    public Result calculate(List<LineInput> lines, BigDecimal billDiscountPct, boolean roundToRupee, SupplyType supply, GapPolicy gap) {
        return compute(lines, billDiscountPct, roundToRupee, this, new TaxPolicy(PriceMode.INCLUSIVE, supply, gap));
    }

    private static Result compute(List<LineInput> lines, BigDecimal billPct, boolean roundToRupee, InvoiceCalculator self,
            TaxPolicy policy) {
        List<BigDecimal> gross = new ArrayList<>();
        List<BigDecimal> lineDisc = new ArrayList<>();
        List<BigDecimal> afterLine = new ArrayList<>();
        BigDecimal afterLineTotal = BigDecimal.ZERO;
        for (LineInput l : lines) {
            BigDecimal g = Money.round(l.quantity().multiply(l.unitPrice()));
            BigDecimal d = Money.percentOf(g, l.lineDiscountPct());
            gross.add(g);
            lineDisc.add(d);
            afterLine.add(g.subtract(d));
            afterLineTotal = afterLineTotal.add(g.subtract(d));
        }
        BigDecimal billDisc = Money.percentOf(afterLineTotal, billPct);
        List<BigDecimal> shares = MoneyAllocator.allocate(billDisc, afterLine);
        List<LineAmounts> out = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        BigDecimal[] t = {zero(), zero(), zero(), zero(), zero(), zero(), zero()}; // gross, ld, taxable, cgst, sgst, igst, cess
        BigDecimal netSum = zero();
        for (int i = 0; i < lines.size(); i++) {
            LineInput l = lines.get(i);
            BigDecimal net = afterLine.get(i).subtract(shares.get(i));
            TaxLineResult r = null;
            if (self != null) {
                r = self.tax.calculate(new TaxLineRequest(l.ref(), l.quantity(), net, l.rules()), policy);
                if (r.lineTotal().compareTo(net) != 0) {
                    throw new IllegalStateException("Tax split of line " + l.ref() + " does not add up to " + net);
                }
                if (r.warning() != null) {
                    warnings.add(r.warning());
                }
                t[2] = t[2].add(r.taxableValue());
                t[3] = t[3].add(r.cgstAmount());
                t[4] = t[4].add(r.sgstAmount());
                t[5] = t[5].add(r.igstAmount());
                t[6] = t[6].add(r.cessAmount());
            }
            t[0] = t[0].add(gross.get(i));
            t[1] = t[1].add(lineDisc.get(i));
            netSum = netSum.add(net);
            out.add(new LineAmounts(l.ref(), gross.get(i), lineDisc.get(i), shares.get(i), net, r));
        }
        BigDecimal roundOff = roundToRupee ? Money.roundOffToRupee(netSum) : zero();
        BigDecimal taxable = self == null ? null : t[2];
        return new Result(out, new Totals(t[0], t[1], Money.round(billDisc), taxable, self == null ? null : t[3],
                self == null ? null : t[4], self == null ? null : t[5], self == null ? null : t[6], roundOff,
                netSum.add(roundOff).setScale(2, RoundingMode.UNNECESSARY)), warnings);
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(2);
    }
}
