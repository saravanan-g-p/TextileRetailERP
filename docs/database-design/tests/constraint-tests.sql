-- =====================================================================
-- Database constraint tests (Phase 3).
-- Run AFTER all migrations and database/reference-data/dev-sample-data.sql,
-- on a DEV server only:   mysql -u root -p < constraint-tests.sql
-- Prints one row per test with PASS/FAIL, then a summary.
-- These test the database's own guarantees; application-level rules are
-- covered by the service tests in Phase 4/5.
-- =====================================================================

DROP DATABASE IF EXISTS tre_dbtest;
CREATE DATABASE tre_dbtest;
USE tre_dbtest;
CREATE TABLE result (id INT AUTO_INCREMENT PRIMARY KEY, test VARCHAR(120), outcome VARCHAR(4), detail VARCHAR(300));

DELIMITER $$
-- Runs one statement and expects it to FAIL.
CREATE PROCEDURE expect_error(IN p_test VARCHAR(120), IN p_sql TEXT)
BEGIN
    DECLARE v_msg TEXT DEFAULT NULL;
    DECLARE CONTINUE HANDLER FOR SQLEXCEPTION
        BEGIN GET DIAGNOSTICS CONDITION 1 v_msg = MESSAGE_TEXT; END;
    SET @s = p_sql;
    PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;
    INSERT INTO result (test, outcome, detail)
    VALUES (p_test, IF(v_msg IS NULL, 'FAIL', 'PASS'), IFNULL(LEFT(v_msg, 300), 'statement unexpectedly succeeded'));
END$$
-- Runs one statement and expects it to SUCCEED.
CREATE PROCEDURE expect_ok(IN p_test VARCHAR(120), IN p_sql TEXT)
BEGIN
    DECLARE v_msg TEXT DEFAULT NULL;
    DECLARE CONTINUE HANDLER FOR SQLEXCEPTION
        BEGIN GET DIAGNOSTICS CONDITION 1 v_msg = MESSAGE_TEXT; END;
    SET @s = p_sql;
    PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;
    INSERT INTO result (test, outcome, detail)
    VALUES (p_test, IF(v_msg IS NULL, 'PASS', 'FAIL'), IFNULL(LEFT(v_msg, 300), 'ok'));
END$$
CREATE PROCEDURE expect_true(IN p_test VARCHAR(120), IN p_cond BOOLEAN, IN p_detail VARCHAR(300))
BEGIN
    INSERT INTO result (test, outcome, detail) VALUES (p_test, IF(p_cond, 'PASS', 'FAIL'), p_detail);
END$$
DELIMITER ;

