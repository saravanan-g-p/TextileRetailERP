package com.tre.inventory.reservation;

import com.tre.commons.error.BusinessException;
import com.tre.commons.reference.ReferenceData;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.time.BusinessClock;
import com.tre.inventory.config.InventoryProperties;
import com.tre.inventory.reservation.ReservationDtos.Availability;
import com.tre.inventory.reservation.ReservationDtos.Reservation;
import com.tre.inventory.reservation.ReservationDtos.ReserveRequest;
import com.tre.inventory.stock.Roll;
import com.tre.inventory.stock.RollService;
import com.tre.inventory.stock.StockEngine;
import com.tre.inventory.stock.StockEngine.Balance;
import com.tre.inventory.stock.StockEngine.Key;
import com.tre.inventory.stock.Zone;
import com.tre.inventory.variant.VariantRef;
import com.tre.inventory.variant.Variants;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stock reservations (BR-INV-03, Saga B and E). A reservation moves nothing; it raises reserved_qty on the balance
 * (and reserved_length on a roll) so nobody else can take that stock until it is consumed, released or expires.
 * Lock order is the same as for postings: balance row, then roll, then the reservation row.
 */
@Service
public class ReservationService {

    static final String SELECT = "SELECT r.id, r.source_service, r.source_ref_type, r.source_ref_id, r.variant_id, r.location_id, r.zone,"
            + " r.roll_id, f.roll_barcode, r.quantity, r.status, r.expires_at, r.consumed_ledger_id, r.release_reason"
            + " FROM stock_reservation r LEFT JOIN fabric_roll f ON f.id = r.roll_id";
    private static final Map<String, String> SOURCE_SERVICE = Map.of("POS_BILL_LINE", "sales-service", "PURCHASE_RETURN_LINE", "purchase-service");
    private static final Map<String, String> PERMISSION = Map.of("POS_BILL_LINE", "POS_BILL", "PURCHASE_RETURN_LINE", "PURCHASE_RETURN_POST");
    private static final Set<String> SELL_ZONES = Zone.SELLABLE;

    private final JdbcClient jdbc;
    private final StockEngine engine;
    private final RollService rolls;
    private final Variants variants;
    private final ReferenceData reference;
    private final BusinessClock clock;
    private final InventoryProperties props;

    ReservationService(JdbcClient jdbc, StockEngine engine, RollService rolls, Variants variants, ReferenceData reference,
            BusinessClock clock, InventoryProperties props) {
        this.jdbc = jdbc;
        this.engine = engine;
        this.rolls = rolls;
        this.variants = variants;
        this.reference = reference;
        this.clock = clock;
        this.props = props;
    }

    public Reservation get(long id) {
        Reservation r = find(id).orElseThrow(() -> notFound(id));
        CurrentUser.requireLocation(r.locationId());
        return r;
    }

    public Optional<Reservation> find(long id) {
        return jdbc.sql(SELECT + " WHERE r.id=?").param(id).query(Reservation.class).optional();
    }

