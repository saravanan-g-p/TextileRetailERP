package com.tre.tax;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Splits an amount across weights so that the parts are rounded to the paisa
 * and add up exactly to the amount (largest-remainder method). Used for
 * bill-discount apportionment (BR-RET-05) and landed-cost spreading.
 */
public final class MoneyAllocator {

    private MoneyAllocator() {
    }

    public static List<BigDecimal> allocate(BigDecimal amount, List<BigDecimal> weights) {
        if (weights.isEmpty()) {
            return List.of();
        }
        BigDecimal total = weights.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal target = Money.round(amount);
        if (total.signum() == 0) {
            if (target.signum() != 0) {
                throw new IllegalArgumentException("Cannot allocate a non-zero amount over zero weights");
            }
            return weights.stream().map(w -> BigDecimal.ZERO.setScale(Money.SCALE)).toList();
        }
        for (BigDecimal w : weights) {
            if (w.signum() < 0) {
                throw new IllegalArgumentException("Weights cannot be negative");
            }
        }
        long targetPaise = target.movePointRight(Money.SCALE).longValueExact();
        long[] paise = new long[weights.size()];
        BigDecimal[] remainders = new BigDecimal[weights.size()];
        long assigned = 0;
        for (int i = 0; i < weights.size(); i++) {
            BigDecimal exact = BigDecimal.valueOf(targetPaise).multiply(weights.get(i))
                    .divide(total, Money.WORK_SCALE, RoundingMode.HALF_UP);
            BigDecimal floor = exact.setScale(0, RoundingMode.FLOOR);
            paise[i] = floor.longValueExact();
            remainders[i] = exact.subtract(floor);
            assigned += paise[i];
        }
        long left = targetPaise - assigned;
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < weights.size(); i++) {
            order.add(i);
        }
        // Largest remainder first; ties go to the earlier line so the result is deterministic.
        order.sort(Comparator.<Integer, BigDecimal>comparing(i -> remainders[i]).reversed().thenComparing(i -> i));
        for (int k = 0; k < left; k++) {
            paise[order.get(k % order.size())]++;
        }
        List<BigDecimal> result = new ArrayList<>(weights.size());
        for (long p : paise) {
            result.add(BigDecimal.valueOf(p, Money.SCALE));
        }
        return result;
    }
}
