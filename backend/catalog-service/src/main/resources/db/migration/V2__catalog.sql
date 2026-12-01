-- =====================================================================
-- catalog-service  ·  schema tre_catalog  ·  V2__catalog.sql
-- Units, categories, HSN and GST rules, sizes/colors, products, variants,
-- barcodes, product-specific UOM conversions, price lists.
-- =====================================================================

CREATE TABLE uom (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    code             VARCHAR(10)      NOT NULL COMMENT 'PCS, MTR, SET, DOZ, BDL',
    name             VARCHAR(60)      NOT NULL,
    decimal_places   TINYINT UNSIGNED NOT NULL COMMENT 'PCS 0, MTR 3 stored (cuts are validated by product increment)',
    gst_uqc          VARCHAR(10)      NOT NULL COMMENT 'GST unit quantity code, e.g. PCS, MTR',
    active           BOOLEAN          NOT NULL DEFAULT TRUE,
    PRIMARY KEY (id),
    CONSTRAINT uk_uom_code UNIQUE (code),
    CONSTRAINT ck_uom_decimals CHECK (decimal_places BETWEEN 0 AND 3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE hsn_code (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    code             VARCHAR(8)       NOT NULL,
    description      VARCHAR(300)     NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_hsn_code UNIQUE (code),
    CONSTRAINT ck_hsn_code_format CHECK (REGEXP_LIKE(code, '^[0-9]{4}([0-9]{2}){0,2}$'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Effective-dated GST rates with optional per-unit value slabs (BR-TAX-03/04).
-- A rule applies when invoice date is within [effective_from, effective_to]
-- and (value_basis = 'NONE' or the per-unit taxable value is within
-- [slab_min, slab_max]). Overlap checks are done in the service layer.
CREATE TABLE tax_rule (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    hsn_code_id      BIGINT UNSIGNED  NOT NULL,
    effective_from   DATE             NOT NULL,
    effective_to     DATE             NULL,
    value_basis      VARCHAR(25)      NOT NULL DEFAULT 'NONE',
    slab_min         DECIMAL(18,2)    NOT NULL DEFAULT 0.00 COMMENT 'Inclusive lower bound of per-unit taxable value',
    slab_max         DECIMAL(18,2)    NULL COMMENT 'Inclusive upper bound; NULL = no limit',
    gst_rate         DECIMAL(5,2)     NOT NULL COMMENT 'Total GST %; split CGST/SGST 50:50 intra-state, IGST inter-state',
    cess_rate        DECIMAL(5,2)     NOT NULL DEFAULT 0.00,
    notification_ref VARCHAR(120)     NULL COMMENT 'Government notification the rate comes from',
    verified_by      VARCHAR(120)     NULL COMMENT 'CA / tax reviewer who confirmed the rule',
    created_at       DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by       VARCHAR(64)      NOT NULL,
    updated_at       DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    updated_by       VARCHAR(64)      NOT NULL,
    version          INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_tax_rule UNIQUE (hsn_code_id, effective_from, slab_min),
    CONSTRAINT fk_tax_rule_hsn FOREIGN KEY (hsn_code_id) REFERENCES hsn_code (id),
    CONSTRAINT ck_tax_rule_basis CHECK (value_basis IN ('NONE','PER_UNIT_TAXABLE_VALUE')),
    CONSTRAINT ck_tax_rule_rate CHECK (gst_rate >= 0 AND gst_rate <= 100 AND cess_rate >= 0),
    CONSTRAINT ck_tax_rule_slab CHECK (slab_min >= 0 AND (slab_max IS NULL OR slab_max >= slab_min)),
    CONSTRAINT ck_tax_rule_slab_basis CHECK (value_basis <> 'NONE' OR (slab_min = 0 AND slab_max IS NULL)),
    CONSTRAINT ck_tax_rule_dates CHECK (effective_to IS NULL OR effective_to >= effective_from)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='No GST rate is hard-coded anywhere; this table is the only source';

CREATE TABLE category (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    parent_id        BIGINT UNSIGNED  NULL,
    code             VARCHAR(30)      NOT NULL,
    name             VARCHAR(100)     NOT NULL,
    level_no         TINYINT UNSIGNED NOT NULL,
    path             VARCHAR(500)     NOT NULL COMMENT 'Materialized path of codes: GARMENTS/MEN/SHIRTS',
    product_class    VARCHAR(20)      NOT NULL COMMENT 'Drives default rules',
    default_hsn_id   BIGINT UNSIGNED  NULL,
    qc_required      BOOLEAN          NOT NULL DEFAULT FALSE COMMENT 'BR-PUR-06',
    active           BOOLEAN          NOT NULL DEFAULT TRUE,
    created_at       DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by       VARCHAR(64)      NOT NULL,
    updated_at       DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    updated_by       VARCHAR(64)      NOT NULL,
    version          INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_category_code UNIQUE (code),
    CONSTRAINT uk_category_path UNIQUE (path),
    CONSTRAINT fk_category_parent FOREIGN KEY (parent_id) REFERENCES category (id),
    CONSTRAINT fk_category_hsn FOREIGN KEY (default_hsn_id) REFERENCES hsn_code (id),
    CONSTRAINT ck_category_class CHECK (product_class IN ('READYMADE','SAREE','FABRIC','OTHER','RAW_MATERIAL')),
    CONSTRAINT ck_category_level CHECK (level_no BETWEEN 1 AND 6)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE brand (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    code             VARCHAR(30)      NOT NULL,
    name             VARCHAR(100)     NOT NULL,
    own_brand        BOOLEAN          NOT NULL DEFAULT FALSE,
    active           BOOLEAN          NOT NULL DEFAULT TRUE,
    PRIMARY KEY (id),
    CONSTRAINT uk_brand_code UNIQUE (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE size_scale (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    code             VARCHAR(30)      NOT NULL COMMENT 'e.g. MEN-SHIRT-ALPHA, MEN-TROUSER-WAIST',
    name             VARCHAR(100)     NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_size_scale_code UNIQUE (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE size (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    size_scale_id    BIGINT UNSIGNED  NOT NULL,
    code             VARCHAR(10)      NOT NULL COMMENT 'S, M, L, XL, 32, 34, FREE',
    sort_order       SMALLINT UNSIGNED NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_size UNIQUE (size_scale_id, code),
    CONSTRAINT fk_size_scale FOREIGN KEY (size_scale_id) REFERENCES size_scale (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE color (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    code             VARCHAR(20)      NOT NULL,
    name             VARCHAR(60)      NOT NULL,
    hex_value        CHAR(7)          NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_color_code UNIQUE (code),
    CONSTRAINT ck_color_hex CHECK (hex_value IS NULL OR REGEXP_LIKE(hex_value, '^#[0-9A-Fa-f]{6}$'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Product = style. Variants carry size/color/barcode/MRP.
CREATE TABLE product (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    code             VARCHAR(30)      NOT NULL,
    name             VARCHAR(150)     NOT NULL,
    description      VARCHAR(1000)    NULL,
    category_id      BIGINT UNSIGNED  NOT NULL,
    brand_id         BIGINT UNSIGNED  NULL,
    hsn_code_id      BIGINT UNSIGNED  NOT NULL,
    stock_uom_id     BIGINT UNSIGNED  NOT NULL COMMENT 'All balances are kept in this unit',
    tracking_type    VARCHAR(10)      NOT NULL COMMENT 'PIECE or ROLL (meter fabric with roll-level stock)',
    source_type      VARCHAR(12)      NOT NULL,
    size_scale_id    BIGINT UNSIGNED  NULL,
    mrp_applicable   BOOLEAN          NOT NULL DEFAULT TRUE COMMENT 'BR-PRC-02 selling price <= MRP',
    min_cut_length   DECIMAL(10,3)    NULL COMMENT 'BR-FAB-02, meters',
    cut_increment    DECIMAL(10,3)    NULL COMMENT 'BR-FAB-03, meters',
    fabric_width_cm  DECIMAL(6,1)     NULL,
    composition      VARCHAR(200)     NULL COMMENT 'e.g. 100% cotton',
    status           VARCHAR(12)      NOT NULL DEFAULT 'DRAFT',
    created_at       DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by       VARCHAR(64)      NOT NULL,
    updated_at       DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    updated_by       VARCHAR(64)      NOT NULL,
    version          INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_product_code UNIQUE (code),
    CONSTRAINT fk_product_category FOREIGN KEY (category_id) REFERENCES category (id),
    CONSTRAINT fk_product_brand FOREIGN KEY (brand_id) REFERENCES brand (id),
    CONSTRAINT fk_product_hsn FOREIGN KEY (hsn_code_id) REFERENCES hsn_code (id),
    CONSTRAINT fk_product_uom FOREIGN KEY (stock_uom_id) REFERENCES uom (id),
    CONSTRAINT fk_product_size_scale FOREIGN KEY (size_scale_id) REFERENCES size_scale (id),
    CONSTRAINT ck_product_tracking CHECK (tracking_type IN ('PIECE','ROLL')),
    CONSTRAINT ck_product_source CHECK (source_type IN ('PURCHASED','MANUFACTURED','BOTH')),
    CONSTRAINT ck_product_status CHECK (status IN ('DRAFT','ACTIVE','DISCONTINUED')),
    CONSTRAINT ck_product_roll_settings CHECK (tracking_type <> 'ROLL'
        OR (min_cut_length IS NOT NULL AND cut_increment IS NOT NULL AND min_cut_length > 0 AND cut_increment > 0)),
    INDEX ix_product_category (category_id, status),
    FULLTEXT INDEX ft_product_name (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE variant (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    product_id       BIGINT UNSIGNED  NOT NULL,
    sku_code         VARCHAR(40)      NOT NULL COMMENT 'e.g. SHRT-1001-M-BLU',
    size_id          BIGINT UNSIGNED  NULL,
    color_id         BIGINT UNSIGNED  NULL,
    variant_key      VARCHAR(41)      GENERATED ALWAYS AS (CONCAT(IFNULL(size_id, 0), '-', IFNULL(color_id, 0))) STORED,
    mrp              DECIMAL(18,2)    NULL COMMENT 'Tax-inclusive MRP per stock unit',
    status           VARCHAR(12)      NOT NULL DEFAULT 'ACTIVE',
    created_at       DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by       VARCHAR(64)      NOT NULL,
    updated_at       DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    updated_by       VARCHAR(64)      NOT NULL,
    version          INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_variant_sku UNIQUE (sku_code),
    CONSTRAINT uk_variant_product_size_color UNIQUE (product_id, variant_key),
    CONSTRAINT fk_variant_product FOREIGN KEY (product_id) REFERENCES product (id),
    CONSTRAINT fk_variant_size FOREIGN KEY (size_id) REFERENCES size (id),
    CONSTRAINT fk_variant_color FOREIGN KEY (color_id) REFERENCES color (id),
    CONSTRAINT ck_variant_status CHECK (status IN ('ACTIVE','BLOCKED','DISCONTINUED')),
    CONSTRAINT ck_variant_mrp CHECK (mrp IS NULL OR mrp > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE barcode (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    variant_id       BIGINT UNSIGNED  NOT NULL,
    barcode          VARCHAR(48)      NOT NULL,
    barcode_type     VARCHAR(10)      NOT NULL,
    is_primary       BOOLEAN          NOT NULL DEFAULT FALSE,
    primary_variant  BIGINT UNSIGNED  GENERATED ALWAYS AS (IF(is_primary, variant_id, NULL)) STORED,
    vendor_id        BIGINT UNSIGNED  NULL COMMENT 'purchase-service vendor id for vendor barcodes',
    active           BOOLEAN          NOT NULL DEFAULT TRUE,
    created_at       DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by       VARCHAR(64)      NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_barcode_value UNIQUE (barcode),
    CONSTRAINT uk_barcode_one_primary UNIQUE (primary_variant),
    CONSTRAINT fk_barcode_variant FOREIGN KEY (variant_id) REFERENCES variant (id),
    CONSTRAINT ck_barcode_type CHECK (barcode_type IN ('EAN13','CODE128','VENDOR','INTERNAL')),
    CONSTRAINT ck_barcode_ean13 CHECK (barcode_type <> 'EAN13' OR REGEXP_LIKE(barcode, '^[0-9]{13}$')),
    INDEX ix_barcode_variant (variant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Variant barcodes. Fabric roll barcodes live in inventory-service (fabric_roll)';

-- Explicit, product-specific conversions to the stock UOM (no global assumptions).
CREATE TABLE uom_conversion (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    product_id       BIGINT UNSIGNED  NOT NULL,
    from_uom_id      BIGINT UNSIGNED  NOT NULL,
    to_uom_id        BIGINT UNSIGNED  NOT NULL COMMENT 'Must equal product.stock_uom_id (checked in service)',
    factor           DECIMAL(18,6)    NOT NULL COMMENT '1 from_uom = factor x to_uom',
    usage_type       VARCHAR(10)      NOT NULL DEFAULT 'BOTH',
    active           BOOLEAN          NOT NULL DEFAULT TRUE,
    created_at       DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by       VARCHAR(64)      NOT NULL,
    version          INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_uom_conversion UNIQUE (product_id, from_uom_id),
    CONSTRAINT fk_uom_conversion_product FOREIGN KEY (product_id) REFERENCES product (id),
    CONSTRAINT fk_uom_conversion_from FOREIGN KEY (from_uom_id) REFERENCES uom (id),
    CONSTRAINT fk_uom_conversion_to FOREIGN KEY (to_uom_id) REFERENCES uom (id),
    CONSTRAINT ck_uom_conversion_factor CHECK (factor > 0),
    CONSTRAINT ck_uom_conversion_distinct CHECK (from_uom_id <> to_uom_id),
    CONSTRAINT ck_uom_conversion_usage CHECK (usage_type IN ('PURCHASE','SALE','BOTH'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE price_list (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    code             VARCHAR(20)      NOT NULL,
    name             VARCHAR(100)     NOT NULL,
    currency         CHAR(3)          NOT NULL DEFAULT 'INR',
    tax_inclusive    BOOLEAN          NOT NULL DEFAULT TRUE COMMENT 'BR-TAX-05',
    status           VARCHAR(10)      NOT NULL DEFAULT 'ACTIVE',
    PRIMARY KEY (id),
    CONSTRAINT uk_price_list_code UNIQUE (code),
    CONSTRAINT ck_price_list_status CHECK (status IN ('ACTIVE','INACTIVE'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Effective-dated prices. location_id = 0 is the org-wide price; a branch id
-- is an override (BR-PRC-01). The effective price is the row with the greatest
-- effective_from <= now, preferring the branch row over the org row.
CREATE TABLE price_list_item (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    price_list_id    BIGINT UNSIGNED  NOT NULL,
    variant_id       BIGINT UNSIGNED  NOT NULL,
    location_id      BIGINT UNSIGNED  NOT NULL DEFAULT 0,
    selling_price    DECIMAL(18,2)    NOT NULL COMMENT 'Per stock unit, tax-inclusive when price list is',
    remnant_price    DECIMAL(18,2)    NULL COMMENT 'Fabric remnant price per meter, BR-FAB-04',
    effective_from   DATETIME(6)      NOT NULL,
    effective_to     DATETIME(6)      NULL,
    change_reason    VARCHAR(200)     NULL,
    approved_by      VARCHAR(64)      NULL,
    created_at       DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by       VARCHAR(64)      NOT NULL,
    version          INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_price_list_item UNIQUE (price_list_id, variant_id, location_id, effective_from),
    CONSTRAINT fk_price_list_item_list FOREIGN KEY (price_list_id) REFERENCES price_list (id),
    CONSTRAINT fk_price_list_item_variant FOREIGN KEY (variant_id) REFERENCES variant (id),
    CONSTRAINT ck_price_list_item_price CHECK (selling_price > 0 AND (remnant_price IS NULL OR remnant_price > 0)),
    CONSTRAINT ck_price_list_item_dates CHECK (effective_to IS NULL OR effective_to > effective_from),
    INDEX ix_price_list_item_lookup (variant_id, location_id, effective_from)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Selling price <= variant.mrp is checked in the service (cross-row rule)';
