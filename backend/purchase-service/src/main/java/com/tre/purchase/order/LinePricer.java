package com.tre.purchase.order;

import com.tre.commons.error.BusinessException;
import com.tre.tax.GapPolicy;
import com.tre.tax.Money;
import com.tre.tax.PriceMode;
import com.tre.tax.SupplyType;
import com.tre.tax.TaxCalculationException;
import com.tre.tax.TaxCalculator;
import com.tre.tax.TaxLineRequest;
import com.tre.tax.TaxLineResult;
import com.tre.tax.TaxPolicy;
import com.tre.tax.TaxRuleSet;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Prices one purchase-order line with the shared tre-tax-core engine.
 *
 * <ul>
 *   <li>gross = qty x unit price, discount = gross x discount %, both to the paisa; the net goes to the engine.</li>
 *   <li>Registered vendors: GST from the HSN rule set on the PO date, EXCLUSIVE unless the vendor quotes inclusive.</li>
 *   <li>Unregistered and composition vendors charge no GST, so the line is all taxable value at 0 %. Reverse charge is
 *       not handled in Release 1 (decision log).</li>
 * </ul>
 */
final class LinePricer {

    private final TaxCalculator calculator;

    LinePricer(TaxCalculator calculator) {
        this.calculator = calculator;
    }

    record Input(String lineRef, BigDecimal txnQty, BigDecimal stockQty, BigDecimal unitPrice, BigDecimal discountPercent,
            boolean vendorChargesGst, PriceMode mode, SupplyType supply, GapPolicy gapPolicy, TaxRuleSet rules) {
    }

    record Priced(BigDecimal gross, BigDecimal discount, BigDecimal taxable, BigDecimal gstRate, BigDecimal cgst, BigDecimal sgst,
            BigDecimal igst, BigDecimal cess, BigDecimal lineTotal, String warning) {
    }

    Priced price(Input in) {
        BigDecimal gross = Money.round(in.txnQty().multiply(in.unitPrice()));
        BigDecimal pct = in.discountPercent() == null ? BigDecimal.ZERO : in.discountPercent();
        BigDecimal discount = gross.multiply(pct).divide(Money.HUNDRED, 2, RoundingMode.HALF_UP);
        BigDecimal net = gross.subtract(discount);
        if (!in.vendorChargesGst()) {
            BigDecimal zero = Money.round(BigDecimal.ZERO);
            return new Priced(gross, discount, net, zero, zero, zero, zero, zero, net, null);
        }
        TaxLineResult t;
        try {
            t = calculator.calculate(new TaxLineRequest(in.lineRef(), in.stockQty(), net, in.rules()),
                    new TaxPolicy(in.mode(), in.supply(), in.gapPolicy()));
        } catch (TaxCalculationException e) {
            throw BusinessException.unprocessable(e.getCode(), "Line " + e.getLineRef() + ": " + e.getMessage());
        }
        return new Priced(gross, discount, t.taxableValue(), t.gstRate(), t.cgstAmount(), t.sgstAmount(), t.igstAmount(),
                t.cessAmount(), t.lineTotal(), t.slabGapApplied() ? t.warning() : null);
    }
}
