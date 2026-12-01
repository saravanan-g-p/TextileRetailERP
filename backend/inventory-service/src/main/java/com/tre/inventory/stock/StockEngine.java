package com.tre.inventory.stock;

import com.tre.commons.error.BusinessException;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.web.CorrelationId;
import com.tre.inventory.stock.Movement.Side;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only code that writes stock_ledger and stock_balance (BR-INV-01/02, DEC-T14).
 * <ol>
 *   <li>All balance rows touched by the batch are created if missing and locked in ascending
 *       (variant, location, zone) order, so two postings can never deadlock on each other.</li>
 *   <li>Each movement checks availability at its source (reserved stock may only be taken by the reservation that
 *       holds it), inserts one insert-only ledger row and updates the locked balances.</li>
 *   <li>Cost: receipts with a cost feed the moving average; everything else carries the current average.</li>
 * </ol>
 * Fabric rolls are updated by the caller after this returns (rolls are always locked after balances).
 */
@Component
public class StockEngine {

    private final JdbcClient jdbc;
    private final CostService costs;

    StockEngine(JdbcClient jdbc, CostService costs) {
        this.jdbc = jdbc;
        this.costs = costs;
    }

    public record Key(long variantId, long locationId, String zone) implements Comparable<Key> {
        @Override
        public int compareTo(Key o) {
            return Comparator.comparingLong(Key::variantId).thenComparingLong(Key::locationId).thenComparing(Key::zone).compare(this, o);
        }
    }

    public record Balance(BigDecimal onHand, BigDecimal reserved) {
        public BigDecimal available() {
            return onHand.subtract(reserved);
        }
    }

    public record Posted(long ledgerId, Movement movement, BigDecimal unitCost, BigDecimal value) {
    }