    @Transactional
    public Reservation reserve(ReserveRequest req) {
        String permission = PERMISSION.get(req.refType());
        if (!CurrentUser.has(permission)) {
            throw BusinessException.forbidden("GEN-403-PERMISSION", "You need " + permission + " to reserve stock for " + req.refType() + ".");
        }
        CurrentUser.requireLocation(req.locationId());
        String sourceService = SOURCE_SERVICE.get(req.refType());
        VariantRef v = variants.require(req.variantId());
        if (!v.active() && "POS_BILL_LINE".equals(req.refType())) {
            throw BusinessException.unprocessable("INV-422-VARIANT-INACTIVE", "Item " + v.skuCode() + " is inactive and cannot be sold.");
        }
        reference.requireActiveLocation(req.locationId());
        String zone = req.zone() == null ? Zone.SALEABLE : req.zone();
        if ("POS_BILL_LINE".equals(req.refType()) && !SELL_ZONES.contains(zone)) {
            throw BusinessException.unprocessable("INV-422-ZONE", "Only SALEABLE or REMNANT stock can be billed, not " + zone + ".");
        }
        if (req.quantity().stripTrailingZeros().scale() > v.uomDecimals()) {
            throw BusinessException.unprocessable("INV-422-QTY-DECIMALS", "Item " + v.skuCode() + " allows " + v.uomDecimals()
                    + " decimal places in " + v.stockUomCode() + ".");
        }
        Long rollId = null;
        if (v.rollTracked()) {
            if (req.rollBarcode() == null || req.rollBarcode().isBlank()) {
                throw BusinessException.unprocessable("INV-422-ROLL-REQUIRED", "Item " + v.skuCode() + " is roll fabric: scan the roll to cut from.");
            }
            Roll roll = rolls.requireByBarcode(req.rollBarcode().strip());
            if (roll.variantId() != v.variantId()) {
                throw BusinessException.unprocessable("INV-422-ROLL-ITEM", "Roll " + roll.rollBarcode() + " is not item " + v.skuCode() + ".");
            }
            rollId = roll.id();
        } else if (req.rollBarcode() != null && !req.rollBarcode().isBlank()) {
            throw BusinessException.unprocessable("INV-422-NOT-ROLL", "Item " + v.skuCode() + " is not roll fabric.");
        }
        Duration ttl = ttl(req.refType(), req.ttlSeconds(), req.locationId());

        Optional<Reservation> existing = jdbc.sql(SELECT + " WHERE r.source_service=? AND r.source_ref_type=? AND r.source_ref_id=?")
                .params(sourceService, req.refType(), req.refId()).query(Reservation.class).optional();
        if (existing.isPresent()) {
            Reservation e = existing.get();
            if (e.variantId() != req.variantId() || e.locationId() != req.locationId() || !e.zone().equals(zone)
                    || !java.util.Objects.equals(e.rollId(), rollId)) {
                throw BusinessException.conflict("INV-409-RESERVATION-SOURCE", "Line " + req.refId()
                        + " already holds a reservation for a different item, roll or location. Release it first.");
            }
        }
        Key key = new Key(req.variantId(), req.locationId(), zone);
        Balance balance = engine.lock(List.of(key)).get(key);
        Roll roll = rollId == null ? null : rolls.lock(List.of(rollId)).get(rollId);
        if (roll != null && (roll.locationId() != req.locationId() || !roll.zone().equals(zone) || "CLOSED".equals(roll.status()))) {
            throw BusinessException.conflict("INV-409-ROLL-PLACE", "Roll " + roll.rollBarcode() + " is not in " + zone + " stock at this location.");
        }
        Reservation current = existing.isEmpty() ? null : lockRow(existing.get().id());
        BigDecimal held = current != null && "ACTIVE".equals(current.status()) ? current.quantity() : BigDecimal.ZERO;
        if (current != null && "CONSUMED".equals(current.status())) {
            throw BusinessException.conflict("INV-409-RESERVATION-CONSUMED", "Line " + req.refId() + " was already billed and its stock issued.");
        }
        BigDecimal delta = req.quantity().subtract(held);
        if (delta.signum() > 0) {
            if (balance.available().compareTo(delta) < 0) {
                throw insufficient(v, balance.available().add(held), req.quantity());
            }
            if (roll != null && roll.availableLength().compareTo(delta) < 0) {
                throw BusinessException.conflict("INV-409-ROLL-SHORT", "Roll " + roll.rollBarcode() + " has only "
                        + roll.availableLength().add(held).stripTrailingZeros().toPlainString() + " " + v.stockUomCode() + " free.");
            }
        }
        if (delta.signum() != 0) {
            engine.changeReserved(key, delta);
            if (roll != null) {
                rolls.changeReserved(roll.id(), delta);
            }
        }
        long id;
        if (current == null) {
            GeneratedKeyHolder keys = new GeneratedKeyHolder();
            jdbc.sql("INSERT INTO stock_reservation (source_service, source_ref_type, source_ref_id, variant_id, location_id, zone, roll_id,"
                            + " quantity, expires_at, created_by) VALUES (?,?,?,?,?,?,?,?, DATE_ADD(NOW(6), INTERVAL ? SECOND), ?)")
                    .params(sourceService, req.refType(), req.refId(), req.variantId(), req.locationId(), zone, rollId, req.quantity(),
                            ttl.toSeconds(), CurrentUser.id())
                    .update(keys, "id");
            id = keys.getKey().longValue();
        } else {
            id = current.id();
            jdbc.sql("UPDATE stock_reservation SET quantity=?, status='ACTIVE', expires_at=DATE_ADD(NOW(6), INTERVAL ? SECOND),"
                            + " released_at=NULL, release_reason=NULL, version=version+1 WHERE id=?")
                    .params(req.quantity(), ttl.toSeconds(), id).update();
        }
        return find(id).orElseThrow();
    }

