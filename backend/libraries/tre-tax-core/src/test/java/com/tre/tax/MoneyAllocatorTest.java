package com.tre.tax;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class MoneyAllocatorTest {

    private static List<BigDecimal> bd(String... v) {
        return java.util.Arrays.stream(v).map(BigDecimal::new).toList();
    }

    @Test
    void parts_always_sum_to_the_amount() {
        List<BigDecimal> parts = MoneyAllocator.allocate(new BigDecimal("100.00"), bd("1", "1", "1"));
        assertThat(parts).containsExactly(new BigDecimal("33.34"), new BigDecimal("33.33"), new BigDecimal("33.33"));
        assertThat(parts.stream().reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("100.00");
    }

    @Test
    void ten_percent_bill_discount_example() {
        // BR-RET-05: bill discount 129.90 + 50.00 over two lines of 1299 and 500
        List<BigDecimal> parts = MoneyAllocator.allocate(new BigDecimal("179.90"), bd("1299.00", "500.00"));
        assertThat(parts).containsExactly(new BigDecimal("129.90"), new BigDecimal("50.00"));
    }

    @Test
    void zero_weights_and_zero_amount() {
        assertThat(MoneyAllocator.allocate(BigDecimal.ZERO, bd("0", "0"))).containsExactly(
                new BigDecimal("0.00"), new BigDecimal("0.00"));
    }

    @Test
    void round_off_to_rupee() {
        assertThat(Money.roundOffToRupee(new BigDecimal("1169.10"))).isEqualByComparingTo("-0.10");
        assertThat(Money.roundOffToRupee(new BigDecimal("1169.50"))).isEqualByComparingTo("0.50");
        assertThat(Money.roundOffToRupee(new BigDecimal("1169.00"))).isEqualByComparingTo("0.00");
    }
}
