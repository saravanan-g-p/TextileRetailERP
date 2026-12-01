package com.tre.catalog.product;

import static com.tre.catalog.CatalogErrors.requireUpdated;

import com.tre.catalog.config.CatalogProperties;
import com.tre.catalog.event.CatalogEvents;
import com.tre.catalog.product.ProductDtos.AddBarcodeRequest;
import com.tre.catalog.product.ProductDtos.BarcodeRow;
import com.tre.catalog.product.ProductDtos.ConversionRequest;
import com.tre.catalog.product.ProductDtos.ConversionRow;
import com.tre.catalog.product.ProductDtos.NewVariant;
import com.tre.catalog.product.ProductDtos.ProductDetail;
import com.tre.catalog.product.ProductDtos.UpdateVariantRequest;
import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.security.CurrentUser;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Variants (size x colour), their barcodes and per-product unit conversions. */
@Service
public class VariantService {

    private final JdbcClient jdbc;
    private final AuditWriter audit;
    private final CatalogEvents events;
    private final ProductService products;
    private final CatalogProperties props;

    VariantService(JdbcClient jdbc, AuditWriter audit, CatalogEvents events, ProductService products, CatalogProperties props) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.events = events;
        this.products = products;
        this.props = props;
    }

    public VariantView view(long variantId) {
        return jdbc.sql(VariantView.SELECT + " WHERE v.id=?").param(variantId).query(VariantView.class).optional()
                .orElseThrow(() -> BusinessException.notFound("CAT-404-VARIANT", "Item " + variantId + " was not found."));
    }

    /** Active barcode first, then SKU code, so a cashier can type either. */
    public VariantView lookup(String code) {
        String c = code == null ? "" : code.strip();
        Optional<VariantView> byBarcode = jdbc.sql(VariantView.SELECT + " JOIN barcode b ON b.variant_id = v.id WHERE b.barcode=?"
                + " AND b.active").param(c).query(VariantView.class).optional();
        return byBarcode.or(() -> jdbc.sql(VariantView.SELECT + " WHERE v.sku_code=?").param(c.toUpperCase())
                        .query(VariantView.class).optional())
                .orElseThrow(() -> BusinessException.notFound("CAT-404-BARCODE", "No item has barcode or SKU " + c + "."));
    }

    public List<VariantView> batch(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        if (ids.size() > 500) {
            throw BusinessException.badRequest("CAT-400-BATCH", "At most 500 items per request.");
        }
        return jdbc.sql(VariantView.SELECT + " WHERE v.id IN (:ids) ORDER BY v.id").param("ids", ids).query(VariantView.class).list();
    }

    @Transactional
    public ProductDetail create(long productId, List<NewVariant> variants) {
        ProductRow p = products.row(productId);
        if ("DISCONTINUED".equals(p.status())) {
            throw BusinessException.unprocessable("CAT-422-PRODUCT-DISCONTINUED", "A discontinued product cannot get new variants.");
        }
        String user = CurrentUser.id();
        List<String> created = new ArrayList<>();
        for (NewVariant v : variants) {
            String sizeCode = null;
            String colorCode = null;
            if (v.sizeId() != null) {
                if (p.sizeScaleId() == null) {
                    throw BusinessException.unprocessable("CAT-422-NO-SIZE-SCALE", "Product " + p.code() + " has no size scale.");
                }
                sizeCode = jdbc.sql("SELECT code FROM size WHERE id=? AND size_scale_id=?").params(v.sizeId(), p.sizeScaleId())
                        .query(String.class).optional().orElseThrow(() -> BusinessException.unprocessable("CAT-422-SIZE",
                                "Size " + v.sizeId() + " is not in the product's size scale."));
            } else if (p.sizeScaleId() != null) {
                throw BusinessException.unprocessable("CAT-422-SIZE-REQUIRED", "Product " + p.code() + " uses sizes; choose a size.");
            }
            if (v.colorId() != null) {
                colorCode = jdbc.sql("SELECT code FROM color WHERE id=?").param(v.colorId()).query(String.class).optional()
                        .orElseThrow(() -> BusinessException.unprocessable("CAT-422-COLOR", "Colour " + v.colorId() + " does not exist."));
            }
            if (p.mrpApplicable() && v.mrp() == null) {
                throw BusinessException.unprocessable("CAT-422-MRP-REQUIRED", "MRP is required for " + p.code() + " (BR-PRC-02).");
            }
            String sku = v.skuCode() != null ? v.skuCode()
                    : (p.code() + (sizeCode == null ? "" : "-" + sizeCode) + (colorCode == null ? "" : "-" + colorCode)).toUpperCase();
            if (sku.length() > 40) {
                throw BusinessException.unprocessable("CAT-422-SKU-LENGTH", "Generated SKU " + sku + " is too long; give a SKU code.");
            }
            var keys = new GeneratedKeyHolder();
            jdbc.sql("INSERT INTO variant (product_id, sku_code, size_id, color_id, mrp, created_by, updated_by) VALUES (?,?,?,?,?,?,?)")
                    .params(productId, sku, v.sizeId(), v.colorId(), v.mrp(), user, user).update(keys);
            long variantId = keys.getKey().longValue();
            jdbc.sql("INSERT INTO barcode (variant_id, barcode, barcode_type, is_primary, created_by) VALUES (?,?,'EAN13',TRUE,?)")
                    .params(variantId, Ean13.internal(props.internalBarcodePrefix(), variantId), user).update();
            events.variantChanged(view(variantId), products.barcodes(variantId));
            created.add(sku);
        }
        audit.record("VARIANTS_CREATED", "product", productId, null, null, null, Map.of("skus", created));
        return products.detail(productId);
    }

    @Transactional
    public VariantView update(long variantId, UpdateVariantRequest r) {
        VariantView current = view(variantId);
        if (current.mrpApplicable() && r.mrp() == null) {
            throw BusinessException.unprocessable("CAT-422-MRP-REQUIRED", "MRP is required for this item (BR-PRC-02).");
        }
        if (r.mrp() != null && (current.mrp() == null || r.mrp().compareTo(current.mrp()) < 0)) {
            // Lowering MRP below a current selling price would break BR-PRC-02 at the till.
            Integer above = jdbc.sql("SELECT COUNT(*) FROM price_list_item WHERE variant_id=? AND selling_price > ?"
                            + " AND (effective_to IS NULL OR effective_to > UTC_TIMESTAMP(6))")
                    .params(variantId, r.mrp()).query(Integer.class).single();
            if (above > 0) {
                throw BusinessException.unprocessable("CAT-422-MRP-BELOW-PRICE",
                        "A current or future selling price is above the new MRP. Lower the price first.");
            }
        }
        int rows = jdbc.sql("UPDATE variant SET mrp=?, status=?, updated_by=?, version=version+1 WHERE id=? AND version=?")
                .params(r.mrp(), r.status(), CurrentUser.id(), variantId, r.version()).update();
        requireUpdated(rows, "Item " + current.skuCode());
        Map<String, Object> changes = new HashMap<>();
        changes.put("mrpFrom", current.mrp());
        changes.put("mrpTo", r.mrp());
        changes.put("status", r.status());
        audit.record("VARIANT_UPDATED", "variant", variantId, null, null, null, changes);
        VariantView v = view(variantId);
        events.variantChanged(v, products.barcodes(variantId));
        return v;
    }

    public List<BarcodeRow> barcodes(long variantId) {
        view(variantId);
        return jdbc.sql("SELECT id, variant_id, barcode, barcode_type, is_primary, vendor_id, active FROM barcode WHERE variant_id=?"
                + " ORDER BY is_primary DESC, id").param(variantId).query(BarcodeRow.class).list();
    }

    @Transactional
    public List<BarcodeRow> addBarcode(long variantId, AddBarcodeRequest r) {
        view(variantId);
        String code = r.barcode().strip();
        if ("EAN13".equals(r.barcodeType()) && !Ean13.isValid(code)) {
            throw BusinessException.unprocessable("CAT-422-EAN13", "EAN-13 check digit is wrong. Re-scan or re-type the barcode.");
        }
        if ("VENDOR".equals(r.barcodeType()) && r.vendorId() == null) {
            throw BusinessException.unprocessable("CAT-422-VENDOR-ID", "A vendor barcode needs the vendor.");
        }
        jdbc.sql("INSERT INTO barcode (variant_id, barcode, barcode_type, is_primary, vendor_id, created_by) VALUES (?,?,?,FALSE,?,?)")
                .params(variantId, code, r.barcodeType(), r.vendorId(), CurrentUser.id()).update();
        audit.record("BARCODE_ADDED", "variant", variantId, null, null, null, Map.of("barcode", code, "type", r.barcodeType()));
        events.variantChanged(view(variantId), products.barcodes(variantId));
        return barcodes(variantId);
    }

    @Transactional
    public List<BarcodeRow> deactivateBarcode(long barcodeId) {
        BarcodeRow b = jdbc.sql("SELECT id, variant_id, barcode, barcode_type, is_primary, vendor_id, active FROM barcode WHERE id=?")
                .param(barcodeId).query(BarcodeRow.class).optional()
                .orElseThrow(() -> BusinessException.notFound("CAT-404-BARCODE", "Barcode " + barcodeId + " was not found."));
        if (b.isPrimary()) {
            throw BusinessException.unprocessable("CAT-422-PRIMARY-BARCODE", "The primary barcode stays; it is printed on labels.");
        }
        jdbc.sql("UPDATE barcode SET active=FALSE WHERE id=?").param(barcodeId).update();
        audit.record("BARCODE_DEACTIVATED", "variant", b.variantId(), null, null, null, Map.of("barcode", b.barcode()));
        events.variantChanged(view(b.variantId()), products.barcodes(b.variantId()));
        return barcodes(b.variantId());
    }

    public List<ConversionRow> conversions(long productId) {
        products.row(productId);
        return jdbc.sql("SELECT x.id, x.product_id, f.code AS from_uom, t.code AS to_uom, x.factor, x.usage_type, x.active"
                        + " FROM uom_conversion x JOIN uom f ON f.id = x.from_uom_id JOIN uom t ON t.id = x.to_uom_id"
                        + " WHERE x.product_id=? ORDER BY f.code").param(productId).query(ConversionRow.class).list();
    }

    /** 1 fromUom = factor x stock unit. A conversion into the stock unit only, so every quantity has one base. */
    @Transactional
    public List<ConversionRow> upsertConversion(long productId, ConversionRequest r) {
        ProductRow p = products.row(productId);
        if (r.fromUomId() == p.stockUomId()) {
            throw BusinessException.unprocessable("CAT-422-CONVERSION-SAME", "A unit cannot convert into itself.");
        }
        jdbc.sql("INSERT INTO uom_conversion (product_id, from_uom_id, to_uom_id, factor, usage_type, created_by) VALUES (?,?,?,?,?,?)"
                        + " ON DUPLICATE KEY UPDATE factor=VALUES(factor), usage_type=VALUES(usage_type), active=TRUE, version=version+1")
                .params(productId, r.fromUomId(), p.stockUomId(), r.factor(), r.usageType() == null ? "BOTH" : r.usageType(),
                        CurrentUser.id())
                .update();
        audit.record("UOM_CONVERSION_SET", "product", productId, null, null, null,
                Map.of("fromUomId", r.fromUomId(), "factor", r.factor()));
        return conversions(productId);
    }

    @Transactional
    public int republishAll() {
        List<VariantView> all = jdbc.sql(VariantView.SELECT).query(VariantView.class).list();
        all.forEach(v -> events.variantChanged(v, products.barcodes(v.variantId())));
        return all.size();
    }
}
