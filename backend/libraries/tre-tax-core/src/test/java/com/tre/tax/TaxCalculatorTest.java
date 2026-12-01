package com.tre.tax;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Slab values below are DEMO values for tests only (2,500 threshold, 5 % / 18 %).
 * Real rates always come from catalog tax rules confirmed by a CA.
 */
class TaxCalculatorTest {

    private static final TaxRuleSet APPAREL_DEMO = new TaxRuleSet("6205", ValueBasis.PER_UNIT_TAXABLE_VALUE, List.of(
            new TaxSlab(new BigDecimal("0.00"), new BigDecimal("2500.00"), new BigDecimal("5.00"), null),
            new TaxSlab(new BigDecimal("2500.01"), null, new BigDecimal("18.00"), null)));

    private final TaxCalculator calculator = new TaxCalculator();

    private static TaxPolicy inclusiveIntra(GapPolicy gap) {
        return new TaxPolicy(PriceMode.INCLUSIVE, SupplyType.INTRA_STATE, gap);
    }

    private TaxLineResult inclusive(String amount, String qty, GapPolicy gap) {
        return calculator.calculate(new TaxLineRequest("L1", new BigDecimal(qty), new BigDecimal(amount), APPAREL_DEMO),
                inclusiveIntra(gap));
    }

    @Test
    void worked_example_from_database_design_03_section_3() {
        TaxLineResult r = inclusive("1169.10", "1", GapPolicy.HIGHER_RATE);
        assertThat(r.gstRate()).isEqualByComparingTo("5");
        assertThat(r.taxableValue()).isEqualByComparingTo("1113.43");
        assertThat(r.cgstAmount()).isEqualByComparingTo("27.84");
        assertThat(r.sgstAmount()).isEqualByComparingTo("27.83");
        assertThat(r.cgstRate()).isEqualByComparingTo("2.5");
        assertThat(r.lineTotal()).isEqualByComparingTo("1169.10");
        assertThat(r.slabGapApplied()).isFalse();
        assertThat(r.warning()).isNull();
    }

    @ParameterizedTest(name = "inclusive {0} x {1} -> {2}% taxable {3}")
    @CsvSource({
            // inside low slab, at the exact boundary, inside high slab
            "2625.00, 1, 5.00, 2500.00",
            "2950.01, 1, 18.00, 2500.01",
            "3540.00, 1, 18.00, 3000.00",
            "100.00, 1, 5.00, 95.24",
            // quantity matters: 2 shirts at 2,600 each = 5,200 -> per unit 2,476.19 -> 5 %
            "5200.00, 2, 5.00, 4952.38",
            // fabric: 2.5 m at 120/m incl.
            "300.00, 2.5, 5.00, 285.71"
    })
    void picks_slab_on_post_discount_per_unit_taxable_value(String amount, String qty, String rate, String taxable) {
        TaxLineResult r = inclusive(amount, qty, GapPolicy.REJECT);
        assertThat(r.gstRate()).isEqualByComparingTo(rate);
        assertThat(r.taxableValue()).isEqualByComparingTo(taxable);
        assertThat(r.lineTotal()).isEqualByComparingTo(amount);
        assertThat(r.slabGapApplied()).isFalse();
    }

    @Nested
    class SlabGap_BR_TAX_09 {

        @Test
        void higher_rate_policy_applies_18_percent_and_warns() {
            TaxLineResult r = inclusive("2700.00", "1", GapPolicy.HIGHER_RATE);
            assertThat(r.gstRate()).isEqualByComparingTo("18");
            assertThat(r.taxableValue()).isEqualByComparingTo("2288.14");
            assertThat(r.totalTax()).isEqualByComparingTo("411.86");
            assertThat(r.lineTotal()).isEqualByComparingTo("2700.00");
            assertThat(r.slabGapApplied()).isTrue();
            assertThat(r.warning()).contains("BR-TAX-09").contains("provisional");
        }

        @Test
        void lower_rate_policy_applies_5_percent_and_warns() {
            TaxLineResult r = inclusive("2700.00", "1", GapPolicy.LOWER_RATE);
            assertThat(r.gstRate()).isEqualByComparingTo("5");
            assertThat(r.taxableValue()).isEqualByComparingTo("2571.43");
            assertThat(r.slabGapApplied()).isTrue();
        }

        @Test
        void reject_policy_throws_with_stable_code() {
            assertThatThrownBy(() -> inclusive("2700.00", "1", GapPolicy.REJECT))
                    .isInstanceOf(TaxCalculationException.class)
                    .extracting(e -> ((TaxCalculationException) e).getCode())
                    .isEqualTo(TaxCalculationException.SLAB_GAP);
        }

        @ParameterizedTest
        @CsvSource({"2625.00, false", "2625.01, true", "2700.00, true", "2950.00, true", "2950.01, false"})
        void gap_detection_for_pricing_screens(String unitPrice, boolean inGap) {
            assertThat(calculator.isInSlabGap(new BigDecimal(unitPrice), APPAREL_DEMO)).isEqualTo(inGap);
        }

        @Test
        void flat_rules_never_have_a_gap() {
            assertThat(calculator.isInSlabGap(new BigDecimal("2700"), TaxRuleSet.flat("5208", new BigDecimal("5")))).isFalse();
        }
    }

