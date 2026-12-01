package com.tre.sales.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tre.sales.invoice.InvoiceCalculator.LineAmounts;
import com.tre.sales.invoice.InvoiceCalculator.LineInput;
import com.tre.sales.invoice.InvoiceCalculator.Result;
import com.tre.tax.GapPolicy;
import com.tre.tax.SupplyType;
import com.tre.tax.TaxCalculationException;
import com.tre.tax.TaxCalculator;
import com.tre.tax.TaxRuleSet;
import com.tre.tax.TaxSlab;
import com.tre.tax.ValueBasis;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class InvoiceCalculatorTest {

    // TEST-ONLY rules (not a statement of current GST law).
    private static final TaxRuleSet FLAT5 = TaxRuleSet.flat("5208", new BigDecimal("5.00"));
    private static final TaxRuleSet SLABS = new TaxRuleSet("6205", ValueBasis.PER_UNIT_TAXABLE_VALUE, List.of(
            new TaxSlab(new BigDecimal("0.00"), new BigDecimal("2500.00"), new BigDecimal("5.00"), BigDecimal.ZERO),
            new TaxSlab(new BigDecimal("2500.01"), null, new BigDecimal("18.00"), BigDecimal.ZERO)));

    private final InvoiceCalculator calc = new InvoiceCalculator(new TaxCalculator());

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static List<LineInput> twoLines() {
        return List.of(
                new LineInput("a", d("2"), d("999.00"), d("10.00"), FLAT5),
                new LineInput("b", d("2.500"), d("349.00"), d("0.00"), FLAT5));
    }

    @Test
    void discountsAreApportionedExactlyAndInvoiceIsRoundedToTheRupee() {
        Result r = calc.calculate(twoLines(), d("5.00"), true, SupplyType.INTRA_STATE, GapPolicy.HIGHER_RATE);
        LineAmounts a = r.lines().get(0);
        LineAmounts b = r.lines().get(1);
        assertThat(a.gross()).isEqualByComparingTo("1998.00");
        assertThat(a.lineDiscount()).isEqualByComparingTo("199.80");
        assertThat(b.gross()).isEqualByComparingTo("872.50");
        // 5 % of 2670.70 = 133.535 -> 133.54, split by largest remainder: 89.91 + 43.63
        assertThat(r.totals().billDiscount()).isEqualByComparingTo("133.54");
        assertThat(a.billDiscountShare()).isEqualByComparingTo("89.91");
        assertThat(b.billDiscountShare()).isEqualByComparingTo("43.63");
        assertThat(a.net()).isEqualByComparingTo("1708.29");
        assertThat(b.net()).isEqualByComparingTo("828.87");
        assertThat(r.totals().roundOff()).isEqualByComparingTo("-0.16");
        assertThat(r.totals().net()).isEqualByComparingTo("2537.00");
        // 1708.29 inclusive of 5 %: taxable 1626.94, tax 81.35 split 40.68 / 40.67
        assertThat(a.tax().taxableValue()).isEqualByComparingTo("1626.94");
        assertThat(a.tax().cgstAmount()).isEqualByComparingTo("40.68");
        assertThat(a.tax().sgstAmount()).isEqualByComparingTo("40.67");
        assertThat(r.warnings()).isEmpty();
    }

    @Test
    void invoiceTotalsSatisfyTheDatabaseChecks() {
        Result r = calc.calculate(twoLines(), d("5.00"), true, SupplyType.INTRA_STATE, GapPolicy.HIGHER_RATE);
        for (LineAmounts l : r.lines()) {
            assertThat(l.gross().subtract(l.lineDiscount()).subtract(l.billDiscountShare())).isEqualByComparingTo(l.net());
            assertThat(l.tax().taxableValue().add(l.tax().totalTax())).isEqualByComparingTo(l.net());
        }
        var t = r.totals();
        assertThat(t.taxable().add(t.cgst()).add(t.sgst()).add(t.igst()).add(t.cess()).add(t.roundOff())).isEqualByComparingTo(t.net());
        assertThat(t.igst()).isEqualByComparingTo("0");
    }

    @Test
    void interStateUsesIgstOnly() {
        Result r = calc.calculate(twoLines(), d("0"), false, SupplyType.INTER_STATE, GapPolicy.HIGHER_RATE);
        assertThat(r.totals().cgst()).isEqualByComparingTo("0");
        assertThat(r.totals().sgst()).isEqualByComparingTo("0");
        assertThat(r.totals().igst()).isPositive();
        assertThat(r.totals().roundOff()).isEqualByComparingTo("0");
        assertThat(r.totals().net()).isEqualByComparingTo("2670.70");
    }

    @Test
    void previewPayableEqualsFinalPayable() {
        Result preview = InvoiceCalculator.preview(twoLines(), d("5.00"), true);
        Result full = calc.calculate(twoLines(), d("5.00"), true, SupplyType.INTRA_STATE, GapPolicy.HIGHER_RATE);
        assertThat(preview.totals().net()).isEqualByComparingTo(full.totals().net());
        assertThat(preview.totals().taxable()).isNull();
    }

    @Test
    void slabGapFollowsTheConfiguredPolicy() {
        // 2700 inclusive: 2571.43 at 5 % is above the first slab, 2288.14 at 18 % is below the second: a gap.
        List<LineInput> gap = List.of(new LineInput("g", d("1"), d("2700.00"), d("0"), SLABS));
        Result higher = calc.calculate(gap, d("0"), false, SupplyType.INTRA_STATE, GapPolicy.HIGHER_RATE);
        assertThat(higher.lines().getFirst().tax().gstRate()).isEqualByComparingTo("18.00");
        assertThat(higher.warnings()).hasSize(1);
        Result lower = calc.calculate(gap, d("0"), false, SupplyType.INTRA_STATE, GapPolicy.LOWER_RATE);
        assertThat(lower.lines().getFirst().tax().gstRate()).isEqualByComparingTo("5.00");
        assertThatThrownBy(() -> calc.calculate(gap, d("0"), false, SupplyType.INTRA_STATE, GapPolicy.REJECT))
                .isInstanceOf(TaxCalculationException.class);
    }

    @Test
    void slabIsChosenOnThePostDiscountValue() {
        // 2900 inclusive is in the 18 % slab; a 20 % discount brings it to 2320 -> 2209.52 taxable at 5 %.
        List<LineInput> l = List.of(new LineInput("x", d("1"), d("2900.00"), d("20.00"), SLABS));
        Result r = calc.calculate(l, d("0"), false, SupplyType.INTRA_STATE, GapPolicy.REJECT);
        assertThat(r.lines().getFirst().net()).isEqualByComparingTo("2320.00");
        assertThat(r.lines().getFirst().tax().gstRate()).isEqualByComparingTo("5.00");
    }
}
