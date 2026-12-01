package com.tre.inventory.query;

import com.tre.commons.api.PageResponse;
import com.tre.commons.error.BusinessException;
import com.tre.commons.security.CurrentUser;
import com.tre.inventory.query.StockViews.BalanceRow;
import com.tre.inventory.query.StockViews.LedgerRow;
import com.tre.inventory.query.StockViews.RollRow;
import com.tre.inventory.query.StockViews.ValuationRow;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Read side of the ledger, balances and rolls. Every query is limited to the caller's locations. */
@Service
class StockQueryService {

    private final JdbcClient jdbc;

    StockQueryService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Appends the location condition; returns false when the caller can see no location at all. */
    private static boolean scope(StringBuilder where, Map<String, Object> params, String column, Long locationId) {
        if (locationId != null) {
            CurrentUser.requireLocation(locationId);
            where.append(" AND ").append(column).append(" = :loc");
            params.put("loc", locationId);
        }
        Collection<Long> scope = CurrentUser.locationFilter();
        if (scope != null) {
            if (scope.isEmpty()) {
                return false;
            }
            where.append(" AND ").append(column).append(" IN (:scope)");
            params.put("scope", scope);
        }
        return true;
    }

    private static int size(int size) {
        return Math.min(Math.max(size, 1), 500);
    }

    PageResponse<BalanceRow> balances(Long locationId, Long variantId, String zone, boolean includeZero, int page, int size) {
        int s = size(size);
        int p = Math.max(page, 0);
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        Map<String, Object> params = new HashMap<>();
        if (!scope(where, params, "b.location_id", locationId)) {
            return PageResponse.of(List.of(), p, s, 0);
        }
        if (variantId != null) {
            where.append(" AND b.variant_id = :v");
            params.put("v", variantId);
        }
        if (zone != null) {
            where.append(" AND b.zone = :z");
            params.put("z", zone);
        }
        if (!includeZero) {
            where.append(" AND b.on_hand_qty > 0");
        }
        String from = " FROM stock_balance b JOIN ref_variant v ON v.variant_id = b.variant_id";
        long total = jdbc.sql("SELECT COUNT(*)" + from + where).params(params).query(Long.class).single();
        List<BalanceRow> rows = jdbc.sql("SELECT b.variant_id, v.sku_code, v.stock_uom_code, b.location_id, b.zone, b.on_hand_qty,"
                        + " b.reserved_qty, b.available_qty, b.updated_at" + from + where
                        + " ORDER BY v.sku_code, b.location_id, b.zone LIMIT :lim OFFSET :off")
                .params(params).param("lim", s).param("off", p * s).query(BalanceRow.class).list();
        return PageResponse.of(rows, p, s, total);
    }

    private static final String ROLL_SELECT = "SELECT f.id, f.roll_barcode, f.variant_id, v.sku_code, f.parent_roll_id, f.source_type,"
            + " f.source_doc_id, f.location_id, f.zone, f.original_length, f.remaining_length, f.reserved_length, f.available_length,"
            + " f.status, f.received_at FROM fabric_roll f JOIN ref_variant v ON v.variant_id = f.variant_id";

