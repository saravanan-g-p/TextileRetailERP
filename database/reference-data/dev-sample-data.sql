-- =====================================================================
-- DEV / DEMO SAMPLE DATA ONLY. NEVER RUN IN PRODUCTION.
-- Run after all Flyway migrations, as a MySQL admin user (it touches
-- several schemas, which services themselves never do).
--
-- GSTIN / PAN values are FORMAT-VALID FAKES. GST rates below are
-- placeholders marked 'DEMO - VERIFY'; they are NOT tax advice and must
-- be replaced with rates confirmed by your CA (BR-TAX-03).
-- =====================================================================

-- ---------------------------------------------------- tre_organization
USE tre_organization;

INSERT INTO organization (id, code, legal_name, trade_name, pan, address_line1, city, state_code, pincode, created_by, updated_by)
VALUES (1, 'TRE', 'Demo Textiles Private Limited', 'Demo Silks & Readymades', 'AAACD1234F',
        '12 Main Bazaar Road', 'Coimbatore', '33', '641001', 'seed', 'seed');

INSERT INTO gst_registration (id, organization_id, gstin, state_code, legal_name, effective_from, created_by, updated_by)
VALUES (1, 1, '33AAACD1234F1Z5', '33', 'Demo Textiles Private Limited', '2020-04-01', 'seed', 'seed');

INSERT INTO location (id, organization_id, code, name, location_type, stock_holding, gst_registration_id, state_code,
                      address_line1, city, pincode, created_by, updated_by) VALUES
 (1, 1, 'HO',   'Head Office',               'HEAD_OFFICE',         FALSE, 1, '33', '12 Main Bazaar Road', 'Coimbatore', '641001', 'seed', 'seed'),
 (2, 1, 'CW01', 'Central Warehouse',         'CENTRAL_WAREHOUSE',   TRUE,  1, '33', 'SIDCO Industrial Estate', 'Coimbatore', '641021', 'seed', 'seed'),
 (3, 1, 'CMU1', 'Central Manufacturing Unit','MANUFACTURING_UNIT',  TRUE,  1, '33', 'Avinashi Road', 'Tiruppur', '641603', 'seed', 'seed'),
 (4, 1, 'B01',  'RS Puram Showroom',         'BRANCH',              TRUE,  1, '33', 'DB Road, RS Puram', 'Coimbatore', '641002', 'seed', 'seed'),
 (5, 1, 'B02',  'Gandhipuram Showroom',      'BRANCH',              TRUE,  1, '33', 'Cross Cut Road', 'Coimbatore', '641012', 'seed', 'seed');
INSERT INTO location (id, organization_id, code, name, location_type, stock_holding, created_by, updated_by) VALUES
 (90, 1, 'TRN',  'Goods In Transit',  'VIRTUAL_IN_TRANSIT',  TRUE, 'seed', 'seed'),
 (91, 1, 'DSC',  'Transfer Discrepancy', 'VIRTUAL_DISCREPANCY', TRUE, 'seed', 'seed');

INSERT INTO financial_year (id, organization_id, fy_code, label, start_date, end_date, created_by)
VALUES (1, 1, '2627', '2026-27', '2026-04-01', '2027-03-31', 'seed');

INSERT INTO transfer_route (from_location_id, to_location_id, requires_ho_approval, expected_transit_days, created_by) VALUES
 (2, 4, FALSE, 1, 'seed'), (2, 5, FALSE, 1, 'seed'), (4, 2, FALSE, 1, 'seed'), (5, 2, FALSE, 1, 'seed'),
 (3, 2, FALSE, 2, 'seed'), (4, 5, TRUE, 1, 'seed'), (5, 4, TRUE, 1, 'seed');

INSERT INTO approval_rule (document_type, rule_code, min_amount, max_amount, approver_role_code, step_no, effective_from, business_rule_id, created_by) VALUES
 ('PURCHASE_ORDER', 'PO_BAND_1', 0,        50000,  'HO_PURCHASE_EXEC',    1, '2026-04-01', 'BR-APR-01', 'seed'),
 ('PURCHASE_ORDER', 'PO_BAND_2', 50000,    500000, 'HO_PURCHASE_MANAGER', 1, '2026-04-01', 'BR-APR-01', 'seed'),
 ('PURCHASE_ORDER', 'PO_BAND_3', 500000,   NULL,   'DIRECTOR',            1, '2026-04-01', 'BR-APR-01', 'seed');

-- --------------------------------------------------------- tre_catalog
USE tre_catalog;

