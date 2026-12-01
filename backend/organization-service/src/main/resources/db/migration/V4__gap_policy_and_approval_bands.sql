-- =====================================================================
-- organization-service  ·  V4__gap_policy_and_approval_bands.sql
-- 1. allowed_values on setting_definition, so STRING settings are validated
--    against a closed list instead of free text.
-- 2. BR-TAX-09 gap policy as a setting. PROVISIONAL until the CA confirms
--    the rule: the code reads this value and never hardcodes a policy.
-- 3. BR-APR-01 purchase-order approval bands (documented defaults that the
--    owner is expected to adjust in the first month).
-- =====================================================================

ALTER TABLE setting_definition
    ADD COLUMN allowed_values JSON NULL COMMENT 'For STRING settings: JSON array of permitted values' AFTER max_value,
    ADD COLUMN provisional BOOLEAN NOT NULL DEFAULT FALSE COMMENT 'TRUE = rule awaits external confirmation (e.g. CA)' AFTER requires_approval;

INSERT INTO setting_definition (setting_key, data_type, allowed_scopes, default_value, min_value, max_value, allowed_values,
                                business_rule_id, description, owning_service, requires_approval, provisional) VALUES
 ('tax.inclusive-slab-gap.policy', 'STRING', 'ORG', '"HIGHER_RATE"', NULL, NULL, '["HIGHER_RATE","LOWER_RATE","REJECT"]',
  'BR-TAX-09',
  'PROVISIONAL, awaiting CA confirmation. How GST is applied when a tax-inclusive price or discounted price falls in the gap between value slabs: HIGHER_RATE applies the higher slab, LOWER_RATE the lower slab, REJECT blocks the sale and pricing until the price is changed',
  'sales-service', TRUE, TRUE);

INSERT INTO approval_rule (document_type, rule_code, min_amount, max_amount, approver_role_code, step_no, effective_from,
                           business_rule_id, created_by) VALUES
 ('PURCHASE_ORDER', 'PO-BAND-1', 0.00,      50000.00,  'HO_PURCHASE_EXEC',    1, '2000-01-01', 'BR-APR-01', 'migration'),
 ('PURCHASE_ORDER', 'PO-BAND-2', 50000.00,  500000.00, 'HO_PURCHASE_MANAGER', 1, '2000-01-01', 'BR-APR-01', 'migration'),
 ('PURCHASE_ORDER', 'PO-BAND-3', 500000.00, NULL,      'DIRECTOR',            1, '2000-01-01', 'BR-APR-01', 'migration');
