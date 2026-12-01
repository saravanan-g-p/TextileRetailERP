package com.tre.catalog.product;

import java.math.BigDecimal;

public record ProductRow(long id, String code, String name, String description, long categoryId, String categoryCode,
        Long brandId, long hsnCodeId, String hsnCode, long stockUomId, String stockUom, String trackingType, String sourceType,
        Long sizeScaleId, boolean mrpApplicable, BigDecimal minCutLength, BigDecimal cutIncrement, BigDecimal fabricWidthCm,
        String composition, String status, int version) {

    static final String SELECT = "SELECT p.id, p.code, p.name, p.description, p.category_id, c.code AS category_code, p.brand_id,"
            + " p.hsn_code_id, h.code AS hsn_code, p.stock_uom_id, u.code AS stock_uom, p.tracking_type, p.source_type,"
            + " p.size_scale_id, p.mrp_applicable, p.min_cut_length, p.cut_increment, p.fabric_width_cm, p.composition, p.status,"
            + " p.version FROM product p JOIN category c ON c.id = p.category_id JOIN hsn_code h ON h.id = p.hsn_code_id"
            + " JOIN uom u ON u.id = p.stock_uom_id";
}
