-- =====================================================================
-- organization-service  ·  V3__reference_settings_reason_codes.sql
-- Setting definitions with their documented defaults (BR-* ids) and the
-- standard reason codes. Organization, locations and FY are created by
-- the admin on first run (or by the dev sample script), not here.
-- =====================================================================

INSERT INTO setting_definition (setting_key, data_type, allowed_scopes, default_value, min_value, max_value, business_rule_id, description, owning_service) VALUES
 ('pos.discount.max-percent','DECIMAL','ROLE,CATEGORY','{"CASHIER":5,"FLOOR_SUPERVISOR":15,"BRANCH_MANAGER":30}',0,100,'BR-APR-05','Maximum line or bill discount % a role may give without override','sales-service'),
 ('pos.reservation.ttl-minutes','INTEGER','ORG','20',5,240,'BR-INV-03','Minutes before an unfinished POS reservation is released','inventory-service'),
 ('pos.void.same-day-only','BOOLEAN','ORG','true',NULL,NULL,'BR-POS-05','Voids allowed only on the invoice day before shift close','sales-service'),
 ('pos.rounding.invoice-to-rupee','BOOLEAN','ORG','true',NULL,NULL,'BR-PRC-03','Round invoice total to nearest rupee with a round-off line','sales-service'),
 ('return.window-days','INTEGER','ORG,CATEGORY','7',0,365,'BR-RET-01','Days after sale within which a return with bill is accepted','sales-service'),
 ('return.cut-fabric-returnable','BOOLEAN','ORG,CATEGORY','false',NULL,NULL,'BR-RET-04','Whether cut fabric may be returned without a defect approval','sales-service'),
 ('return.cash-refund-limit','DECIMAL','ORG,LOCATION','2000',0,NULL,'BR-RET-02','Maximum cash refund without manager override, INR','sales-service'),
 ('return.no-bill-lookback-days','INTEGER','ORG','90',1,365,'BR-RET-06','Days used to find the lowest selling price for no-bill returns','sales-service'),
 ('credit-note.validity-days','INTEGER','ORG','180',1,1095,'BR-RET-03','Validity of customer credit notes','sales-service'),
 ('purchase.over-receipt.tolerance-percent','DECIMAL','ORG,CATEGORY','0',0,50,'BR-PUR-01','Allowed over-receipt % for piece goods without approval','purchase-service'),
 ('purchase.roll.tolerance-percent','DECIMAL','ORG,CATEGORY','2',0,20,'BR-FAB-01','Allowed +/- % between ordered/labelled and measured fabric length','purchase-service'),
 ('purchase.po.reapproval-increase-percent','DECIMAL','ORG','5',0,100,'BR-PUR-02','PO value increase that triggers re-approval','purchase-service'),
 ('purchase.invoice.price-tolerance-percent','DECIMAL','ORG','1',0,20,'BR-PUR-04','Invoice vs PO price variance allowed without approval','purchase-service'),
 ('fabric.remnant-threshold-meters','DECIMAL','ORG,CATEGORY','1.0',0,10,'BR-FAB-04','Remaining roll length below which the roll becomes a remnant','inventory-service'),
 ('inventory.adjustment.branch-limit','DECIMAL','ORG','2000',0,NULL,'BR-INV-06','Adjustment/count variance value a branch or CW manager may approve, INR','inventory-service'),
 ('transfer.write-off.ho-approval-above','DECIMAL','ORG','5000',0,NULL,'BR-TRF-03','Discrepancy write-off value needing HO approval, INR','inventory-service'),
 ('session.backoffice-idle-minutes','INTEGER','ORG','30',5,240,'BR-SEC-02','Back-office idle timeout','api-gateway');

INSERT INTO reason_code (reason_group, code, description, requires_text) VALUES
 ('DISCOUNT','FESTIVE','Festive offer',FALSE),('DISCOUNT','DAMAGED_ITEM','Minor defect on item',TRUE),
 ('DISCOUNT','BULK','Bulk purchase',FALSE),('DISCOUNT','STAFF','Staff purchase',FALSE),('DISCOUNT','OTHER','Other',TRUE),
 ('VOID','WRONG_ITEM','Wrong item billed',FALSE),('VOID','WRONG_TENDER','Wrong payment method',FALSE),
 ('VOID','CUSTOMER_CANCELLED','Customer cancelled before leaving',FALSE),('VOID','OTHER','Other',TRUE),
 ('RETURN','SIZE','Size or fit',FALSE),('RETURN','DEFECT','Manufacturing defect',TRUE),
 ('RETURN','COLOUR','Colour not as expected',FALSE),('RETURN','CHANGED_MIND','Customer changed mind',FALSE),('RETURN','OTHER','Other',TRUE),
 ('ADJUSTMENT','DAMAGE','Damaged in store',TRUE),('ADJUSTMENT','THEFT','Suspected theft',TRUE),
 ('ADJUSTMENT','MEASUREMENT','Fabric measurement difference',FALSE),('ADJUSTMENT','DATA_CORRECTION','Data entry correction',TRUE),
 ('ADJUSTMENT','RETURN_POSTING_FAILED','Return stock posting failed',TRUE),
 ('WRITE_OFF','TRANSIT_LOSS','Lost in transit',TRUE),('WRITE_OFF','TRANSIT_DAMAGE','Damaged in transit',TRUE),
 ('WRITE_OFF','CARRIER_SETTLED','Carrier claim settled',FALSE),
 ('PO_CANCEL','VENDOR_UNABLE','Vendor cannot supply',FALSE),('PO_CANCEL','PRICE_CHANGE','Price no longer acceptable',FALSE),
 ('PO_CANCEL','DEMAND_CHANGE','Requirement changed',FALSE),
 ('QC_REJECT','STAINS','Stains or marks',FALSE),('QC_REJECT','STITCHING','Stitching defect',FALSE),
 ('QC_REJECT','SHADE','Shade variation',FALSE),('QC_REJECT','SIZE_MISMATCH','Size label mismatch',FALSE),('QC_REJECT','OTHER','Other',TRUE),
 ('VENDOR_RETURN','QC_REJECTED','Rejected in QC',FALSE),('VENDOR_RETURN','EXCESS','Excess supply',FALSE),
 ('VENDOR_RETURN','CUSTOMER_DEFECT','Customer-returned defect',TRUE);
