-- =====================================================================
-- organization-service  ·  schema tre_organization  ·  V2__organization.sql
-- Organization, GST registrations, locations, financial years, periods,
-- business-rule settings, approval rules, reason codes, transfer routes.
-- =====================================================================

CREATE TABLE organization (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    code             VARCHAR(10)      NOT NULL,
    legal_name       VARCHAR(200)     NOT NULL,
    trade_name       VARCHAR(200)     NULL,
    pan              CHAR(10)         NOT NULL,
    cin              VARCHAR(21)      NULL,
    base_currency    CHAR(3)          NOT NULL DEFAULT 'INR',
    timezone         VARCHAR(40)      NOT NULL DEFAULT 'Asia/Kolkata',
    fy_start_month   TINYINT UNSIGNED NOT NULL DEFAULT 4,
    address_line1    VARCHAR(200)     NOT NULL,
    address_line2    VARCHAR(200)     NULL,
    city             VARCHAR(80)      NOT NULL,
    state_code       CHAR(2)          NOT NULL COMMENT 'GST state code, e.g. 33 Tamil Nadu',
    pincode          CHAR(6)          NOT NULL,
    phone            VARCHAR(20)      NULL,
    email            VARCHAR(160)     NULL,
    created_at       DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by       VARCHAR(64)      NOT NULL,
    updated_at       DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    updated_by       VARCHAR(64)      NOT NULL,
    version          INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_organization_code UNIQUE (code),
    CONSTRAINT ck_organization_pan CHECK (REGEXP_LIKE(pan, '^[A-Z]{5}[0-9]{4}[A-Z]$', 'c')),
    CONSTRAINT ck_organization_pincode CHECK (REGEXP_LIKE(pincode, '^[1-9][0-9]{5}$')),
    CONSTRAINT ck_organization_fy_month CHECK (fy_start_month BETWEEN 1 AND 12)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE gst_registration (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    organization_id  BIGINT UNSIGNED  NOT NULL,
    gstin            CHAR(15)         NOT NULL,
    state_code       CHAR(2)          NOT NULL,
    legal_name       VARCHAR(200)     NOT NULL,
    registration_type VARCHAR(12)     NOT NULL DEFAULT 'REGULAR',
    effective_from   DATE             NOT NULL,
    effective_to     DATE             NULL,
    created_at       DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by       VARCHAR(64)      NOT NULL,
    updated_at       DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    updated_by       VARCHAR(64)      NOT NULL,
    version          INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_gst_registration_gstin UNIQUE (gstin),
    CONSTRAINT fk_gst_registration_org FOREIGN KEY (organization_id) REFERENCES organization (id),
    CONSTRAINT ck_gst_registration_format CHECK (REGEXP_LIKE(gstin, '^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$', 'c')),
    CONSTRAINT ck_gst_registration_state CHECK (LEFT(gstin, 2) = state_code),
    CONSTRAINT ck_gst_registration_type CHECK (registration_type IN ('REGULAR','COMPOSITION')),
    CONSTRAINT ck_gst_registration_dates CHECK (effective_to IS NULL OR effective_to >= effective_from)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='BR-TAX-01: one registration in R1; table supports more';

CREATE TABLE location (
    id                  BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    organization_id     BIGINT UNSIGNED  NOT NULL,
    code                VARCHAR(10)      NOT NULL COMMENT 'Short code used in document prefixes, e.g. B01',
    name                VARCHAR(120)     NOT NULL,
    location_type       VARCHAR(25)      NOT NULL,
    stock_holding       BOOLEAN          NOT NULL,
    gst_registration_id BIGINT UNSIGNED  NULL COMMENT 'Null only for virtual locations',
    state_code          CHAR(2)          NULL,
    address_line1       VARCHAR(200)     NULL,
    address_line2       VARCHAR(200)     NULL,
    city                VARCHAR(80)      NULL,
    district            VARCHAR(80)      NULL,
    pincode             CHAR(6)          NULL,
    phone               VARCHAR(20)      NULL,
    email               VARCHAR(160)     NULL,
    opened_on           DATE             NULL,
    closed_on           DATE             NULL,
    status              VARCHAR(10)      NOT NULL DEFAULT 'ACTIVE',
    created_at          DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by          VARCHAR(64)      NOT NULL,
    updated_at          DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    updated_by          VARCHAR(64)      NOT NULL,
    version             INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_location_org_code UNIQUE (organization_id, code),
    CONSTRAINT fk_location_org FOREIGN KEY (organization_id) REFERENCES organization (id),
    CONSTRAINT fk_location_gst FOREIGN KEY (gst_registration_id) REFERENCES gst_registration (id),
    CONSTRAINT ck_location_type CHECK (location_type IN
        ('HEAD_OFFICE','CENTRAL_WAREHOUSE','MANUFACTURING_UNIT','BRANCH','VIRTUAL_IN_TRANSIT','VIRTUAL_DISCREPANCY')),
    CONSTRAINT ck_location_code CHECK (REGEXP_LIKE(code, '^[A-Z0-9]{2,6}$', 'c')),
    CONSTRAINT ck_location_status CHECK (status IN ('ACTIVE','INACTIVE','CLOSED')),
    CONSTRAINT ck_location_physical CHECK (location_type LIKE 'VIRTUAL%'
        OR (gst_registration_id IS NOT NULL AND state_code IS NOT NULL AND pincode IS NOT NULL)),
    CONSTRAINT ck_location_ho_no_stock CHECK (location_type <> 'HEAD_OFFICE' OR stock_holding = FALSE),
    INDEX ix_location_type (location_type, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='HO, CW, CMU, branches, and virtual stock locations (in transit, discrepancy)';

CREATE TABLE financial_year (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    organization_id  BIGINT UNSIGNED  NOT NULL,
    fy_code          CHAR(4)          NOT NULL COMMENT '2627',
    label            VARCHAR(10)      NOT NULL COMMENT '2026-27',
    start_date       DATE             NOT NULL,
    end_date         DATE             NOT NULL,
    status           VARCHAR(10)      NOT NULL DEFAULT 'OPEN',
    closed_at        DATETIME(6)      NULL,
    closed_by        VARCHAR(64)      NULL,
    created_at       DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by       VARCHAR(64)      NOT NULL,
    version          INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_financial_year UNIQUE (organization_id, fy_code),
    CONSTRAINT fk_financial_year_org FOREIGN KEY (organization_id) REFERENCES organization (id),
    CONSTRAINT ck_financial_year_dates CHECK (end_date > start_date),
    CONSTRAINT ck_financial_year_status CHECK (status IN ('OPEN','CLOSED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='BR-ORG-04';

CREATE TABLE accounting_period (
    id                BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    financial_year_id BIGINT UNSIGNED  NOT NULL,
    period_no         TINYINT UNSIGNED NOT NULL COMMENT '1 = April when FY starts in April',
    start_date        DATE             NOT NULL,
    end_date          DATE             NOT NULL,
    status            VARCHAR(10)      NOT NULL DEFAULT 'OPEN',
    closed_at         DATETIME(6)      NULL,
    closed_by         VARCHAR(64)      NULL,
    version           INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_accounting_period UNIQUE (financial_year_id, period_no),
    CONSTRAINT fk_accounting_period_fy FOREIGN KEY (financial_year_id) REFERENCES financial_year (id),
    CONSTRAINT ck_accounting_period_no CHECK (period_no BETWEEN 1 AND 12),
    CONSTRAINT ck_accounting_period_dates CHECK (end_date >= start_date),
    CONSTRAINT ck_accounting_period_status CHECK (status IN ('OPEN','CLOSED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='BR-ORG-05 period lock';

CREATE TABLE setting_definition (
    id                BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    setting_key       VARCHAR(100)     NOT NULL COMMENT 'e.g. pos.discount.max-percent',
    data_type         VARCHAR(10)      NOT NULL,
    allowed_scopes    VARCHAR(60)      NOT NULL COMMENT 'Comma list of ORG,LOCATION,ROLE,CATEGORY',
    default_value     JSON             NOT NULL,
    min_value         DECIMAL(18,4)    NULL,
    max_value         DECIMAL(18,4)    NULL,
    business_rule_id  VARCHAR(20)      NOT NULL COMMENT 'Link to business-rules-and-assumptions.md, e.g. BR-APR-05',
    description       VARCHAR(500)     NOT NULL,
    owning_service    VARCHAR(40)      NOT NULL,
    requires_approval BOOLEAN          NOT NULL DEFAULT TRUE,
    PRIMARY KEY (id),
    CONSTRAINT uk_setting_definition_key UNIQUE (setting_key),
    CONSTRAINT ck_setting_definition_type CHECK (data_type IN ('DECIMAL','INTEGER','BOOLEAN','STRING','JSON'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE setting_value (
    id                    BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    setting_definition_id BIGINT UNSIGNED  NOT NULL,
    scope_type            VARCHAR(10)      NOT NULL,
    scope_ref             VARCHAR(40)      NOT NULL COMMENT '* for ORG; location id, role code or category code',
    value_json            JSON             NOT NULL,
    effective_from        DATE             NOT NULL,
    effective_to          DATE             NULL,
    change_reason         VARCHAR(300)     NOT NULL,
    requested_by          VARCHAR(64)      NOT NULL,
    approved_by           VARCHAR(64)      NULL,
    approved_at           DATETIME(6)      NULL,
    created_at            DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    version               INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_setting_value UNIQUE (setting_definition_id, scope_type, scope_ref, effective_from),
    CONSTRAINT fk_setting_value_def FOREIGN KEY (setting_definition_id) REFERENCES setting_definition (id),
    CONSTRAINT ck_setting_value_scope CHECK (scope_type IN ('ORG','LOCATION','ROLE','CATEGORY')),
    CONSTRAINT ck_setting_value_org_ref CHECK (scope_type <> 'ORG' OR scope_ref = '*'),
    CONSTRAINT ck_setting_value_dates CHECK (effective_to IS NULL OR effective_to >= effective_from),
    CONSTRAINT ck_setting_value_sod CHECK (approved_by IS NULL OR approved_by <> requested_by)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Effective-dated values; overlapping periods are rejected in the service layer';

CREATE TABLE approval_rule (
    id                 BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    document_type      VARCHAR(30)      NOT NULL COMMENT 'PURCHASE_ORDER, STOCK_ADJUSTMENT, TRANSFER_WRITE_OFF, ...',
    rule_code          VARCHAR(40)      NOT NULL,
    min_amount         DECIMAL(18,2)    NOT NULL DEFAULT 0,
    max_amount         DECIMAL(18,2)    NULL COMMENT 'NULL = no upper limit',
    approver_role_code VARCHAR(40)      NOT NULL COMMENT 'role.code in identity-service',
    step_no            TINYINT UNSIGNED NOT NULL DEFAULT 1,
    effective_from     DATE             NOT NULL,
    effective_to       DATE             NULL,
    business_rule_id   VARCHAR(20)      NOT NULL,
    created_at         DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by         VARCHAR(64)      NOT NULL,
    version            INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_approval_rule UNIQUE (document_type, rule_code, effective_from),
    CONSTRAINT ck_approval_rule_amounts CHECK (min_amount >= 0 AND (max_amount IS NULL OR max_amount > min_amount))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='BR-APR-01, 06, BR-INV-06, BR-TRF-03';

CREATE TABLE reason_code (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    reason_group     VARCHAR(30)      NOT NULL COMMENT 'DISCOUNT, VOID, RETURN, ADJUSTMENT, WRITE_OFF, PO_CANCEL, QC_REJECT, VENDOR_RETURN',
    code             VARCHAR(30)      NOT NULL,
    description      VARCHAR(200)     NOT NULL,
    requires_text    BOOLEAN          NOT NULL DEFAULT FALSE,
    active           BOOLEAN          NOT NULL DEFAULT TRUE,
    PRIMARY KEY (id),
    CONSTRAINT uk_reason_code UNIQUE (reason_group, code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='BR-APR-04';

CREATE TABLE transfer_route (
    id                    BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    from_location_id      BIGINT UNSIGNED  NOT NULL,
    to_location_id        BIGINT UNSIGNED  NOT NULL,
    allowed               BOOLEAN          NOT NULL DEFAULT TRUE,
    requires_ho_approval  BOOLEAN          NOT NULL DEFAULT FALSE,
    expected_transit_days TINYINT UNSIGNED NOT NULL DEFAULT 3,
    created_at            DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by            VARCHAR(64)      NOT NULL,
    version               INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_transfer_route UNIQUE (from_location_id, to_location_id),
    CONSTRAINT fk_transfer_route_from FOREIGN KEY (from_location_id) REFERENCES location (id),
    CONSTRAINT fk_transfer_route_to FOREIGN KEY (to_location_id) REFERENCES location (id),
    CONSTRAINT ck_transfer_route_distinct CHECK (from_location_id <> to_location_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='BR-TRF-01';
