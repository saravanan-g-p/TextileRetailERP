package com.tre.inventory.variant;

/** Row of the local {@code ref_variant} copy of catalog variants. */
public record VariantRef(long variantId, long productId, String skuCode, String stockUomCode, int uomDecimals, String trackingType,
        String categoryCode, boolean active) {

    static final String COLUMNS = "variant_id, product_id, sku_code, stock_uom_code, uom_decimals, tracking_type, category_code, active";

    public boolean rollTracked() {
        return "ROLL".equals(trackingType);
    }
}