    @Test
    void exclusive_intra_state_adds_equal_halves() {
        TaxLineResult r = calculator.calculate(
                new TaxLineRequest("P1", new BigDecimal("100"), new BigDecimal("62000.00"), APPAREL_DEMO),
                new TaxPolicy(PriceMode.EXCLUSIVE, SupplyType.INTRA_STATE, GapPolicy.REJECT));
        // per unit 620 -> 5 %
        assertThat(r.taxableValue()).isEqualByComparingTo("62000.00");
        assertThat(r.cgstAmount()).isEqualByComparingTo("1550.00");
        assertThat(r.sgstAmount()).isEqualByComparingTo("1550.00");
        assertThat(r.lineTotal()).isEqualByComparingTo("65100.00");
    }

    @Test
    void exclusive_never_has_a_gap_even_with_paisa_between_bounds() {
        TaxLineResult r = calculator.calculate(
                new TaxLineRequest("P1", new BigDecimal("3"), new BigDecimal("7500.01"), APPAREL_DEMO),
                new TaxPolicy(PriceMode.EXCLUSIVE, SupplyType.INTRA_STATE, GapPolicy.REJECT));
        // per unit 2500.0033 lies between 2500.00 and 2500.01: falls back to the slab whose minimum it passed
        assertThat(r.gstRate()).isEqualByComparingTo("5");
    }

    @Test
    void inter_state_uses_igst_only() {
        TaxLineResult r = calculator.calculate(
                new TaxLineRequest("L1", BigDecimal.ONE, new BigDecimal("1050.00"), APPAREL_DEMO),
                new TaxPolicy(PriceMode.INCLUSIVE, SupplyType.INTER_STATE, GapPolicy.HIGHER_RATE));
        assertThat(r.igstAmount()).isEqualByComparingTo("50.00");
        assertThat(r.igstRate()).isEqualByComparingTo("5");
        assertThat(r.cgstAmount()).isZero();
        assertThat(r.sgstAmount()).isZero();
    }

    @Test
    void zero_amount_line_is_all_zero() {
        TaxLineResult r = inclusive("0.00", "1", GapPolicy.REJECT);
        assertThat(r.taxableValue()).isZero();
        assertThat(r.totalTax()).isZero();
    }

    @Test
    void cess_is_included_in_back_calculation() {
        TaxRuleSet withCess = new TaxRuleSet("9999", ValueBasis.NONE,
                List.of(new TaxSlab(BigDecimal.ZERO, null, new BigDecimal("12"), new BigDecimal("1"))));
        TaxLineResult r = calculator.calculate(new TaxLineRequest("L1", BigDecimal.ONE, new BigDecimal("1130.00"), withCess),
                inclusiveIntra(GapPolicy.REJECT));
        assertThat(r.taxableValue()).isEqualByComparingTo("1000.00");
        assertThat(r.cessAmount()).isEqualByComparingTo("10.00");
        assertThat(r.cgstAmount().add(r.sgstAmount())).isEqualByComparingTo("120.00");
        assertThat(r.lineTotal()).isEqualByComparingTo("1130.00");
    }

    @ParameterizedTest
    @CsvSource({"0.01", "1.99", "999.99", "1299.00", "2624.99", "2951.00", "18500.00", "123456.78"})
    void every_inclusive_line_adds_up_to_the_paisa(String amount) {
        TaxLineResult r = inclusive(amount, "1", GapPolicy.HIGHER_RATE);
        assertThat(r.taxableValue().add(r.totalTax())).isEqualByComparingTo(amount);
        assertThat(r.cgstAmount().subtract(r.sgstAmount()).abs()).isLessThanOrEqualTo(new BigDecimal("0.01"));
    }

    @Nested
    class RuleSetValidation {
        @Test
        void rejects_overlapping_slabs() {
            assertThatThrownBy(() -> new TaxRuleSet("6205", ValueBasis.PER_UNIT_TAXABLE_VALUE, List.of(
                    new TaxSlab(BigDecimal.ZERO, new BigDecimal("2500"), new BigDecimal("5"), null),
                    new TaxSlab(new BigDecimal("2500"), null, new BigDecimal("18"), null))))
                    .hasMessageContaining("overlap");
        }

        @Test
        void rejects_rules_not_starting_at_zero() {
            assertThatThrownBy(() -> new TaxRuleSet("6205", ValueBasis.PER_UNIT_TAXABLE_VALUE, List.of(
                    new TaxSlab(BigDecimal.ONE, null, new BigDecimal("5"), null))))
                    .hasMessageContaining("start at 0");
        }

        @Test
        void rejects_open_ended_middle_slab() {
            assertThatThrownBy(() -> new TaxRuleSet("6205", ValueBasis.PER_UNIT_TAXABLE_VALUE, List.of(
                    new TaxSlab(BigDecimal.ZERO, null, new BigDecimal("5"), null),
                    new TaxSlab(new BigDecimal("2500.01"), null, new BigDecimal("18"), null))))
                    .hasMessageContaining("open-ended");
        }

        @Test
        void flat_rule_must_have_single_slab() {
            assertThatThrownBy(() -> new TaxRuleSet("6205", ValueBasis.NONE, APPAREL_DEMO.slabs()))
                    .hasMessageContaining("exactly one slab");
        }
    }

    @Test
    void supply_type_from_state_codes() {
        assertThat(SupplyType.of("33", "33")).isEqualTo(SupplyType.INTRA_STATE);
        assertThat(SupplyType.of("33", "29")).isEqualTo(SupplyType.INTER_STATE);
    }
}
