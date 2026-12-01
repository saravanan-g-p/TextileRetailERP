-- =====================================================================
-- identity-service  ·  V4__reference_roles_permissions.sql
-- Default roles and permissions (05-security.md section 4). Real reference
-- data, not demo data. Users are NOT seeded here: the first admin user is
-- created by scripts/database/init-local-db.ps1 with a password you type.
-- =====================================================================

INSERT INTO permission (code, module, description) VALUES
 ('ADMIN_USER_MANAGE','ADMIN','Create users, assign roles and location scopes'),
 ('ADMIN_SETTINGS_MANAGE','ADMIN','Change business-rule settings and approval rules'),
 ('ADMIN_LOCATION_MANAGE','ADMIN','Create and edit organization and locations'),
 ('ADMIN_PERIOD_CLOSE','ADMIN','Close or reopen financial years and periods'),
 ('CATALOG_VIEW','CATALOG','View products, variants and prices'),
 ('CATALOG_PRODUCT_MANAGE','CATALOG','Create and edit products, variants, barcodes, UOM conversions'),
 ('CATALOG_PRICE_MANAGE','CATALOG','Create effective-dated prices and branch overrides'),
 ('CATALOG_TAX_MANAGE','CATALOG','Maintain HSN codes and GST rules'),
 ('VENDOR_VIEW','PURCHASE','View vendors'),
 ('VENDOR_MANAGE','PURCHASE','Create and edit vendors and vendor items'),
 ('VENDOR_BANK_VIEW','PURCHASE','See unmasked vendor bank details'),
 ('PURCHASE_PO_CREATE','PURCHASE','Create, edit and submit purchase orders'),
 ('PURCHASE_PO_APPROVE','PURCHASE','Approve purchase orders within the approval matrix'),
 ('PURCHASE_PO_CANCEL','PURCHASE','Cancel or short-close purchase orders'),
 ('PURCHASE_GRN_POST','PURCHASE','Record and post goods receipts'),
 ('PURCHASE_OVER_RECEIPT_APPROVE','PURCHASE','Approve receipts above tolerance'),
 ('PURCHASE_QC_POST','PURCHASE','Record quality inspection'),
 ('PURCHASE_INVOICE_POST','PURCHASE','Enter and post purchase invoices'),
 ('PURCHASE_VARIANCE_APPROVE','PURCHASE','Approve invoice price variances'),
 ('PURCHASE_RETURN_POST','PURCHASE','Create and post purchase returns and debit notes'),
 ('INVENTORY_VIEW','INVENTORY','View stock, rolls and ledger'),
 ('INVENTORY_ADJUST_REQUEST','INVENTORY','Raise stock adjustments'),
 ('INVENTORY_ADJUST_APPROVE','INVENTORY','Approve stock adjustments within limit'),
 ('INVENTORY_COUNT_MANAGE','INVENTORY','Run stock counts'),
 ('INVENTORY_COUNT_APPROVE','INVENTORY','Approve stock count variances'),
 ('TRANSFER_REQUEST','TRANSFER','Raise branch stock requests'),
 ('TRANSFER_APPROVE','TRANSFER','Approve transfer requests'),
 ('TRANSFER_DISPATCH','TRANSFER','Pick and dispatch transfers'),
 ('TRANSFER_RECEIVE','TRANSFER','Receive transfers and record discrepancies'),
 ('TRANSFER_DISCREPANCY_RESOLVE','TRANSFER','Resolve or write off transfer discrepancies'),
 ('POS_BILL','POS','Create POS bills and take payment'),
 ('POS_DISCOUNT_OVERRIDE','POS','Approve discounts above the cashier limit'),
 ('POS_VOID','POS','Approve same-day invoice voids'),
 ('POS_RETURN','POS','Process returns with bill within the window'),
 ('POS_RETURN_EXCEPTION','POS','Approve returns without bill or outside window'),
 ('POS_SHIFT_MANAGE','POS','Open and close shifts, cash movements'),
 ('POS_CUSTOMER_MANAGE','POS','Create and edit customers'),
 ('REPORT_BRANCH','REPORT','Branch operational reports'),
 ('REPORT_ORG','REPORT','Organization-wide reports'),
 ('AUDIT_VIEW','REPORT','Read audit logs');

INSERT INTO role (code, name, description, scope_level, system_role, created_by, updated_by) VALUES
 ('ADMIN','Administrator','System administration','ORG',TRUE,'system','system'),
 ('HO_PURCHASE_EXEC','HO Purchase Executive','Vendors and purchase orders','ORG',TRUE,'system','system'),
 ('HO_PURCHASE_MANAGER','HO Purchase Manager','Approvals band 2, over-receipt, invoices','ORG',TRUE,'system','system'),
 ('DIRECTOR','Director','Approvals band 3, all reports','ORG',TRUE,'system','system'),
 ('CATALOG_MANAGER','Catalog Manager','Products, variants, barcodes','ORG',TRUE,'system','system'),
 ('PRICING_MANAGER','Pricing Manager','Prices and tax rules','ORG',TRUE,'system','system'),
 ('CW_STORE_KEEPER','Warehouse Store Keeper','GRN, QC, pick, dispatch','LOCATION',TRUE,'system','system'),
 ('CW_MANAGER','Warehouse Manager','Transfer approvals, adjustments within limit','LOCATION',TRUE,'system','system'),
 ('INVENTORY_CONTROLLER','Inventory Controller','Write-offs and count approvals above limit','ORG',TRUE,'system','system'),
 ('BRANCH_MANAGER','Branch Manager','Branch stock, returns exceptions, discounts up to 30%','LOCATION',TRUE,'system','system'),
 ('FLOOR_SUPERVISOR','Floor Supervisor','Discounts up to 15%, voids','LOCATION',TRUE,'system','system'),
 ('CASHIER','Cashier','POS billing and returns with bill','LOCATION',TRUE,'system','system'),
 ('AUDITOR','Auditor','Read-only access','ORG',TRUE,'system','system');