    /** Locks the balance rows for the given keys (creating empty rows where needed), in the global lock order. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<Key, Balance> lock(java.util.Collection<Key> keys) {
        TreeSet<Key> ordered = new TreeSet<>(keys);
        Map<Key, Balance> out = new HashMap<>();
        for (Key k : ordered) {
            // Lock first; insert only when the row is missing. INSERT IGNORE on an existing row takes a shared lock,
            // and two transactions upgrading S to X on the same row deadlock (seen with 20 parallel reservations).
            java.util.Optional<Balance> b = selectForUpdate(k);
            if (b.isEmpty()) {
                jdbc.sql("INSERT IGNORE INTO stock_balance (variant_id, location_id, zone) VALUES (?,?,?)")
                        .params(k.variantId(), k.locationId(), k.zone()).update();
                b = selectForUpdate(k);
            }
            out.put(k, b.orElseThrow());
        }
        return out;
    }

    private java.util.Optional<Balance> selectForUpdate(Key k) {
        return jdbc.sql("SELECT on_hand_qty, reserved_qty FROM stock_balance WHERE variant_id=? AND location_id=? AND zone=? FOR UPDATE")
                .params(k.variantId(), k.locationId(), k.zone())
                .query((rs, i) -> new Balance(rs.getBigDecimal(1), rs.getBigDecimal(2))).optional();
    }

    public static Key key(long variantId, Side side) {
        return new Key(variantId, side.locationId(), side.zone());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public List<Posted> post(List<Movement> movements, LocalDate businessDate) {
        List<Key> keys = new ArrayList<>();
        for (Movement m : movements) {
            if (m.quantity().signum() <= 0) {
                throw new IllegalArgumentException("Movement quantity must be positive");
            }
            if (m.from() != null) {
                keys.add(key(m.variantId(), m.from()));
            }
            if (m.to() != null) {
                keys.add(key(m.variantId(), m.to()));
            }
        }
        Map<Key, Balance> balances = new HashMap<>(lock(keys));
        costs.lockAll(new TreeSet<>(movements.stream().filter(m -> m.from() == null || m.to() == null).map(Movement::variantId).toList()));
        String actor = CurrentUser.id();
        String actorType = CurrentUser.SYSTEM.equals(actor) ? "SYSTEM" : (CurrentUser.isUser() ? "USER" : "SERVICE");
        List<Posted> posted = new ArrayList<>();
        for (Movement m : movements) {
            BigDecimal reservedUse = m.fromReserved() == null ? BigDecimal.ZERO : m.fromReserved();
            if (m.from() != null) {
                Key k = key(m.variantId(), m.from());
                Balance b = balances.get(k);
                BigDecimal free = b.available().add(reservedUse);
                if (free.compareTo(m.quantity()) < 0) {
                    throw BusinessException.conflict("INV-409-INSUFFICIENT", "Only " + free.stripTrailingZeros().toPlainString()
                            + " available for item " + m.variantId() + " at location " + m.from().locationId() + " (" + m.from().zone()
                            + "); " + m.quantity().stripTrailingZeros().toPlainString() + " needed. Negative stock is not allowed (BR-INV-02).");
                }
                balances.put(k, new Balance(b.onHand().subtract(m.quantity()), b.reserved().subtract(reservedUse)));
            }
            if (m.to() != null) {
                Key k = key(m.variantId(), m.to());
                Balance b = balances.get(k);
                balances.put(k, new Balance(b.onHand().add(m.quantity()), b.reserved()));
            }
            boolean receipt = m.from() == null && m.unitCost() != null;
            boolean issue = m.to() == null;
            BigDecimal unitCost = receipt ? m.unitCost() : (issue ? costs.lockAverage(m.variantId()) : costs.currentAverage(m.variantId()));
            BigDecimal value = m.quantity().multiply(unitCost).setScale(2, RoundingMode.HALF_UP);
            long ledgerId = insertLedger(m, unitCost, value, businessDate, actorType, actor);
            if (receipt) {
                costs.receive(m.variantId(), m.quantity(), unitCost, ledgerId, m.type());
            } else if (issue) {
                costs.applyIssue(m.variantId(), m.quantity(), unitCost, ledgerId);
            }
            if (m.from() != null) {
                update(key(m.variantId(), m.from()), m.quantity().negate(), reservedUse.negate(), ledgerId);
            }
            if (m.to() != null) {
                update(key(m.variantId(), m.to()), m.quantity(), BigDecimal.ZERO, ledgerId);
            }
            posted.add(new Posted(ledgerId, m, unitCost, value));
        }
        return posted;
    }

    /** Changes only the reserved quantity of a locked balance (reservation create, change, release). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void changeReserved(Key k, BigDecimal delta) {
        jdbc.sql("UPDATE stock_balance SET reserved_qty = reserved_qty + ?, version=version+1 WHERE variant_id=? AND location_id=? AND zone=?")
                .params(delta, k.variantId(), k.locationId(), k.zone()).update();
    }

    private void update(Key k, BigDecimal onHandDelta, BigDecimal reservedDelta, long ledgerId) {
        jdbc.sql("UPDATE stock_balance SET on_hand_qty = on_hand_qty + ?, reserved_qty = reserved_qty + ?, last_ledger_id=?, version=version+1"
                        + " WHERE variant_id=? AND location_id=? AND zone=?")
                .params(onHandDelta, reservedDelta, ledgerId, k.variantId(), k.locationId(), k.zone()).update();
    }

    private long insertLedger(Movement m, BigDecimal unitCost, BigDecimal value, LocalDate businessDate, String actorType, String actor) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        Movement.Source s = m.source();
        jdbc.sql("INSERT INTO stock_ledger (movement_type, variant_id, roll_id, quantity, stock_uom_code, txn_uom_code, txn_qty,"
                        + " conversion_factor, from_location_id, from_zone, to_location_id, to_zone, unit_cost, total_value, source_service,"
                        + " source_doc_type, source_doc_id, source_doc_number, source_line_id, source_line_seq, business_date, actor_type,"
                        + " actor_id, event_id, correlation_id) VALUES (?,?,?,?,(SELECT stock_uom_code FROM ref_variant WHERE variant_id=?),"
                        + "?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
                .params(m.type(), m.variantId(), m.rollId(), m.quantity(), m.variantId(), m.txnUom(), m.txnQty(), m.factor(),
                        m.from() == null ? null : m.from().locationId(), m.from() == null ? null : m.from().zone(),
                        m.to() == null ? null : m.to().locationId(), m.to() == null ? null : m.to().zone(), unitCost, value, s.service(),
                        s.docType(), s.docId(), s.docNumber(), s.lineId(), s.seq(), businessDate, actorType, actor, s.eventId(),
                        CorrelationId.current())
                .update(keys, "id");
        return keys.getKey().longValue();
    }
}
