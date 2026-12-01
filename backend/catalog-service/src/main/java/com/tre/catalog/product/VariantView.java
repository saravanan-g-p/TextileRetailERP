package com.tre.catalog.product;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;

/** Everything a till, GRN screen or label printer needs about one sellable item. */
public record VariantView(long variantId, String skuCode, long productId, String productCode, String productName,
        String categoryCode, String productClass, boolean qcRequired, String hsnCode, String stockUom, int uomDecimals,
        String trackingType, BigDecimal minCutLength, BigDecimal cutIncrement, BigDecimal mrp, boolean mrpApplicable,
        String sizeCode, String colorCode, String colorName, String variantStatus, String productStatus, String primaryBarcode,
        int version) {

    public static final String SELECT = "SELECT v.id AS variant_id, v.sku_code, v.product_id, p.code AS product_code,"
            + " p.name AS product_name, c.code AS category_code, c.product_class, c.qc_required, h.code AS hsn_code,"
            + " u.code AS stock_uom, u.decimal_places AS uom_decimals, p.tracking_type, p.min_cut_length, p.cut_increment, v.mrp,"
            + " p.mrp_applicable, s.code AS size_code, co.code AS color_code, co.name AS color_name, v.status AS variant_status,"
            + " p.status AS product_status, (SELECT b.barcode FROM barcode b WHERE b.primary_variant = v.id) AS primary_barcode,"
            + " v.version FROM variant v JOIN product p ON p.id = v.product_id JOIN category c ON c.id = p.category_id"
            + " JOIN hsn_code h ON h.id = p.hsn_code_id JOIN uom u ON u.id = p.stock_uom_id"
            + " LEFT JOIN size s ON s.id = v.size_id LEFT JOIN color co ON co.id = v.color_id";

    /** Sellable and purchasable only when both the product and the variant are active. */
    @JsonProperty("active")
    public boolean active() {
        return "ACTIVE".equals(variantStatus) && "ACTIVE".equals(productStatus);
    }
}