    /** Renews an ACTIVE reservation (finalize extends all lines first, Saga B). An expired one cannot be revived. */
    @Transactional
    public Reservation extend(long id, Integer ttlSeconds) {
        Reservation r = find(id).orElseThrow(() -> notFound(id));
        CurrentUser.requireLocation(r.locationId());
        requireOwner(r);
        if (!"ACTIVE".equals(r.status())) {
            throw BusinessException.conflict("INV-409-RESERVATION-" + r.status(), "Reservation " + id + " is " + r.status()
                    + ". Add the line again to reserve fresh stock.");
        }
        Duration ttl = ttl(r.sourceRefType(), ttlSeconds, r.locationId());
        int rows = jdbc.sql("UPDATE stock_reservation SET expires_at=DATE_ADD(NOW(6), INTERVAL ? SECOND), version=version+1"
                + " WHERE id=? AND status='ACTIVE'").params(ttl.toSeconds(), id).update();
        if (rows == 0) {
            throw BusinessException.conflict("INV-409-RESERVATION-EXPIRED", "Reservation " + id + " expired a moment ago. Add the line again.");
        }
        return find(id).orElseThrow();
    }

    @Transactional
    public Reservation release(long id, String reason) {
        Reservation r = find(id).orElseThrow(() -> notFound(id));
        CurrentUser.requireLocation(r.locationId());
        requireOwner(r);
        if ("CONSUMED".equals(r.status())) {
            throw BusinessException.conflict("INV-409-RESERVATION-CONSUMED", "Reservation " + id + " was already issued; post a return instead.");
        }
        endReservation(r, "RELEASED", reason == null ? "RELEASED" : reason);
        return find(id).orElseThrow();
    }

