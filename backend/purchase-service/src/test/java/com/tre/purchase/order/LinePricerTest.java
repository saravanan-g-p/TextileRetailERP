package com.tre.purchase.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.tre.tax.GapPolicy;
import com.tre.tax.PriceMode;
import com.tre.tax.SupplyType;
import com.tre.tax.TaxCalculator;
import com.tre.tax.TaxRuleSet;
import com.tre.tax.TaxSlab;
import com.tre.tax.ValueBasis;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class LinePricerTest {

    // TEST-ONLY slabs (not a statement of current GST law): 5 % up to 2500 per unit, 18 % above.
    private static final TaxRuleSet SLABS = new TaxRuleSet("6205", ValueBasis.PER_UNIT_TAXABLE_VALUE, List.of(
            new TaxSlab(new BigDecimal("0.00"), new BigDecimal("2500.00"), new BigDecimal("5.00"), BigDecimal.ZERO),
            new TaxSlab(new BigDecimal("2500.01"), null, new BigDecimal("18.00"), BigDecimal.ZERO)));

    private final LinePricer pricer = new LinePricer(new TaxCalculator());

    @Test
    void exclusiveIntraStateWithDiscount() {
        // 10 pcs x 1000 = 10000, 10 % discount = 1000, taxable 9000 at 5 % (900 per pc) -> 225 + 225
        LinePricer.Priced p = pricer.price(new LinePricer.Input("1", new BigDecimal("10"), new BigDecimal("10"),
                new BigDecimal("1000"), new BigDecimal("10"), true, PriceMode.EXCLUSIVE, SupplyType.INTRA_STATE, GapPolicy.HIGHER_RATE, SLABS));
        assertThat(p.gross()).isEqualByComparingTo("10000.00");
        assertThat(p.discount()).isEqualByComparingTo("1000.00");
        assertThat(p.taxable()).isEqualByComparingTo("9000.00");
        assertThat(p.cgst()).isEqualByComparingTo("225.00");
        assertThat(p.sgst()).isEqualByComparingTo("225.00");
        assertThat(p.igst()).isEqualByComparingTo("0.00");
        assertThat(p.lineTotal()).isEqualByComparingTo("9450.00");
    }

    @Test
    void slabFollowsPerStockUnitValueWhenBoughtInBundles() {
        // 2 bundles of 10 pcs at 30000 per bundle = 3000 per piece -> 18 % IGST
        LinePricer.Priced p = pricer.price(new LinePricer.Input("1", new BigDecimal("2"), new BigDecimal("20"),
                new BigDecimal("30000"), null, true, PriceMode.EXCLUSIVE, SupplyType.INTER_STATE, GapPolicy.HIGHER_RATE, SLABS));
        assertThat(p.gstRate()).isEqualByComparingTo("18");
        assertThat(p.igst()).isEqualByComparingTo("10800.00");
        assertThat(p.cgst()).isEqualByComparingTo("0");
    }

    @Test
    void unregisteredVendorChargesNoGst() {
        LinePricer.Priced p = pricer.price(new LinePricer.Input("1", new BigDecimal("3.5"), new BigDecimal("3.5"),
                new BigDecimal("120.50"), null, false, PriceMode.EXCLUSIVE, SupplyType.INTRA_STATE, null, null));
        assertThat(p.taxable()).isEqualByComparingTo("421.75");
        assertThat(p.gstRate()).isEqualByComparingTo("0");
        assertThat(p.lineTotal()).isEqualByComparingTo("421.75");
    }
}
