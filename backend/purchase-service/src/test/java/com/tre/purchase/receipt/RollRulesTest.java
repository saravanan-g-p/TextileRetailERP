package com.tre.purchase.receipt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class RollRulesTest {

    @Test
    void barcodeFormat() {
        assertThat(RollRules.barcode(42, 7)).isEqualTo("RG00000042007");
        assertThatThrownBy(() -> RollRules.barcode(1, 1000)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void toleranceIsSymmetricAndInclusive() {
        BigDecimal two = new BigDecimal("2");
        assertThat(RollRules.withinTolerance(new BigDecimal("50"), new BigDecimal("49"), two)).isTrue();   // 2.00 %
        assertThat(RollRules.withinTolerance(new BigDecimal("50"), new BigDecimal("51"), two)).isTrue();
        assertThat(RollRules.withinTolerance(new BigDecimal("50"), new BigDecimal("48.9"), two)).isFalse(); // 2.20 %
        assertThat(RollRules.variancePercent(new BigDecimal("40"), new BigDecimal("41.5"))).isEqualByComparingTo("3.75");
    }
}
