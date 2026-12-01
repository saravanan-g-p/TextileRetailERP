package com.tre.inventory.stock;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Moving weighted average cost per variant, organization-wide (BR-INV-05). Receipts change the average; issues and
 * internal moves carry the current average and never change it.
 */
@Component
public class CostService {

    private final JdbcClient jdbc;

    CostService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record Cost(BigDecimal avg, BigDecimal qty, BigDecimal amount) {
    }

    Optional<Cost> lock(long variantId) {
        return jdbc.sql("SELECT avg_unit_cost, valued_qty, valued_amount FROM item_cost WHERE variant_id=? FOR UPDATE").param(variantId)
                .query((rs, i) -> new Cost(rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getBigDecimal(3))).optional();
    }

    /** Locks existing cost rows in ascending variant order (after balances, DEC-T14) so multi-item postings cannot deadlock. */
    @Transactional(propagation = Propagation.MANDATORY)
    void lockAll(java.util.Collection<Long> variantIds) {
        if (!variantIds.isEmpty()) {
            jdbc.sql("SELECT variant_id FROM item_cost WHERE variant_id IN (:ids) ORDER BY variant_id FOR UPDATE")
                    .param("ids", variantIds).query(Long.class).list();
        }
    }

    public BigDecimal currentAverage(long variantId) {
        return jdbc.sql("SELECT avg_unit_cost FROM item_cost WHERE variant_id=?").param(variantId).query(BigDecimal.class).optional()
                .orElse(BigDecimal.ZERO.setScale(4));
    }

    /** Stock enters at {@code unitCost}: new average = (old value + qty x cost) / (old qty + qty). */
    @Transactional(propagation = Propagation.MANDATORY)
    void receive(long variantId, BigDecimal qty, BigDecimal unitCost, long ledgerId, String cause) {
        BigDecimal value = qty.multiply(unitCost).setScale(2, RoundingMode.HALF_UP);
        Optional<Cost> current = lock(variantId);
        if (current.isEmpty()) {
            jdbc.sql("INSERT INTO item_cost (variant_id, avg_unit_cost, valued_qty, valued_amount, last_ledger_id) VALUES (?,?,?,?,?)")
                    .params(variantId, unitCost.setScale(4, RoundingMode.HALF_UP), qty, value, ledgerId).update();
            history(variantId, ledgerId, BigDecimal.ZERO, unitCost, qty, value, cause);
            return;
        }
        Cost c = current.get();
        BigDecimal newQty = c.qty().add(qty);
        BigDecimal newAmount = c.amount().add(value);
        BigDecimal newAvg = averageAfterReceipt(c.qty(), c.amount(), qty, value, unitCost);
        jdbc.sql("UPDATE item_cost SET avg_unit_cost=?, valued_qty=?, valued_amount=?, last_ledger_id=?, version=version+1 WHERE variant_id=?")
                .params(newAvg, newQty, newAmount, ledgerId, variantId).update();
        history(variantId, ledgerId, c.avg(), newAvg, qty, value, cause);
    }

    /** If the old value went negative through rounding or the stock was zero, the receipt cost becomes the average. */
    static BigDecimal averageAfterReceipt(BigDecimal oldQty, BigDecimal oldAmount, BigDecimal qty, BigDecimal value, BigDecimal unitCost) {
        BigDecimal newQty = oldQty.add(qty);
        if (oldQty.signum() <= 0 || oldAmount.signum() < 0) {
            return unitCost.setScale(4, RoundingMode.HALF_UP);
        }
        return oldAmount.add(value).divide(newQty, 4, RoundingMode.HALF_UP);
    }

    /** Locks the variant's cost row and returns the average that an issue will carry. */
    @Transactional(propagation = Propagation.MANDATORY)
    BigDecimal lockAverage(long variantId) {
        return lock(variantId).map(Cost::avg).orElse(BigDecimal.ZERO.setScale(4));
    }

    /** Stock leaves at the average (already locked); the average itself does not change. */
    @Transactional(propagation = Propagation.MANDATORY)
    void applyIssue(long variantId, BigDecimal qty, BigDecimal avg, long ledgerId) {
        Optional<Cost> current = lock(variantId);
        if (current.isEmpty()) {
            return;
        }
        Cost c = current.get();
        BigDecimal value = qty.multiply(avg).setScale(2, RoundingMode.HALF_UP);
        BigDecimal newQty = c.qty().subtract(qty).max(BigDecimal.ZERO);
        BigDecimal newAmount = newQty.signum() == 0 ? BigDecimal.ZERO : c.amount().subtract(value);
        jdbc.sql("UPDATE item_cost SET valued_qty=?, valued_amount=?, last_ledger_id=?, version=version+1 WHERE variant_id=?")
                .params(newQty, newAmount, ledgerId, variantId).update();
    }

    private void history(long variantId, long ledgerId, BigDecimal oldAvg, BigDecimal newAvg, BigDecimal qty, BigDecimal value, String cause) {
        jdbc.sql("INSERT INTO cost_history (variant_id, ledger_id, old_avg_cost, new_avg_cost, qty_in, value_in, cause) VALUES (?,?,?,?,?,?,?)")
                .params(variantId, ledgerId, oldAvg, newAvg, qty, value, cause).update();
    }
}
