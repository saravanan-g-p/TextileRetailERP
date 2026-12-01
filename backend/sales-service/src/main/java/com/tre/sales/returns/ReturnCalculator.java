package com.tre.sales.returns;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Value and GST of a returned quantity of one invoice line (BR-RET-05: never more than what was paid for it).
 * <p>
 * A partial return gets the paid amounts in proportion to the quantity, each tax head rounded to the paisa; the taxable
 * value is what is left, so value = taxable + taxes holds exactly. The return that brings the line to its full quantity
 * gets the remainder of every amount, so all returns of a line add up exactly to the invoice line. Pure, no I/O.
 */
public final class ReturnCalculator {

    private ReturnCalculator() {
    }

    /** Amounts of the invoice line (or the sums of its earlier returns). */
    public record Amounts(BigDecimal value, BigDecimal taxable, BigDecimal cgst, BigDecimal sgst, BigDecimal igst, BigDecimal cess) {

        public static final Amounts ZERO = new Amounts(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO);

        Amounts minus(Amounts o) {
            return new Amounts(value.subtract(o.value), taxable.subtract(o.taxable), cgst.subtract(o.cgst), sgst.subtract(o.sgst),
                    igst.subtract(o.igst), cess.subtract(o.cess));
        }
    }

    /**
     * @param soldQty     invoice line quantity
     * @param returnedQty quantity returned before this return
     * @param qty         quantity returned now (0 &lt; qty &lt;= soldQty - returnedQty, checked by the caller)
     * @param line        the invoice line's amounts (net_amount, taxable_value and tax heads)
     * @param earlier     the sums of the line's earlier returns
     */
    public static Amounts forQuantity(BigDecimal soldQty, BigDecimal returnedQty, BigDecimal qty, Amounts line, Amounts earlier) {
        if (qty.signum() <= 0 || returnedQty.add(qty).compareTo(soldQty) > 0) {
            throw new IllegalArgumentException("Return quantity " + qty + " is not available");
        }
        if (returnedQty.add(qty).compareTo(soldQty) == 0) {
            return line.minus(earlier);
        }
        BigDecimal value = share(line.value(), qty, soldQty);
        BigDecimal cgst = share(line.cgst(), qty, soldQty);
        BigDecimal sgst = share(line.sgst(), qty, soldQty);
        BigDecimal igst = share(line.igst(), qty, soldQty);
        BigDecimal cess = share(line.cess(), qty, soldQty);
        BigDecimal taxable = value.subtract(cgst).subtract(sgst).subtract(igst).subtract(cess);
        return new Amounts(value, taxable, cgst, sgst, igst, cess);
    }

    private static BigDecimal share(BigDecimal amount, BigDecimal qty, BigDecimal soldQty) {
        return amount.multiply(qty).divide(soldQty, 2, RoundingMode.HALF_UP);
    }
}
