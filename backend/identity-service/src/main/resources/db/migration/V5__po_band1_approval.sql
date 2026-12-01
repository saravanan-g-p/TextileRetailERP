-- =====================================================================
-- identity-service  ·  V5__po_band1_approval.sql
-- BR-APR-01 band 1 (purchase orders up to 50,000) is approved by an HO
-- purchase executive, so that role needs PURCHASE_PO_APPROVE. Separation of
-- duties (BR-APR-02) still applies: purchase-service never lets the creator
-- or submitter approve, so a second executive (or a higher band) approves.
-- =====================================================================
INSERT INTO role_permission (role_id, permission_id, granted_by)
SELECT r.id, p.id, 'migration' FROM role r JOIN permission p ON p.code = 'PURCHASE_PO_APPROVE'
 WHERE r.code = 'HO_PURCHASE_EXEC'
   AND NOT EXISTS (SELECT 1 FROM role_permission x WHERE x.role_id = r.id AND x.permission_id = p.id);