    /**
     * Ends a reservation that is still ACTIVE (releases the held quantity). No-op if it already ended, so the call is
     * safe to repeat. Used by release, bill-abandoned and the expiry job.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean endReservation(Reservation r, String status, String reason) {
        Key key = new Key(r.variantId(), r.locationId(), r.zone());
        engine.lock(List.of(key));
        if (r.rollId() != null) {
            rolls.lock(List.of(r.rollId()));
        }
        Reservation locked = lockRow(r.id());
        if (!"ACTIVE".equals(locked.status())) {
            return false;
        }
        if ("EXPIRED".equals(status)) {
            Boolean due = jdbc.sql("SELECT expires_at < NOW(6) FROM stock_reservation WHERE id=?").param(r.id()).query(Boolean.class).single();
            if (!due) {
                return false;
            }
        }
        engine.changeReserved(key, locked.quantity().negate());
        if (locked.rollId() != null) {
            rolls.changeReserved(locked.rollId(), locked.quantity().negate());
        }
        jdbc.sql("UPDATE stock_reservation SET status=?, released_at=NOW(6), release_reason=?, version=version+1 WHERE id=?")
                .params(status, reason.length() > 30 ? reason.substring(0, 30) : reason, r.id()).update();
        return true;
    }

    /**
     * Marks an ACTIVE reservation consumed by a ledger row. The caller has already locked balance and roll and moved
     * {@code used} of the reserved quantity in the posting; anything left over is released here.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void consume(Reservation locked, BigDecimal used, long ledgerId) {
        BigDecimal rest = locked.quantity().subtract(used);
        if (rest.signum() > 0) {
            engine.changeReserved(new Key(locked.variantId(), locked.locationId(), locked.zone()), rest.negate());
            if (locked.rollId() != null) {
                rolls.changeReserved(locked.rollId(), rest.negate());
            }
        }
        jdbc.sql("UPDATE stock_reservation SET status='CONSUMED', consumed_ledger_id=?, version=version+1 WHERE id=?")
                .params(ledgerId, locked.id()).update();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Reservation lockRow(long id) {
        return jdbc.sql("SELECT r.id, r.source_service, r.source_ref_type, r.source_ref_id, r.variant_id, r.location_id, r.zone, r.roll_id,"
                        + " NULL AS roll_barcode, r.quantity, r.status, r.expires_at, r.consumed_ledger_id, r.release_reason"
                        + " FROM stock_reservation r WHERE r.id=? FOR UPDATE")
                .param(id).query(Reservation.class).single();
    }

    List<Long> dueForExpiry(int limit) {
        return jdbc.sql("SELECT id FROM stock_reservation WHERE status='ACTIVE' AND expires_at < NOW(6) ORDER BY expires_at LIMIT ?")
                .param(limit).query(Long.class).list();
    }

    public List<Availability> availability(long locationId, List<Long> variantIds) {
        CurrentUser.requireLocation(locationId);
        Map<Long, BigDecimal[]> sums = new HashMap<>();
        jdbc.sql("SELECT variant_id, zone, on_hand_qty, reserved_qty FROM stock_balance WHERE location_id=:loc AND variant_id IN (:ids)"
                        + " AND zone IN ('SALEABLE','REMNANT')")
                .param("loc", locationId).param("ids", variantIds)
                .query(rs -> {
                    BigDecimal[] s = sums.computeIfAbsent(rs.getLong(1), k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
                    int slot = Zone.SALEABLE.equals(rs.getString(2)) ? 0 : 1;
                    s[slot] = s[slot].add(rs.getBigDecimal(3));
                    s[2] = s[2].add(rs.getBigDecimal(4));
                });
        return variantIds.stream().distinct().map(id -> {
            BigDecimal[] s = sums.getOrDefault(id, new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
            return new Availability(id, locationId, s[0], s[1], s[2], s[0].add(s[1]).subtract(s[2]));
        }).toList();
    }

    private Duration ttl(String refType, Integer ttlSeconds, long locationId) {
        Duration ttl;
        if (ttlSeconds != null) {
            ttl = Duration.ofSeconds(ttlSeconds);
        } else if ("POS_BILL_LINE".equals(refType)) {
            ttl = reference.setting("pos.reservation.ttl-minutes", clock.businessDate(), locationId, null, null)
                    .map(n -> Duration.ofMinutes(n.asInt())).orElse(props.reservationTtl());
        } else {
            ttl = props.reservationMaxTtl();
        }
        return ttl.compareTo(props.reservationMaxTtl()) > 0 ? props.reservationMaxTtl() : ttl;
    }

    private static void requireOwner(Reservation r) {
        String permission = PERMISSION.get(r.sourceRefType());
        if (permission != null && !CurrentUser.has(permission)) {
            throw BusinessException.forbidden("GEN-403-PERMISSION", "You need " + permission + " to change this reservation.");
        }
    }

    static BusinessException insufficient(VariantRef v, BigDecimal free, BigDecimal wanted) {
        return BusinessException.conflict("INV-409-INSUFFICIENT", "Only " + free.stripTrailingZeros().toPlainString() + " "
                + v.stockUomCode() + " of " + v.skuCode() + " is available; " + wanted.stripTrailingZeros().toPlainString() + " requested.");
    }

    private static BusinessException notFound(long id) {
        return BusinessException.notFound("INV-404-RESERVATION", "Reservation " + id + " was not found.");
    }
}
