package com.tre.sales.bill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tre.commons.error.BusinessException;
import com.tre.sales.remote.CatalogClient.TaxRuleRow;
import com.tre.sales.remote.CatalogClient.Variant;
import com.tre.sales.remote.InventoryClient.Roll;
import com.tre.tax.GapPolicy;
import com.tre.tax.PriceMode;
import com.tre.tax.SupplyType;
import com.tre.tax.TaxCalculator;
import com.tre.tax.TaxLineRequest;
import com.tre.tax.TaxLineResult;
import com.tre.tax.TaxPolicy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class BillRulesTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static Variant piece() {
        return new Variant(1, "SKU1", 1, "P1", "Shirt", "SHIRTS", "6205", "PCS", 0, "NONE", null, null, d("999"), true, "M", "Blue",
                "ACTIVE", "ACTIVE");
    }

    private static Variant fabric() {
        return new Variant(2, "SKU2", 2, "P2", "Cotton", "FABRIC", "5208", "MTR", 2, "ROLL", d("0.50"), d("0.25"), null, false, null,
                "White", "ACTIVE", "ACTIVE");
    }

    private static Roll roll(String remaining, String available) {
        return new Roll(9, "RG0001", 2, 6, "SALEABLE", d(remaining), d(available), "ACTIVE");
    }

    private static String code(Runnable r) {
        try {
            r.run();
            return null;
        } catch (BusinessException e) {
            return e.getCode();
        }
    }

    @Test
    void piecesAreWholeNumbers() {
        assertThat(BillService.checkQuantity(piece(), null, d("2.000"))).isEqualByComparingTo("2");
        assertThat(code(() -> BillService.checkQuantity(piece(), null, d("1.5")))).isEqualTo("SAL-422-QTY-DECIMALS");
    }

    @Test
    void fabricCutsFollowMinimumAndStepUnlessTheRestOfTheRollIsTaken() {
        assertThat(BillService.checkQuantity(fabric(), roll("10", "10"), d("1.25"))).isEqualByComparingTo("1.25");
        assertThat(code(() -> BillService.checkQuantity(fabric(), roll("10", "10"), d("0.25")))).isEqualTo("SAL-422-MIN-CUT");
        assertThat(code(() -> BillService.checkQuantity(fabric(), roll("10", "10"), d("1.30")))).isEqualTo("SAL-422-CUT-STEP");
        assertThat(code(() -> BillService.checkQuantity(fabric(), roll("10", "2"), d("3")))).isEqualTo("SAL-422-ROLL-SHORT");
        assertThat(code(() -> BillService.checkQuantity(fabric(), roll("10", "10"), d("1.255")))).isEqualTo("SAL-422-QTY-DECIMALS");
        // remnant of 0.30 m: below the minimum cut and off-step, but it is the whole rest of the roll
        assertThat(BillService.checkQuantity(fabric(), roll("0.30", "0.30"), d("0.3"))).isEqualByComparingTo("0.30");
    }

    @Test
    void discountLimitReadsRoleMapsAndPlainNumbers() {
        var mapper = JsonMapper.builder().build();
        var map = mapper.readTree("{\"CASHIER\":5,\"FLOOR_SUPERVISOR\":15}");
        assertThat(DiscountLimits.valueFor(map, "CASHIER")).isEqualByComparingTo("5");
        assertThat(DiscountLimits.valueFor(map, "AUDITOR")).isNull();
        assertThat(DiscountLimits.valueFor(mapper.readTree("12.5"), "CASHIER")).isEqualByComparingTo("12.5");
    }

    @Test
    void appliedTaxRuleRowIsTheSlabThatHoldsTheValue() {
        List<TaxRuleRow> rows = List.of(
                new TaxRuleRow(11, "6205", LocalDate.of(2026, 1, 1), "PER_UNIT_TAXABLE_VALUE", d("0"), d("2500"), d("5"), d("0")),
                new TaxRuleRow(12, "6205", LocalDate.of(2026, 1, 1), "PER_UNIT_TAXABLE_VALUE", d("2500.01"), null, d("18"), d("0")));
        var set = BillFinalizer.ruleSet("6205", rows);
        TaxLineResult low = new TaxCalculator().calculate(new TaxLineRequest("a", d("2"), d("2000.00"), set),
                new TaxPolicy(PriceMode.INCLUSIVE, SupplyType.INTRA_STATE, GapPolicy.HIGHER_RATE));
        TaxLineResult high = new TaxCalculator().calculate(new TaxLineRequest("b", d("1"), d("5000.00"), set),
                new TaxPolicy(PriceMode.INCLUSIVE, SupplyType.INTRA_STATE, GapPolicy.HIGHER_RATE));
        assertThat(BillFinalizer.ruleId(rows, low, d("2000.00"), d("2"))).isEqualTo(11);
        assertThat(BillFinalizer.ruleId(rows, high, d("5000.00"), d("1"))).isEqualTo(12);
        assertThatThrownBy(() -> BillFinalizer.ruleId(List.of(rows.get(0)), high, d("5000.00"), d("1")))
                .isInstanceOf(IllegalStateException.class);
    }
}