INSERT INTO hsn_code (id, code, description) VALUES
 (1, '5208', 'Woven fabrics of cotton (demo)'),
 (2, '6205', 'Men''s or boys'' shirts, not knitted (demo)'),
 (3, '5007', 'Woven fabrics of silk, incl. silk sarees (demo)');

-- DEMO rates only. Apparel shows the value-slab mechanism; thresholds and
-- rates MUST be confirmed against current GST notifications.
INSERT INTO tax_rule (hsn_code_id, effective_from, value_basis, slab_min, slab_max, gst_rate, notification_ref, created_by, updated_by) VALUES
 (1, '2026-04-01', 'NONE', 0, NULL, 5.00, 'DEMO - VERIFY', 'seed', 'seed'),
 (2, '2026-04-01', 'PER_UNIT_TAXABLE_VALUE', 0.00, 2500.00, 5.00, 'DEMO - VERIFY', 'seed', 'seed'),
 (2, '2026-04-01', 'PER_UNIT_TAXABLE_VALUE', 2500.01, NULL, 18.00, 'DEMO - VERIFY', 'seed', 'seed'),
 (3, '2026-04-01', 'NONE', 0, NULL, 5.00, 'DEMO - VERIFY', 'seed', 'seed');

INSERT INTO category (id, parent_id, code, name, level_no, path, product_class, default_hsn_id, qc_required, created_by, updated_by) VALUES
 (1, NULL, 'GARMENTS', 'Readymade Garments', 1, 'GARMENTS', 'READYMADE', NULL, TRUE, 'seed', 'seed'),
 (2, 1, 'MEN-SHIRTS', 'Men''s Shirts', 2, 'GARMENTS/MEN-SHIRTS', 'READYMADE', 2, TRUE, 'seed', 'seed'),
 (3, NULL, 'FABRICS', 'Plain Fabrics', 1, 'FABRICS', 'FABRIC', 1, FALSE, 'seed', 'seed'),
 (4, NULL, 'SAREES', 'Sarees', 1, 'SAREES', 'SAREE', 3, TRUE, 'seed', 'seed');

INSERT INTO brand (id, code, name, own_brand) VALUES (1, 'OWN', 'House Brand', TRUE), (2, 'VND-A', 'Vendor Brand A', FALSE);
INSERT INTO size_scale (id, code, name) VALUES (1, 'MEN-SHIRT-ALPHA', 'Men''s shirt S to XXL');
INSERT INTO size (id, size_scale_id, code, sort_order) VALUES (1,1,'S',1),(2,1,'M',2),(3,1,'L',3),(4,1,'XL',4),(5,1,'XXL',5);
INSERT INTO color (id, code, name, hex_value) VALUES (1,'BLU','Blue','#1F4E9A'),(2,'WHT','White','#FFFFFF'),(3,'MRN','Maroon','#800000');

-- uom ids from V3__reference_uom.sql: PCS=1, MTR=2, BDL=5
INSERT INTO product (id, code, name, category_id, brand_id, hsn_code_id, stock_uom_id, tracking_type, source_type, size_scale_id,
                     mrp_applicable, status, created_by, updated_by) VALUES
 (1, 'SHRT-1001', 'Cotton Formal Shirt', 2, 2, 2, 1, 'PIECE', 'BOTH', 1, TRUE, 'ACTIVE', 'seed', 'seed'),
 (3, 'SAR-3001', 'Kanchipuram Silk Saree', 4, 2, 3, 1, 'PIECE', 'PURCHASED', NULL, TRUE, 'ACTIVE', 'seed', 'seed');
INSERT INTO product (id, code, name, category_id, hsn_code_id, stock_uom_id, tracking_type, source_type, mrp_applicable,
                     min_cut_length, cut_increment, fabric_width_cm, composition, status, created_by, updated_by) VALUES
 (2, 'FAB-2001', 'Plain Cotton Shirting 58in', 3, 1, 2, 'ROLL', 'PURCHASED', FALSE, 0.500, 0.050, 147.0, '100% cotton', 'ACTIVE', 'seed', 'seed');

INSERT INTO variant (id, product_id, sku_code, size_id, color_id, mrp, created_by, updated_by) VALUES
 (1, 1, 'SHRT-1001-M-BLU', 2, 1, 1499.00, 'seed', 'seed'),
 (2, 1, 'SHRT-1001-L-BLU', 3, 1, 1499.00, 'seed', 'seed'),
 (3, 1, 'SHRT-1001-M-WHT', 2, 2, 1499.00, 'seed', 'seed'),
 (4, 2, 'FAB-2001-WHT', NULL, 2, NULL, 'seed', 'seed'),
 (5, 3, 'SAR-3001-MRN', NULL, 3, 18500.00, 'seed', 'seed');

