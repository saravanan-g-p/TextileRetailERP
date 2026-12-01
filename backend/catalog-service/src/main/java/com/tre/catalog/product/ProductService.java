package com.tre.catalog.product;

import static com.tre.catalog.CatalogErrors.requireUpdated;
import static com.tre.catalog.CatalogErrors.trim;

import com.tre.catalog.event.CatalogEvents;
import com.tre.catalog.product.ProductDtos.ChangeProductStatusRequest;
import com.tre.catalog.product.ProductDtos.CreateProductRequest;
import com.tre.catalog.product.ProductDtos.ProductDetail;
import com.tre.catalog.product.ProductDtos.UpdateProductRequest;
import com.tre.catalog.tax.TaxRuleService;
import com.tre.commons.api.PageResponse;
import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.time.BusinessClock;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Products (styles). Fabric sold by the meter is tracked per roll (tracking ROLL, stock unit MTR, minimum cut and
 * increment, BR-FAB-02/03); everything else is tracked per piece in a whole-number unit.
 */
@Service
public class ProductService {

    private final JdbcClient jdbc;
    private final AuditWriter audit;
    private final CatalogEvents events;
    private final TaxRuleService tax;
    private final BusinessClock clock;

    ProductService(JdbcClient jdbc, AuditWriter audit, CatalogEvents events, TaxRuleService tax, BusinessClock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.events = events;
        this.tax = tax;
        this.clock = clock;
    }

