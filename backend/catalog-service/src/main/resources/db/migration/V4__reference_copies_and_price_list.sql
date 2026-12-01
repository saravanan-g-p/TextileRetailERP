-- =====================================================================
-- catalog-service  ·  V4__reference_copies_and_price_list.sql
-- Local copies of organization locations and settings (same shape as the
-- other services) so price overrides can be validated against real
-- locations and the BR-TAX-09 gap policy is read without a remote call.
-- Plus the default tax-inclusive retail price list (BR-TAX-05).
-- =====================================================================

CREATE TABLE ref_location (
    location_id     BIGINT UNSIGNED  NOT NULL COMMENT 'Id owned by organization-service',
    code            VARCHAR(10)      NOT NULL,
    name            VARCHAR(120)     NOT NULL,
    location_type   VARCHAR(25)      NOT NULL,
    state_code      CHAR(2)          NULL,
    gstin           CHAR(15)         NULL,
    stock_holding   BOOLEAN          NOT NULL,
    active          BOOLEAN          NOT NULL,
    source_event_id CHAR(36)         NULL,
    refreshed_at    DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (location_id),
    CONSTRAINT uk_ref_location_code UNIQUE (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Read-only copy of organization-service locations';

-- Copy of the settings this service uses (organization.setting-changed.v1).
CREATE TABLE ref_setting (
    setting_key     VARCHAR(100)     NOT NULL,
    scope_type      VARCHAR(10)      NOT NULL COMMENT 'ORG, LOCATION, ROLE, CATEGORY',
    scope_ref       VARCHAR(40)      NOT NULL COMMENT '* for ORG scope',
    effective_from  DATE             NOT NULL,
    effective_to    DATE             NULL,
    value_json      JSON             NOT NULL,
    source_event_id CHAR(36)         NULL,
    refreshed_at    DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (setting_key, scope_type, scope_ref, effective_from)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Read-only copy of organization-service settings';

INSERT INTO price_list (code, name, currency, tax_inclusive) VALUES ('RETAIL', 'Retail (MRP-inclusive selling price)', 'INR', TRUE);