INSERT INTO barcode (variant_id, barcode, barcode_type, is_primary, created_by) VALUES
 (1, '8900000000017', 'EAN13', TRUE, 'seed'), (2, '8900000000024', 'EAN13', TRUE, 'seed'),
 (3, '8900000000031', 'EAN13', TRUE, 'seed'), (4, '8900000000048', 'EAN13', TRUE, 'seed'),
 (5, '8900000000055', 'EAN13', TRUE, 'seed'), (1, 'VA-88231-M-BL', 'VENDOR', FALSE, 'seed');

-- Shirts bought in bundles of 10
INSERT INTO uom_conversion (product_id, from_uom_id, to_uom_id, factor, usage_type, created_by) VALUES (1, 5, 1, 10, 'PURCHASE', 'seed');

-- RETAIL (id 1) is created by catalog-service migration V4; create it only on a schema migrated without V4.
INSERT IGNORE INTO price_list (id, code, name, tax_inclusive) VALUES (1, 'RETAIL', 'Retail price list', TRUE);
INSERT INTO price_list_item (price_list_id, variant_id, location_id, selling_price, remnant_price, effective_from, created_by) VALUES
 (1, 1, 0, 1299.00, NULL, '2026-04-01 00:00:00', 'seed'),
 (1, 2, 0, 1299.00, NULL, '2026-04-01 00:00:00', 'seed'),
 (1, 3, 0, 1299.00, NULL, '2026-04-01 00:00:00', 'seed'),
 (1, 4, 0, 240.00,  150.00, '2026-04-01 00:00:00', 'seed'),
 (1, 5, 0, 18500.00, NULL, '2026-04-01 00:00:00', 'seed'),
 (1, 1, 4, 1249.00, NULL, '2026-11-01 00:00:00', 'seed');  -- branch B01 override

-- ------------------------------------------------------- tre_inventory
USE tre_inventory;
INSERT INTO ref_location (location_id, code, name, location_type, state_code, gstin, stock_holding, active)
SELECT id, code, name, location_type, state_code,
       (SELECT gstin FROM tre_organization.gst_registration g WHERE g.id = l.gst_registration_id), stock_holding, status = 'ACTIVE'
FROM tre_organization.location l;
INSERT INTO ref_variant (variant_id, product_id, sku_code, stock_uom_code, uom_decimals, tracking_type, category_code, active)
SELECT v.id, v.product_id, v.sku_code, u.code, u.decimal_places, p.tracking_type, c.code, TRUE
FROM tre_catalog.variant v JOIN tre_catalog.product p ON p.id = v.product_id
JOIN tre_catalog.uom u ON u.id = p.stock_uom_id JOIN tre_catalog.category c ON c.id = p.category_id;

-- ---------------------------------------------- tre_purchase / tre_sales
USE tre_purchase;
INSERT INTO ref_location SELECT * FROM tre_inventory.ref_location;
INSERT INTO vendor (id, code, legal_name, gst_treatment, gstin, pan, state_code, address_line1, city, pincode, credit_days, created_by, updated_by)
VALUES (1, 'V0001', 'Demo Shirt Makers LLP', 'REGISTERED', '33AAKFD5678K1Z2', 'AAKFD5678K', '33', 'Industrial Area', 'Tiruppur', '641604', 45, 'seed', 'seed'),
       (2, 'V0002', 'Demo Mills Fabrics Pvt Ltd', 'REGISTERED', '27AABCD9012M1Z9', 'AABCD9012M', '27', 'Bhiwandi', 'Thane', '421302', 30, 'seed', 'seed');
INSERT INTO vendor_item (vendor_id, variant_id, vendor_item_code, purchase_uom_code, last_unit_price, created_by, updated_by)
VALUES (1, 1, 'VA-88231-M-BL', 'BDL', 6200.0000, 'seed', 'seed'), (2, 4, 'DM-SH58-WH', 'MTR', 120.0000, 'seed', 'seed');

USE tre_sales;
INSERT INTO ref_location SELECT * FROM tre_inventory.ref_location;
INSERT INTO pos_terminal (id, code, location_id, name) VALUES (1, 'B01T01', 4, 'Counter 1'), (2, 'B01T02', 4, 'Counter 2'), (3, 'B02T01', 5, 'Counter 1');