-- Role -> permission matrix
INSERT INTO role_permission (role_id, permission_id, granted_by)
SELECT r.id, p.id, 'system' FROM role r JOIN permission p ON
 (r.code = 'ADMIN' AND p.module = 'ADMIN')
 OR (r.code = 'ADMIN' AND p.code IN ('CATALOG_VIEW','VENDOR_VIEW','INVENTORY_VIEW','AUDIT_VIEW'))
 OR (r.code = 'HO_PURCHASE_EXEC' AND p.code IN ('CATALOG_VIEW','VENDOR_VIEW','VENDOR_MANAGE','PURCHASE_PO_CREATE','INVENTORY_VIEW'))
 OR (r.code = 'HO_PURCHASE_MANAGER' AND p.code IN ('CATALOG_VIEW','VENDOR_VIEW','VENDOR_MANAGE','VENDOR_BANK_VIEW','PURCHASE_PO_CREATE',
        'PURCHASE_PO_APPROVE','PURCHASE_PO_CANCEL','PURCHASE_OVER_RECEIPT_APPROVE','PURCHASE_INVOICE_POST','PURCHASE_VARIANCE_APPROVE',
        'PURCHASE_RETURN_POST','INVENTORY_VIEW','REPORT_ORG'))
 OR (r.code = 'DIRECTOR' AND p.code IN ('CATALOG_VIEW','VENDOR_VIEW','PURCHASE_PO_APPROVE','PURCHASE_VARIANCE_APPROVE','INVENTORY_VIEW',
        'INVENTORY_ADJUST_APPROVE','INVENTORY_COUNT_APPROVE','TRANSFER_DISCREPANCY_RESOLVE','REPORT_ORG','AUDIT_VIEW'))
 OR (r.code = 'CATALOG_MANAGER' AND p.code IN ('CATALOG_VIEW','CATALOG_PRODUCT_MANAGE','VENDOR_VIEW'))
 OR (r.code = 'PRICING_MANAGER' AND p.code IN ('CATALOG_VIEW','CATALOG_PRICE_MANAGE','CATALOG_TAX_MANAGE'))
 OR (r.code = 'CW_STORE_KEEPER' AND p.code IN ('CATALOG_VIEW','INVENTORY_VIEW','PURCHASE_GRN_POST','PURCHASE_QC_POST','TRANSFER_DISPATCH',
        'TRANSFER_RECEIVE','INVENTORY_ADJUST_REQUEST','INVENTORY_COUNT_MANAGE'))
 OR (r.code = 'CW_MANAGER' AND p.code IN ('CATALOG_VIEW','INVENTORY_VIEW','PURCHASE_GRN_POST','PURCHASE_QC_POST','PURCHASE_RETURN_POST',
        'TRANSFER_APPROVE','TRANSFER_DISPATCH','TRANSFER_RECEIVE','INVENTORY_ADJUST_REQUEST','INVENTORY_ADJUST_APPROVE',
        'INVENTORY_COUNT_MANAGE','REPORT_BRANCH'))
 OR (r.code = 'INVENTORY_CONTROLLER' AND p.code IN ('CATALOG_VIEW','INVENTORY_VIEW','INVENTORY_ADJUST_APPROVE','INVENTORY_COUNT_APPROVE',
        'TRANSFER_DISCREPANCY_RESOLVE','REPORT_ORG'))
 OR (r.code = 'BRANCH_MANAGER' AND p.code IN ('CATALOG_VIEW','INVENTORY_VIEW','TRANSFER_REQUEST','TRANSFER_RECEIVE','INVENTORY_ADJUST_REQUEST',
        'INVENTORY_ADJUST_APPROVE','INVENTORY_COUNT_MANAGE','POS_BILL','POS_DISCOUNT_OVERRIDE','POS_VOID','POS_RETURN',
        'POS_RETURN_EXCEPTION','POS_SHIFT_MANAGE','POS_CUSTOMER_MANAGE','REPORT_BRANCH','PURCHASE_GRN_POST'))
 OR (r.code = 'FLOOR_SUPERVISOR' AND p.code IN ('CATALOG_VIEW','INVENTORY_VIEW','POS_BILL','POS_DISCOUNT_OVERRIDE','POS_VOID','POS_RETURN',
        'POS_SHIFT_MANAGE','POS_CUSTOMER_MANAGE','TRANSFER_RECEIVE'))
 OR (r.code = 'CASHIER' AND p.code IN ('CATALOG_VIEW','POS_BILL','POS_RETURN','POS_SHIFT_MANAGE','POS_CUSTOMER_MANAGE'))
 OR (r.code = 'AUDITOR' AND (p.code LIKE '%_VIEW' OR p.code IN ('REPORT_ORG','AUDIT_VIEW')) AND p.code <> 'VENDOR_BANK_VIEW');
