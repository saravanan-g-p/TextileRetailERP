-- =====================================================================
-- V2__reference_copies_and_numbering.sql
-- Local read-only copies of data owned by other services (refreshed from
-- events) and this service's own document numbering.
-- No foreign keys to other schemas: those ids belong to other services.
-- =====================================================================

-- Copy of organization-service locations (organization.location-changed.v1).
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

-- Document numbering per doc type x location x financial year (BR-DOC-01/02).
-- Number allocation: SELECT ... FOR UPDATE on the row inside the posting
-- transaction, so numbers are consecutive and never reused.
CREATE TABLE document_series (
    id              BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    doc_type        VARCHAR(30)      NOT NULL COMMENT 'e.g. SALES_INVOICE, GRN, TRANSFER',
    location_id     BIGINT UNSIGNED  NOT NULL,
    fy_code         CHAR(4)          NOT NULL COMMENT '2627 = FY 2026-27',
    prefix          VARCHAR(10)      NOT NULL COMMENT 'e.g. B01/2627/ (includes separators)',
    next_number     INT UNSIGNED     NOT NULL DEFAULT 1,
    number_width    TINYINT UNSIGNED NOT NULL DEFAULT 6,
    max_length      TINYINT UNSIGNED NOT NULL DEFAULT 16,
    active          BOOLEAN          NOT NULL DEFAULT TRUE,
    created_at      DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by      VARCHAR(64)      NOT NULL,
    updated_at      DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    updated_by      VARCHAR(64)      NOT NULL,
    version         INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_document_series UNIQUE (doc_type, location_id, fy_code),
    CONSTRAINT ck_document_series_length CHECK (CHAR_LENGTH(prefix) + number_width <= max_length),
    CONSTRAINT ck_document_series_prefix CHECK (REGEXP_LIKE(prefix, '^[A-Za-z0-9/-]*$', 'c')),
    CONSTRAINT ck_document_series_next CHECK (next_number >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Gap-free document numbering per type, location and FY';