-- ------------------------------------------------------------------ inventory
-- Scenario: receive a 100 m fabric roll at CW01 (location 2), transfer the
-- roll to branch B01 (4) via in-transit (90), sell a 2.5 m cut at B01.
CALL expect_ok('INV-01 GRN roll created', "INSERT INTO tre_inventory.fabric_roll
  (id, roll_barcode, variant_id, source_type, source_doc_id, location_id, zone, original_length, remaining_length, unit_cost, received_at)
  VALUES (1, 'RG000000001', 4, 'GRN', 1, 2, 'SALEABLE', 100.000, 100.000, 120.0000, NOW(6))");
CALL expect_ok('INV-02 GRN ledger row', "INSERT INTO tre_inventory.stock_ledger
  (id, movement_type, variant_id, roll_id, quantity, stock_uom_code, txn_uom_code, txn_qty, conversion_factor, to_location_id, to_zone,
   unit_cost, total_value, source_service, source_doc_type, source_doc_id, source_doc_number, source_line_id, source_line_seq,
   business_date, actor_type, actor_id)
  VALUES (1, 'GRN_RECEIPT', 4, 1, 100.000, 'MTR', 'MTR', 100.000, 1, 2, 'SALEABLE', 120.0000, 12000.00,
   'purchase-service', 'GRN', 1, 'CW01/2627/000001', 1, 1, '2026-11-20', 'SERVICE', 'purchase-service')");
CALL expect_ok('INV-03 balance projection CW01', "INSERT INTO tre_inventory.stock_balance (variant_id, location_id, zone, on_hand_qty, last_ledger_id)
  VALUES (4, 2, 'SALEABLE', 100.000, 1)");
CALL expect_error('INV-04 duplicate GRN posting rejected (idempotency)', "INSERT INTO tre_inventory.stock_ledger
  (movement_type, variant_id, roll_id, quantity, stock_uom_code, txn_uom_code, txn_qty, conversion_factor, to_location_id, to_zone,
   unit_cost, total_value, source_service, source_doc_type, source_doc_id, source_doc_number, source_line_id, source_line_seq,
   business_date, actor_type, actor_id)
  VALUES ('GRN_RECEIPT', 4, 1, 100.000, 'MTR', 'MTR', 100.000, 1, 2, 'SALEABLE', 120.0000, 12000.00,
   'purchase-service', 'GRN', 1, 'CW01/2627/000001', 1, 1, '2026-11-20', 'SERVICE', 'purchase-service')");
CALL expect_error('INV-05 ledger UPDATE blocked', "UPDATE tre_inventory.stock_ledger SET quantity = 90 WHERE id = 1");
CALL expect_error('INV-06 ledger DELETE blocked', "DELETE FROM tre_inventory.stock_ledger WHERE id = 1");
CALL expect_error('INV-07 ledger needs a side', "INSERT INTO tre_inventory.stock_ledger
  (movement_type, variant_id, quantity, stock_uom_code, txn_uom_code, txn_qty, conversion_factor, unit_cost, total_value,
   source_service, source_doc_type, source_doc_id, source_doc_number, source_line_id, business_date, actor_type, actor_id)
  VALUES ('ADJUSTMENT_IN', 4, 1, 'MTR', 'MTR', 1, 1, 0, 0, 'x', 'ADJ', 9, 'A', 9, '2026-11-20', 'USER', 'u')");
CALL expect_error('INV-08 negative quantity rejected', "INSERT INTO tre_inventory.stock_ledger
  (movement_type, variant_id, quantity, stock_uom_code, txn_uom_code, txn_qty, conversion_factor, to_location_id, to_zone, unit_cost, total_value,
   source_service, source_doc_type, source_doc_id, source_doc_number, source_line_id, business_date, actor_type, actor_id)
  VALUES ('ADJUSTMENT_IN', 4, -1, 'MTR', 'MTR', 1, 1, 2, 'SALEABLE', 0, 0, 'x', 'ADJ', 9, 'A', 10, '2026-11-20', 'USER', 'u')");

-- Dispatch roll to in-transit: CW01 balance 0, in-transit 100, NOT available at B01
CALL expect_ok('INV-09 dispatch ledger to in-transit', "INSERT INTO tre_inventory.stock_ledger
  (id, movement_type, variant_id, roll_id, quantity, stock_uom_code, txn_uom_code, txn_qty, conversion_factor, from_location_id, from_zone,
   to_location_id, to_zone, unit_cost, total_value, source_service, source_doc_type, source_doc_id, source_doc_number, source_line_id,
   business_date, actor_type, actor_id)
  VALUES (2, 'TRANSFER_DISPATCH', 4, 1, 100.000, 'MTR', 'MTR', 100.000, 1, 2, 'SALEABLE', 90, 'SALEABLE', 120.0000, 12000.00,
   'inventory-service', 'TRANSFER_DISPATCH', 1, 'CW01/2627/T00001', 1, '2026-11-21', 'USER', 'cw.keeper')");
UPDATE tre_inventory.stock_balance SET on_hand_qty = 0, last_ledger_id = 2 WHERE variant_id = 4 AND location_id = 2 AND zone = 'SALEABLE';
INSERT INTO tre_inventory.stock_balance (variant_id, location_id, zone, on_hand_qty, last_ledger_id) VALUES (4, 90, 'SALEABLE', 100.000, 2);
UPDATE tre_inventory.fabric_roll SET location_id = 90 WHERE id = 1;
CALL expect_true('INV-10 nothing available at B01 while in transit',
  (SELECT COUNT(*) FROM tre_inventory.stock_balance WHERE variant_id = 4 AND location_id = 4) = 0, 'B01 has no balance row yet');

-- Receive at B01
INSERT INTO tre_inventory.stock_ledger
  (id, movement_type, variant_id, roll_id, quantity, stock_uom_code, txn_uom_code, txn_qty, conversion_factor, from_location_id, from_zone,
   to_location_id, to_zone, unit_cost, total_value, source_service, source_doc_type, source_doc_id, source_doc_number, source_line_id,
   business_date, actor_type, actor_id)
  VALUES (3, 'TRANSFER_RECEIPT', 4, 1, 100.000, 'MTR', 'MTR', 100.000, 1, 90, 'SALEABLE', 4, 'SALEABLE', 120.0000, 12000.00,
   'inventory-service', 'TRANSFER_RECEIPT', 1, 'B01/2627/R00001', 1, '2026-11-22', 'USER', 'b01.manager');
UPDATE tre_inventory.stock_balance SET on_hand_qty = 0, last_ledger_id = 3 WHERE variant_id = 4 AND location_id = 90;
INSERT INTO tre_inventory.stock_balance (variant_id, location_id, zone, on_hand_qty, last_ledger_id) VALUES (4, 4, 'SALEABLE', 100.000, 3);
UPDATE tre_inventory.fabric_roll SET location_id = 4 WHERE id = 1;

-- POS reserves 2.5 m of the roll
CALL expect_ok('INV-11 reservation 2.5 m', "INSERT INTO tre_inventory.stock_reservation
  (id, source_service, source_ref_type, source_ref_id, variant_id, location_id, roll_id, quantity, expires_at, created_by)
  VALUES (1, 'sales-service', 'POS_BILL_LINE', 'line-uuid-1', 4, 4, 1, 2.500, NOW(6) + INTERVAL 20 MINUTE, 'cashier1')");
CALL expect_error('INV-12 same bill line cannot reserve twice', "INSERT INTO tre_inventory.stock_reservation
  (source_service, source_ref_type, source_ref_id, variant_id, location_id, roll_id, quantity, expires_at, created_by)
  VALUES ('sales-service', 'POS_BILL_LINE', 'line-uuid-1', 4, 4, 1, 2.500, NOW(6) + INTERVAL 20 MINUTE, 'cashier1')");
UPDATE tre_inventory.stock_balance SET reserved_qty = 2.500 WHERE variant_id = 4 AND location_id = 4 AND zone = 'SALEABLE';
UPDATE tre_inventory.fabric_roll SET reserved_length = 2.500 WHERE id = 1;
CALL expect_error('INV-13 cannot reserve more than on hand (oversell)',
  "UPDATE tre_inventory.stock_balance SET reserved_qty = 100.500 WHERE variant_id = 4 AND location_id = 4 AND zone = 'SALEABLE'");
CALL expect_error('INV-14 roll cannot reserve beyond remaining length',
  "UPDATE tre_inventory.fabric_roll SET reserved_length = 100.001 WHERE id = 1");

-- Sale posts: issue 2.5 m
INSERT INTO tre_inventory.stock_ledger
  (id, movement_type, variant_id, roll_id, quantity, stock_uom_code, txn_uom_code, txn_qty, conversion_factor, from_location_id, from_zone,
   unit_cost, total_value, source_service, source_doc_type, source_doc_id, source_doc_number, source_line_id,
   business_date, actor_type, actor_id)
  VALUES (4, 'SALE_ISSUE', 4, 1, 2.500, 'MTR', 'MTR', 2.500, 1, 4, 'SALEABLE', 120.0000, 300.00,
   'sales-service', 'SALES_INVOICE', 1, 'B01/2627/000001', 1, '2026-11-23', 'SERVICE', 'sales-service');
UPDATE tre_inventory.stock_reservation SET status = 'CONSUMED', consumed_ledger_id = 4 WHERE id = 1;
UPDATE tre_inventory.stock_balance SET on_hand_qty = 97.500, reserved_qty = 0, last_ledger_id = 4 WHERE variant_id = 4 AND location_id = 4 AND zone = 'SALEABLE';
UPDATE tre_inventory.fabric_roll SET remaining_length = 97.500, reserved_length = 0 WHERE id = 1;
CALL expect_true('INV-15 roll retains 97.5 m after 2.5 m cut',
  (SELECT remaining_length FROM tre_inventory.fabric_roll WHERE id = 1) = 97.500, 'remaining_length = 97.500');
CALL expect_true('INV-16 ledger proves the balance at B01',
  (SELECT SUM(CASE WHEN to_location_id = 4 AND to_zone = 'SALEABLE' THEN quantity ELSE 0 END)
        - SUM(CASE WHEN from_location_id = 4 AND from_zone = 'SALEABLE' THEN quantity ELSE 0 END)
     FROM tre_inventory.stock_ledger WHERE variant_id = 4)
  = (SELECT on_hand_qty FROM tre_inventory.stock_balance WHERE variant_id = 4 AND location_id = 4 AND zone = 'SALEABLE'),
  'sum(ledger in - out) = stock_balance.on_hand_qty');
CALL expect_true('INV-17 available = on hand - reserved (generated)',
  (SELECT available_qty FROM tre_inventory.stock_balance WHERE variant_id = 4 AND location_id = 4 AND zone = 'SALEABLE') = 97.500, '97.500');
CALL expect_error('INV-18 balance cannot go negative',
  "UPDATE tre_inventory.stock_balance SET on_hand_qty = -0.001 WHERE variant_id = 4 AND location_id = 4 AND zone = 'SALEABLE'");
CALL expect_error('INV-19 consumed reservation must reference ledger',
  "INSERT INTO tre_inventory.stock_reservation (source_service, source_ref_type, source_ref_id, variant_id, location_id, quantity, status, expires_at, created_by)
   VALUES ('sales-service','POS_BILL_LINE','line-uuid-2',4,4,1,'CONSUMED',NOW(6),'c')");
CALL expect_ok('INV-20 reversal row allowed once', "INSERT INTO tre_inventory.stock_ledger
  (movement_type, variant_id, roll_id, quantity, stock_uom_code, txn_uom_code, txn_qty, conversion_factor, to_location_id, to_zone,
   unit_cost, total_value, source_service, source_doc_type, source_doc_id, source_doc_number, source_line_id,
   reversal_of_ledger_id, business_date, actor_type, actor_id)
  VALUES ('REVERSAL', 4, 1, 2.500, 'MTR', 'MTR', 2.500, 1, 4, 'SALEABLE', 120.0000, 300.00,
   'sales-service', 'REVERSAL', 4, 'B01/2627/V00001', 4, 4, '2026-11-23', 'SERVICE', 'sales-service')");
CALL expect_error('INV-21 second reversal of same row rejected', "INSERT INTO tre_inventory.stock_ledger
  (movement_type, variant_id, roll_id, quantity, stock_uom_code, txn_uom_code, txn_qty, conversion_factor, to_location_id, to_zone,
   unit_cost, total_value, source_service, source_doc_type, source_doc_id, source_doc_number, source_line_id, source_line_seq,
   reversal_of_ledger_id, business_date, actor_type, actor_id)
  VALUES ('REVERSAL', 4, 1, 2.500, 'MTR', 'MTR', 2.500, 1, 4, 'SALEABLE', 120.0000, 300.00,
   'sales-service', 'REVERSAL', 4, 'B01/2627/V00002', 4, 1, 4, '2026-11-23', 'SERVICE', 'sales-service')");
CALL expect_error('INV-22 transfer discrepancy self-approval blocked', "INSERT INTO tre_inventory.transfer_discrepancy
  (transfer_receipt_line_id, discrepancy_type, quantity, value_at_cost, status, resolution_reason_code, recorded_by, resolved_by)
  VALUES (1, 'SHORT', 1, 10, 'WRITTEN_OFF', 'TRANSIT_LOSS', 'b01.manager', 'b01.manager')");
CALL expect_error('INV-23 roll barcode prefix enforced', "INSERT INTO tre_inventory.fabric_roll
  (roll_barcode, variant_id, source_type, source_doc_id, location_id, zone, original_length, remaining_length, unit_cost, received_at)
  VALUES ('XX1', 4, 'GRN', 1, 2, 'SALEABLE', 10, 10, 1, NOW(6))");

-- ------------------------------------------------------------------ catalog
CALL expect_error('CAT-01 duplicate barcode rejected',
  "INSERT INTO tre_catalog.barcode (variant_id, barcode, barcode_type, created_by) VALUES (2, '8900000000017', 'EAN13', 't')");
CALL expect_error('CAT-02 second primary barcode for a variant rejected',
  "INSERT INTO tre_catalog.barcode (variant_id, barcode, barcode_type, is_primary, created_by) VALUES (1, '8900000000999', 'EAN13', TRUE, 't')");
CALL expect_error('CAT-03 duplicate size/color variant rejected',
  "INSERT INTO tre_catalog.variant (product_id, sku_code, size_id, color_id, created_by, updated_by) VALUES (1, 'DUP-SKU', 2, 1, 't', 't')");
CALL expect_error('CAT-04 duplicate no-size/no-color variant rejected',
  "INSERT INTO tre_catalog.variant (product_id, sku_code, size_id, color_id, created_by, updated_by) VALUES (3, 'DUP-SAREE', NULL, 3, 't', 't')");
CALL expect_error('CAT-05 roll product needs cut settings',
  "INSERT INTO tre_catalog.product (code, name, category_id, hsn_code_id, stock_uom_id, tracking_type, source_type, created_by, updated_by)
   VALUES ('FAB-X', 'x', 3, 1, 2, 'ROLL', 'PURCHASED', 't', 't')");
CALL expect_error('CAT-06 slab rule must declare value basis',
  "INSERT INTO tre_catalog.tax_rule (hsn_code_id, effective_from, value_basis, slab_min, slab_max, gst_rate, created_by, updated_by)
   VALUES (1, '2027-04-01', 'NONE', 1000, 2000, 12, 't', 't')");
CALL expect_error('CAT-07 zero conversion factor rejected',
  "INSERT INTO tre_catalog.uom_conversion (product_id, from_uom_id, to_uom_id, factor, created_by) VALUES (1, 4, 1, 0, 't')");

-- ------------------------------------------------------------------ purchase
CALL expect_error('PUR-01 vendor GSTIN state must match vendor state',
  "INSERT INTO tre_purchase.vendor (code, legal_name, gst_treatment, gstin, state_code, address_line1, city, pincode, created_by, updated_by)
   VALUES ('V9', 'x', 'REGISTERED', '33AAKFD5678K1Z2', '29', 'a', 'c', '560001', 't', 't')");
CALL expect_ok('PUR-02 PO created', "INSERT INTO tre_purchase.purchase_order (id, po_number, fy_code, vendor_id, ordering_location_id, ship_to_location_id,
   po_date, supply_type, place_of_supply_state, payment_terms_days, created_by, updated_by)
   VALUES (1, 'HO/2627/P00001', '2627', 1, 1, 2, '2026-11-15', 'INTRA_STATE', '33', 45, 'po.exec', 'po.exec')");
CALL expect_error('PUR-03 PO self-approval blocked', "UPDATE tre_purchase.purchase_order SET status = 'APPROVED', approved_by = 'po.exec' WHERE id = 1");
CALL expect_error('PUR-04 IGST on intra-state PO rejected', "UPDATE tre_purchase.purchase_order SET igst_total = 10 WHERE id = 1");
CALL expect_ok('PUR-05 PO line 10 bundles = 100 pcs, 0% tolerance', "INSERT INTO tre_purchase.purchase_order_line
   (id, purchase_order_id, line_no, variant_id, hsn_code, txn_uom_code, txn_qty, conversion_factor, stock_uom_code, stock_qty, unit_price,
    taxable_value, gst_rate, line_total, created_by, updated_by)
   VALUES (1, 1, 1, 1, '6205', 'BDL', 10, 10, 'PCS', 100, 6200, 62000, 5, 65100, 'po.exec', 'po.exec')");
CALL expect_error('PUR-06 over-receipt beyond tolerance without approval rejected',
  "UPDATE tre_purchase.purchase_order_line SET received_stock_qty = 101 WHERE id = 1");
CALL expect_ok('PUR-07 over-receipt with approved extra qty accepted',
  "UPDATE tre_purchase.purchase_order_line SET over_receipt_approved_qty = 1, received_stock_qty = 101 WHERE id = 1");
CALL expect_ok('PUR-08 purchase invoice', "INSERT INTO tre_purchase.purchase_invoice (internal_number, fy_code, vendor_id, vendor_invoice_no, vendor_invoice_date,
   billing_location_id, supply_type, place_of_supply_state, taxable_total, cgst_total, sgst_total, grand_total, due_date, created_by, updated_by)
   VALUES ('HO/2627/I00001', '2627', 1, 'DSM/778', '2026-11-16', 1, 'INTRA_STATE', '33', 62000, 1550, 1550, 65100, '2026-12-31', 'ap', 'ap')");
CALL expect_error('PUR-09 same vendor bill entered twice rejected', "INSERT INTO tre_purchase.purchase_invoice (internal_number, fy_code, vendor_id, vendor_invoice_no, vendor_invoice_date,
   billing_location_id, supply_type, place_of_supply_state, taxable_total, grand_total, due_date, created_by, updated_by)
   VALUES ('HO/2627/I00002', '2627', 1, 'DSM/778', '2026-11-16', 1, 'INTRA_STATE', '33', 62000, 65100, '2026-12-31', 'ap', 'ap')");
CALL expect_error('PUR-10 invoice cannot post while match pending', "UPDATE tre_purchase.purchase_invoice SET status = 'POSTED' WHERE internal_number = 'HO/2627/I00001'");
CALL expect_error('PUR-11 GRN roll barcode prefix enforced', "INSERT INTO tre_purchase.goods_receipt_roll (goods_receipt_line_id, roll_seq, roll_barcode, labelled_length, measured_length)
   VALUES (1, 1, 'ZZ1', 100, 98.6)");
CALL expect_error('PUR-12 document series longer than 16 chars rejected', "INSERT INTO tre_purchase.document_series (doc_type, location_id, fy_code, prefix, number_width, created_by, updated_by)
   VALUES ('GRN', 2, '2627', 'CW01/2627/GRN/', 6, 't', 't')");

-- ------------------------------------------------------------------ sales
CALL expect_ok('SAL-01 open shift', "INSERT INTO tre_sales.shift (id, shift_number, terminal_id, location_id, cashier_user_id, business_date, opened_at, opening_float)
   VALUES (1, 'B01T01-20261123-1', 1, 4, 'cashier1', '2026-11-23', NOW(6), 2000)");
CALL expect_error('SAL-02 second open shift on same terminal rejected', "INSERT INTO tre_sales.shift (shift_number, terminal_id, location_id, cashier_user_id, business_date, opened_at, opening_float)
   VALUES ('B01T01-20261123-2', 1, 4, 'cashier2', '2026-11-23', NOW(6), 2000)");
CALL expect_ok('SAL-03 draft bill', "INSERT INTO tre_sales.bill (id, bill_uuid, terminal_id, shift_id, location_id, cashier_user_id, price_list_id)
   VALUES (1, '11111111-1111-1111-1111-111111111111', 1, 1, 4, 'cashier1', 1)");
CALL expect_error('SAL-04 price above MRP rejected', "INSERT INTO tre_sales.bill_line (bill_id, line_no, line_uuid, variant_id, scanned_code, quantity, uom_code, unit_mrp, unit_price, catalog_snapshot)
   VALUES (1, 1, 'l1', 1, '8900000000017', 1, 'PCS', 1499, 1599, JSON_OBJECT())");
CALL expect_ok('SAL-05 fabric line 2.5 m', "INSERT INTO tre_sales.bill_line (id, bill_id, line_no, line_uuid, variant_id, scanned_code, roll_id, quantity, uom_code, unit_price, reservation_id, catalog_snapshot)
   VALUES (1, 1, 1, 'line-uuid-1', 4, 'RG000000001', 1, 2.500, 'MTR', 240, 1, JSON_OBJECT('taxRuleId', 1))");
CALL expect_error('SAL-06 invoice number over 16 chars rejected', "INSERT INTO tre_sales.sales_invoice (invoice_number, fy_code, location_id, seller_gstin, seller_state_code, terminal_id, shift_id, bill_id,
   invoice_date, invoiced_at, invoice_type, place_of_supply_state, supply_type, gross_amount, taxable_total, cgst_total, sgst_total, net_total, cashier_user_id)
   VALUES ('B01/2627/0000000001', '2627', 4, '33AAACD1234F1Z5', '33', 1, 1, 1, '2026-11-23', NOW(6), 'B2C', '33', 'INTRA_STATE', 600, 571.43, 14.29, 14.28, 600, 'cashier1')");
CALL expect_error('SAL-07 invoice totals must add up', "INSERT INTO tre_sales.sales_invoice (invoice_number, fy_code, location_id, seller_gstin, seller_state_code, terminal_id, shift_id, bill_id,
   invoice_date, invoiced_at, invoice_type, place_of_supply_state, supply_type, gross_amount, taxable_total, cgst_total, sgst_total, net_total, cashier_user_id)
   VALUES ('B01/2627/000001', '2627', 4, '33AAACD1234F1Z5', '33', 1, 1, 1, '2026-11-23', NOW(6), 'B2C', '33', 'INTRA_STATE', 600, 571.43, 14.29, 14.28, 601, 'cashier1')");
CALL expect_error('SAL-08 B2B invoice needs customer GSTIN', "INSERT INTO tre_sales.sales_invoice (invoice_number, fy_code, location_id, seller_gstin, seller_state_code, terminal_id, shift_id, bill_id,
   invoice_date, invoiced_at, invoice_type, place_of_supply_state, supply_type, gross_amount, taxable_total, cgst_total, sgst_total, net_total, cashier_user_id)
   VALUES ('B01/2627/000001', '2627', 4, '33AAACD1234F1Z5', '33', 1, 1, 1, '2026-11-23', NOW(6), 'B2B', '33', 'INTRA_STATE', 600, 571.43, 14.29, 14.28, 600, 'cashier1')");
-- 2.5 m x 240 = 600.00 incl. 5% GST (demo): taxable 571.43, CGST 14.29, SGST 14.28
CALL expect_ok('SAL-09 valid B2C invoice', "INSERT INTO tre_sales.sales_invoice (id, invoice_number, fy_code, location_id, seller_gstin, seller_state_code, terminal_id, shift_id, bill_id,
   invoice_date, invoiced_at, invoice_type, place_of_supply_state, supply_type, gross_amount, taxable_total, cgst_total, sgst_total, net_total, cashier_user_id)
   VALUES (1, 'B01/2627/000001', '2627', 4, '33AAACD1234F1Z5', '33', 1, 1, 1, '2026-11-23', NOW(6), 'B2C', '33', 'INTRA_STATE', 600, 571.43, 14.29, 14.28, 600, 'cashier1')");
CALL expect_ok('SAL-10 invoice line consistent', "INSERT INTO tre_sales.sales_invoice_line (id, sales_invoice_id, line_no, bill_line_id, variant_id, sku_code, description, hsn_code, roll_id, roll_barcode,
   uom_code, quantity, unit_price, gross_amount, net_amount, taxable_value, tax_rule_id, gst_rate, cgst_amount, sgst_amount)
   VALUES (1, 1, 1, 1, 4, 'FAB-2001-WHT', 'Plain Cotton Shirting 58in', '5208', 1, 'RG000000001', 'MTR', 2.500, 240, 600, 600, 571.43, 1, 5, 14.29, 14.28)");
CALL expect_error('SAL-11 cannot return more than sold', "UPDATE tre_sales.sales_invoice_line SET returned_qty = 2.600 WHERE id = 1");
CALL expect_error('SAL-12 tender must belong to exactly one document', "INSERT INTO tre_sales.tender (direction, payment_method_id, amount, shift_id) VALUES ('RECEIPT', 1, 600, 1)");
CALL expect_error('SAL-13 return without bill needs manager override', "INSERT INTO tre_sales.sales_return (return_number, fy_code, location_id, shift_id, return_type, reason_code,
   taxable_total, return_value, settlement_mode, created_by) VALUES ('B01/2627/C00001', '2627', 4, 1, 'WITHOUT_BILL', 'SIZE', 100, 105, 'CREDIT_NOTE', 'cashier1')");
CALL expect_error('SAL-14 resaleable return must go to RETURNS zone', "INSERT INTO tre_sales.sales_return_line (sales_return_id, line_no, variant_id, quantity, item_condition, target_zone, hsn_code, gst_rate, taxable_value, line_value)
   VALUES (1, 1, 1, 1, 'RESALEABLE', 'SALEABLE', '6205', 5, 100, 100)");
CALL expect_error('SAL-15 override grant cannot be used twice', "INSERT INTO tre_sales.discount_override (override_grant_id, action, reference_id, requested_by, approved_by, reason_code)
   SELECT g, 'LINE_DISCOUNT', 'b1', 'cashier1', 'sup1', 'FESTIVE' FROM (SELECT '22222222-2222-2222-2222-222222222222' g UNION ALL SELECT '22222222-2222-2222-2222-222222222222') x");
CALL expect_error('SAL-16 cashier cannot approve own override', "INSERT INTO tre_sales.discount_override (override_grant_id, action, reference_id, requested_by, approved_by, reason_code)
   VALUES ('33333333-3333-3333-3333-333333333333', 'LINE_DISCOUNT', 'b1', 'cashier1', 'cashier1', 'FESTIVE')");

-- ---------------------------------------------------------- identity / org
INSERT INTO tre_identity.app_user (id, username, display_name, password_hash, created_by, updated_by) VALUES (1, 'admin', 'Admin', '{bcrypt}placeholder-not-a-real-hash', 'seed', 'seed');
CALL expect_error('IDN-01 org-scope role must use location 0', "INSERT INTO tre_identity.user_role_scope (user_id, role_id, scope_type, location_id, valid_from, created_by)
   VALUES (1, 1, 'ORG', 4, '2026-11-01', 't')");
CALL expect_error('ORG-01 GSTIN must match its state code', "INSERT INTO tre_organization.gst_registration (organization_id, gstin, state_code, legal_name, effective_from, created_by, updated_by)
   VALUES (1, '33AAACD1234F2Z4', '29', 'x', '2026-04-01', 't', 't')");
CALL expect_error('ORG-02 head office cannot hold stock', "UPDATE tre_organization.location SET stock_holding = TRUE WHERE code = 'HO'");
INSERT INTO tre_organization.audit_log (actor_type, actor_id, action, entity_type, entity_id) VALUES ('USER', 'admin', 'LOCATION_CREATED', 'location', '4');
CALL expect_error('ORG-03 audit_log DELETE blocked', "DELETE FROM tre_organization.audit_log");
CALL expect_error('ORG-04 audit_log UPDATE blocked', "UPDATE tre_organization.audit_log SET actor_id = 'someone-else'");

-- ------------------------------------------------------------------ report
SELECT id, outcome, test, detail FROM result ORDER BY id;
SELECT SUM(outcome = 'PASS') AS passed, SUM(outcome = 'FAIL') AS failed, COUNT(*) AS total FROM result;