    public PageResponse<ProductRow> search(String q, Long categoryId, String status, int page, int size) {
        int s = Math.min(Math.max(size, 1), 200);
        int p = Math.max(page, 0);
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        Map<String, Object> params = new HashMap<>();
        if (q != null && !q.isBlank()) {
            where.append(" AND (p.code LIKE :prefix OR p.name LIKE :contains OR EXISTS (SELECT 1 FROM variant v WHERE"
                    + " v.product_id = p.id AND v.sku_code LIKE :prefix) OR EXISTS (SELECT 1 FROM barcode b JOIN variant v"
                    + " ON v.id = b.variant_id WHERE v.product_id = p.id AND b.barcode = :exact))");
            String esc = q.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            params.put("prefix", esc + "%");
            params.put("contains", "%" + esc + "%");
            params.put("exact", q.strip());
        }
        if (categoryId != null) {
            where.append(" AND (p.category_id = :cat OR c.path LIKE CONCAT((SELECT path FROM category WHERE id = :cat), '/%'))");
            params.put("cat", categoryId);
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND p.status = :status");
            params.put("status", status);
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM product p JOIN category c ON c.id = p.category_id" + where).params(params)
                .query(Long.class).single();
        params.put("limit", s);
        params.put("offset", p * s);
        List<ProductRow> rows = jdbc.sql(ProductRow.SELECT + where + " ORDER BY p.code LIMIT :limit OFFSET :offset").params(params)
                .query(ProductRow.class).list();
        return PageResponse.of(rows, p, s, total);
    }

    public ProductRow row(long id) {
        return jdbc.sql(ProductRow.SELECT + " WHERE p.id=?").param(id).query(ProductRow.class).optional()
                .orElseThrow(() -> BusinessException.notFound("CAT-404-PRODUCT", "Product " + id + " was not found."));
    }

    public ProductDetail detail(long id) {
        return new ProductDetail(row(id), jdbc.sql(VariantView.SELECT + " WHERE v.product_id=? ORDER BY v.id").param(id)
                .query(VariantView.class).list());
    }

    @Transactional
    public ProductDetail create(CreateProductRequest r) {
        Map<String, Object> category = category(r.categoryId());
        Long hsnId = r.hsnCodeId() != null ? r.hsnCodeId() : (Long) toLong(category.get("default_hsn_id"));
        if (hsnId == null) {
            throw BusinessException.unprocessable("CAT-422-HSN-REQUIRED", "Choose an HSN code; the category has no default.");
        }
        tax.hsn(hsnId);
        Map<String, Object> uom = uom(r.stockUomId());
        validateTracking(r.trackingType(), (String) uom.get("code"), ((Number) uom.get("decimal_places")).intValue(),
                r.minCutLength(), r.cutIncrement(), r.sizeScaleId(), (String) category.get("product_class"));
        if (r.sizeScaleId() != null) {
            requireExists("size_scale", r.sizeScaleId(), "CAT-404-SIZE-SCALE");
        }
        if (r.brandId() != null) {
            requireExists("brand", r.brandId(), "CAT-404-BRAND");
        }
        String user = CurrentUser.id();
        var keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO product (code, name, description, category_id, brand_id, hsn_code_id, stock_uom_id, tracking_type,"
                        + " source_type, size_scale_id, mrp_applicable, min_cut_length, cut_increment, fabric_width_cm, composition,"
                        + " created_by, updated_by) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
                .params(r.code(), r.name().strip(), trim(r.description()), r.categoryId(), r.brandId(), hsnId, r.stockUomId(),
                        r.trackingType(), r.sourceType(), r.sizeScaleId(), r.mrpApplicable() == null || r.mrpApplicable(),
                        r.minCutLength(), r.cutIncrement(), r.fabricWidthCm(), trim(r.composition()), user, user)
                .update(keys);
        long id = keys.getKey().longValue();
        audit.record("PRODUCT_CREATED", "product", id, null, null, null, Map.of("code", r.code(), "tracking", r.trackingType()));
        return detail(id);
    }

    @Transactional
    public ProductDetail update(long id, UpdateProductRequest r) {
        ProductRow current = row(id);
        Map<String, Object> category = category(r.categoryId());
        tax.hsn(r.hsnCodeId());
        validateTracking(current.trackingType(), current.stockUom(), uomDecimals(current.stockUomId()), r.minCutLength(),
                r.cutIncrement(), current.sizeScaleId(), (String) category.get("product_class"));
        if (r.brandId() != null) {
            requireExists("brand", r.brandId(), "CAT-404-BRAND");
        }
        if ("ACTIVE".equals(current.status()) && current.hsnCodeId() != r.hsnCodeId()) {
            tax.requireRuleSetOn(tax.hsn(r.hsnCodeId()).code(), clock.businessDate());
        }
        int rows = jdbc.sql("UPDATE product SET name=?, description=?, category_id=?, brand_id=?, hsn_code_id=?, mrp_applicable=?,"
                        + " min_cut_length=?, cut_increment=?, fabric_width_cm=?, composition=?, updated_by=?, version=version+1"
                        + " WHERE id=? AND version=?")
                .params(r.name().strip(), trim(r.description()), r.categoryId(), r.brandId(), r.hsnCodeId(), r.mrpApplicable(),
                        r.minCutLength(), r.cutIncrement(), r.fabricWidthCm(), trim(r.composition()), CurrentUser.id(), id, r.version())
                .update();
        requireUpdated(rows, "Product " + current.code());
        Map<String, Object> changes = new HashMap<>();
        changes.put("name", r.name());
        if (current.hsnCodeId() != r.hsnCodeId()) {
            changes.put("hsnFrom", current.hsnCode());
            changes.put("hsnTo", tax.hsn(r.hsnCodeId()).code());
        }
        audit.record("PRODUCT_UPDATED", "product", id, null, null, null, changes);
        publishVariants(id);
        return detail(id);
    }

    @Transactional
    public ProductDetail changeStatus(long id, ChangeProductStatusRequest r) {
        ProductRow current = row(id);
        if (r.status().equals(current.status())) {
            throw BusinessException.unprocessable("CAT-422-STATUS-UNCHANGED", "The product is already " + current.status() + ".");
        }
        if ("ACTIVE".equals(r.status())) {
            Integer variants = jdbc.sql("SELECT COUNT(*) FROM variant WHERE product_id=? AND status='ACTIVE'").param(id)
                    .query(Integer.class).single();
            if (variants == 0) {
                throw BusinessException.unprocessable("CAT-422-NO-VARIANTS", "Add at least one active variant before activating.");
            }
            tax.requireRuleSetOn(current.hsnCode(), clock.businessDate());
        }
        int rows = jdbc.sql("UPDATE product SET status=?, updated_by=?, version=version+1 WHERE id=? AND version=?")
                .params(r.status(), CurrentUser.id(), id, r.version()).update();
        requireUpdated(rows, "Product " + current.code());
        audit.record("PRODUCT_STATUS_CHANGED", "product", id, null, null, null, Map.of("from", current.status(), "to", r.status()));
        publishVariants(id);
        return detail(id);
    }

    void publishVariants(long productId) {
        jdbc.sql(VariantView.SELECT + " WHERE v.product_id=?").param(productId).query(VariantView.class).list()
                .forEach(v -> events.variantChanged(v, barcodes(v.variantId())));
    }

    List<String> barcodes(long variantId) {
        return jdbc.sql("SELECT barcode FROM barcode WHERE variant_id=? AND active ORDER BY is_primary DESC, id").param(variantId)
                .query(String.class).list();
    }

    static void validateTracking(String tracking, String uomCode, int uomDecimals, BigDecimal minCut, BigDecimal increment,
            Long sizeScaleId, String productClass) {
        if ("ROLL".equals(tracking)) {
            if (!"MTR".equals(uomCode)) {
                throw BusinessException.unprocessable("CAT-422-ROLL-UOM", "Roll-tracked fabric must be stocked in meters (MTR).");
            }
            if (minCut == null || increment == null) {
                throw BusinessException.unprocessable("CAT-422-ROLL-SETTINGS", "Roll-tracked fabric needs a minimum cut and a cut increment.");
            }
            if (minCut.remainder(increment).signum() != 0) {
                throw BusinessException.unprocessable("CAT-422-ROLL-SETTINGS", "The minimum cut must be a multiple of the cut increment.");
            }
            if (sizeScaleId != null) {
                throw BusinessException.unprocessable("CAT-422-ROLL-SIZE", "Fabric sold by the meter has no size scale.");
            }
            if (!"FABRIC".equals(productClass) && !"RAW_MATERIAL".equals(productClass)) {
                throw BusinessException.unprocessable("CAT-422-ROLL-CLASS", "Roll tracking is only for FABRIC or RAW_MATERIAL categories.");
            }
        } else {
            if (uomDecimals != 0) {
                throw BusinessException.unprocessable("CAT-422-PIECE-UOM", "Piece-tracked items need a whole-number unit such as PCS.");
            }
            if (minCut != null || increment != null) {
                throw BusinessException.unprocessable("CAT-422-PIECE-CUT", "Cut settings apply only to roll-tracked fabric.");
            }
        }
    }

    private Map<String, Object> category(long id) {
        Map<String, Object> c = jdbc.sql("SELECT id, product_class, default_hsn_id, active FROM category WHERE id=?").param(id)
                .query().listOfRows().stream().findFirst()
                .orElseThrow(() -> BusinessException.unprocessable("CAT-422-CATEGORY", "Category " + id + " does not exist."));
        if (!Boolean.TRUE.equals(c.get("active")) && !Integer.valueOf(1).equals(c.get("active"))) {
            throw BusinessException.unprocessable("CAT-422-CATEGORY-INACTIVE", "Category " + id + " is inactive.");
        }
        return c;
    }

    private Map<String, Object> uom(long id) {
        return jdbc.sql("SELECT code, decimal_places FROM uom WHERE id=? AND active").param(id).query().listOfRows().stream()
                .findFirst().orElseThrow(() -> BusinessException.unprocessable("CAT-422-UOM", "Unit " + id + " does not exist."));
    }

    private int uomDecimals(long id) {
        return ((Number) uom(id).get("decimal_places")).intValue();
    }

    private void requireExists(String table, long id, String code) {
        Integer n = jdbc.sql("SELECT COUNT(*) FROM " + table + " WHERE id=?").param(id).query(Integer.class).single();
        if (n == 0) {
            throw BusinessException.unprocessable(code, table.replace('_', ' ') + " " + id + " does not exist.");
        }
    }

    private static Object toLong(Object o) {
        return o == null ? null : ((Number) o).longValue();
    }
}
