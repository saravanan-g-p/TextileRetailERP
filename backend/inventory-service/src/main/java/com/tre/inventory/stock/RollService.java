package com.tre.inventory.stock;

import com.tre.commons.error.BusinessException;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Roll-level fabric stock. The ledger carries the roll id on every movement, so a roll's remaining length is
 * provable from the ledger. Rolls are locked after balances, in ascending id order (DEC-T14).
 */
@Component
public class RollService {

    private final JdbcClient jdbc;

    RollService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Roll> byBarcode(String barcode) {
        return jdbc.sql("SELECT " + Roll.COLUMNS + " FROM fabric_roll WHERE roll_barcode=?").param(barcode).query(Roll.class).optional();
    }

    public Roll requireByBarcode(String barcode) {
        return byBarcode(barcode).orElseThrow(() -> BusinessException.notFound("INV-404-ROLL", "Roll " + barcode + " was not found."));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Map<Long, Roll> lock(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<Roll> rows = jdbc.sql("SELECT " + Roll.COLUMNS + " FROM fabric_roll WHERE id IN (:ids) ORDER BY id FOR UPDATE")
                .param("ids", ids).query(Roll.class).list();
        return rows.stream().collect(Collectors.toMap(Roll::id, Function.identity()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public long create(String barcode, long variantId, Long parentId, String sourceType, long sourceDocId, long locationId, String zone,
            BigDecimal length, BigDecimal unitCost, LocalDateTime receivedAt) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO fabric_roll (roll_barcode, variant_id, parent_roll_id, source_type, source_doc_id, location_id, zone,"
                        + " original_length, remaining_length, unit_cost, received_at) VALUES (?,?,?,?,?,?,?,?,?,?,?)")
                .params(barcode, variantId, parentId, sourceType, sourceDocId, locationId, zone, length, length, unitCost, receivedAt)
                .update(keys, "id");
        return keys.getKey().longValue();
    }

    /** Whole roll moves (zone change, transfer); the length does not change. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void move(long rollId, long locationId, String zone) {
        jdbc.sql("UPDATE fabric_roll SET location_id=?, zone=?, version=version+1 WHERE id=?").params(locationId, zone, rollId).update();
    }

    /**
     * Length leaves the roll (sale cut, vendor return, loss). {@code reservedUse} is the part that was reserved for it.
     * A roll that reaches zero is CLOSED.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void consume(long rollId, BigDecimal length, BigDecimal reservedUse) {
        jdbc.sql("UPDATE fabric_roll SET remaining_length = remaining_length - ?, reserved_length = reserved_length - ?,"
                        + " status = CASE WHEN remaining_length = 0 THEN 'CLOSED' ELSE status END, version=version+1 WHERE id=?")
                .params(length, reservedUse, rollId).update();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void changeReserved(long rollId, BigDecimal delta) {
        jdbc.sql("UPDATE fabric_roll SET reserved_length = reserved_length + ?, version=version+1 WHERE id=?").params(delta, rollId).update();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void markRemnant(long rollId, String zone) {
        jdbc.sql("UPDATE fabric_roll SET status='REMNANT', zone=?, version=version+1 WHERE id=?").params(zone, rollId).update();
    }

    /** Length comes back to the roll (voided sale). A closed roll reopens as ACTIVE in SALEABLE, otherwise as REMNANT. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void restore(long rollId, BigDecimal length) {
        jdbc.sql("UPDATE fabric_roll SET remaining_length = remaining_length + ?, status = CASE WHEN status='CLOSED' THEN"
                        + " (CASE WHEN zone='SALEABLE' THEN 'ACTIVE' ELSE 'REMNANT' END) ELSE status END, version=version+1 WHERE id=?")
                .params(length, rollId).update();
    }
}
