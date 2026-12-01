package com.tre.inventory.stock;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class CostServiceTest {

    private static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    @Test
    void weightedAverageOfOldStockAndReceipt() {
        // 10 @ 900 on hand, receive 5 @ 960: (9000 + 4800) / 15 = 920
        assertEquals(d("920.0000"), CostService.averageAfterReceipt(d("10"), d("9000.00"), d("5"), d("4800.00"), d("960")));
    }

    @Test
    void emptyStockTakesTheReceiptCost() {
        assertEquals(d("80.0000"), CostService.averageAfterReceipt(BigDecimal.ZERO, BigDecimal.ZERO, d("49.5"), d("3960.00"), d("80")));
    }

    @Test
    void negativeResidualValueIsIgnored() {
        assertEquals(d("100.0000"), CostService.averageAfterReceipt(d("1"), d("-0.01"), d("2"), d("200.00"), d("100")));
    }

    @Test
    void roundsHalfUpToFourPlaces() {
        // (100 + 3 x 33.33) / 4 = 49.9975
        assertEquals(d("49.9975"), CostService.averageAfterReceipt(d("1"), d("100.00"), d("3"), d("99.99"), d("33.33")));
    }
}