    PageResponse<RollRow> rolls(Long locationId, Long variantId, String status, int page, int size) {
        int s = size(size);
        int p = Math.max(page, 0);
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        Map<String, Object> params = new HashMap<>();
        if (!scope(where, params, "f.location_id", locationId)) {
            return PageResponse.of(List.of(), p, s, 0);
        }
        if (variantId != null) {
            where.append(" AND f.variant_id = :v");
            params.put("v", variantId);
        }
        if (status != null) {
            where.append(" AND f.status = :st");
            params.put("st", status);
        } else {
            where.append(" AND f.status <> 'CLOSED'");
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM fabric_roll f" + where).params(params).query(Long.class).single();
        List<RollRow> rows = jdbc.sql(ROLL_SELECT + where + " ORDER BY f.id LIMIT :lim OFFSET :off")
                .params(params).param("lim", s).param("off", p * s).query(RollRow.class).list();
        return PageResponse.of(rows, p, s, total);
    }

    RollRow roll(String barcode) {
        RollRow r = jdbc.sql(ROLL_SELECT + " WHERE f.roll_barcode = ?").param(barcode).query(RollRow.class).optional()
                .orElseThrow(() -> BusinessException.notFound("INV-404-ROLL", "Roll " + barcode + " was not found."));
        CurrentUser.requireLocation(r.locationId());
        return r;
    }

    PageResponse<LedgerRow> ledger(Long variantId, Long locationId, String sourceDocType, Long sourceDocId, LocalDate from, LocalDate to,
            int page, int size) {
        int s = size(size);
        int p = Math.max(page, 0);
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        Map<String, Object> params = new HashMap<>();
        if (locationId != null) {
            CurrentUser.requireLocation(locationId);
            where.append(" AND (from_location_id = :loc OR to_location_id = :loc)");
            params.put("loc", locationId);
        }
        Collection<Long> scope = CurrentUser.locationFilter();
        if (scope != null) {
            if (scope.isEmpty()) {
                return PageResponse.of(List.of(), p, s, 0);
            }
            where.append(" AND (from_location_id IN (:scope) OR to_location_id IN (:scope))");
            params.put("scope", scope);
        }
        if (variantId != null) {
            where.append(" AND variant_id = :v");
            params.put("v", variantId);
        }
        if (sourceDocType != null) {
            where.append(" AND source_doc_type = :dt");
            params.put("dt", sourceDocType);
        }
        if (sourceDocId != null) {
            where.append(" AND source_doc_id = :di");
            params.put("di", sourceDocId);
        }
        if (from != null) {
            where.append(" AND business_date >= :from");
            params.put("from", from);
        }
        if (to != null) {
            where.append(" AND business_date <= :to");
            params.put("to", to);
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM stock_ledger" + where).params(params).query(Long.class).single();
        List<LedgerRow> rows = jdbc.sql("SELECT id, movement_type, variant_id, roll_id, quantity, stock_uom_code, from_location_id, from_zone,"
                        + " to_location_id, to_zone, unit_cost, total_value, source_service, source_doc_type, source_doc_id, source_doc_number,"
                        + " source_line_id, business_date, posted_at, actor_id FROM stock_ledger" + where
                        + " ORDER BY id DESC LIMIT :lim OFFSET :off")
                .params(params).param("lim", s).param("off", p * s).query(LedgerRow.class).list();
        return PageResponse.of(rows, p, s, total);
    }

    PageResponse<ValuationRow> valuation(Long locationId, int page, int size) {
        int s = size(size);
        int p = Math.max(page, 0);
        StringBuilder where = new StringBuilder(" WHERE b.on_hand_qty > 0");
        Map<String, Object> params = new HashMap<>();
        if (!scope(where, params, "b.location_id", locationId)) {
            return PageResponse.of(List.of(), p, s, 0);
        }
        String from = " FROM stock_balance b JOIN ref_variant v ON v.variant_id = b.variant_id LEFT JOIN item_cost c ON c.variant_id = b.variant_id";
        long total = jdbc.sql("SELECT COUNT(*)" + from + where).params(params).query(Long.class).single();
        List<ValuationRow> rows = jdbc.sql("SELECT b.variant_id, v.sku_code, b.location_id, b.zone, b.on_hand_qty,"
                        + " COALESCE(c.avg_unit_cost, 0) AS avg_unit_cost, ROUND(b.on_hand_qty * COALESCE(c.avg_unit_cost, 0), 2) AS value"
                        + from + where + " ORDER BY b.location_id, v.sku_code, b.zone LIMIT :lim OFFSET :off")
                .params(params).param("lim", s).param("off", p * s).query(ValuationRow.class).list();
        return PageResponse.of(rows, p, s, total);
    }
}
