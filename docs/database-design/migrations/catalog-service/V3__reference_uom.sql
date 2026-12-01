-- =====================================================================
-- catalog-service  ·  V3__reference_uom.sql
-- Standard units. HSN codes and GST rates are NOT seeded as reference data:
-- they must be entered and verified by your tax reviewer (BR-TAX-03).
-- =====================================================================
INSERT INTO uom (code, name, decimal_places, gst_uqc) VALUES
 ('PCS','Pieces',0,'PCS'),
 ('MTR','Meters',3,'MTR'),
 ('SET','Sets',0,'SET'),
 ('DOZ','Dozens',0,'DOZ'),
 ('BDL','Bundles',0,'BDL'),
 ('PRS','Pairs',0,'PRS');
