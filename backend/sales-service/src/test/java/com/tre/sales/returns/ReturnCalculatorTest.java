package com.tre.sales.returns;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tre.sales.returns.ReturnCalculator.Amounts;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class ReturnCalculatorTest {

    private static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    /** Line of 3 shirts, net 1708.29 paid: taxable 1626.94 + CGST 40.68 + SGST 40.67 (intra-state, 5%). */
    private static final Amounts LINE = new Amounts(d("1708.29"), d("1626.94"), d("40.68"), d("40.67"), d("0.00"), d("0.00"));

    @Test
    void partialReturnIsProportionalAndAddsUp() {
        Amounts a = ReturnCalculator.forQuantity(d("3"), d("0"), d("1"), LINE, Amounts.ZERO);
        // 1708.29 / 3 = 569.43; 40.68 / 3 = 13.56; 40.67 / 3 = 13.556.. -> 13.56; taxable = 569.43 - 27.12
        assertThat(a.value()).isEqualByComparingTo("569.43");
        assertThat(a.cgst()).isEqualByComparingTo("13.56");
        assertThat(a.sgst()).isEqualByComparingTo("13.56");
        assertThat(a.taxable()).isEqualByComparingTo("542.31");
        assertThat(a.taxable().add(a.cgst()).add(a.sgst()).add(a.igst()).add(a.cess())).isEqualByComparingTo(a.value());
    }

    @Test
    void lastReturnTakesTheRemainderSoReturnsAddUpToTheLine() {
        Amounts first = ReturnCalculator.forQuantity(d("3"), d("0"), d("1"), LINE, Amounts.ZERO);
        Amounts second = ReturnCalculator.forQuantity(d("3"), d("1"), d("1"), LINE, first);
        Amounts both = new Amounts(first.value().add(second.value()), first.taxable().add(second.taxable()), first.cgst().add(second.cgst()),
                first.sgst().add(second.sgst()), d("0"), d("0"));
        Amounts last = ReturnCalculator.forQuantity(d("3"), d("2"), d("1"), LINE, both);
        assertThat(first.value().add(second.value()).add(last.value())).isEqualByComparingTo("1708.29");
        assertThat(first.cgst().add(second.cgst()).add(last.cgst())).isEqualByComparingTo("40.68");
        assertThat(first.sgst().add(second.sgst()).add(last.sgst())).isEqualByComparingTo("40.67");
        assertThat(first.taxable().add(second.taxable()).add(last.taxable())).isEqualByComparingTo("1626.94");
        assertThat(last.value()).isEqualByComparingTo("569.43");
        assertThat(last.sgst()).isEqualByComparingTo("13.55");
    }

    @Test
    void fullReturnInOneGoIsTheWholeLine() {
        Amounts a = ReturnCalculator.forQuantity(d("3"), d("0"), d("3"), LINE, Amounts.ZERO);
        assertThat(a).isEqualTo(LINE.minus(Amounts.ZERO));
    }

    @Test
    void fabricLengthIsProportional() {
        Amounts fabric = new Amounts(d("600.00"), d("571.43"), d("14.29"), d("14.28"), d("0"), d("0"));
        Amounts a = ReturnCalculator.forQuantity(d("2.500"), d("0"), d("1.000"), fabric, Amounts.ZERO);
        assertThat(a.value()).isEqualByComparingTo("240.00");
        assertThat(a.cgst()).isEqualByComparingTo("5.72");
        assertThat(a.sgst()).isEqualByComparingTo("5.71");
        assertThat(a.taxable()).isEqualByComparingTo("228.57");
    }

    @Test
    void cannotReturnMoreThanIsLeft() {
        assertThatThrownBy(() -> ReturnCalculator.forQuantity(d("3"), d("2"), d("2"), LINE, Amounts.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ReturnCalculator.forQuantity(d("3"), d("0"), d("0"), LINE, Amounts.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void conditionDecidesTheZone() {
        assertThat(ReturnService.zone("RESALEABLE")).isEqualTo("RETURNS");
        assertThat(ReturnService.zone("DAMAGED")).isEqualTo("DAMAGED");
        assertThat(ReturnService.zone("VENDOR_DEFECT")).isEqualTo("REJECTED");
    }
}
