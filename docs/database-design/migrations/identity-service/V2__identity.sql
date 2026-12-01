-- =====================================================================
-- identity-service  ·  schema tre_identity  ·  V2__identity.sql
-- Users, roles, permissions, location scopes, login security, overrides.
-- =====================================================================

CREATE TABLE app_user (
    id                   BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    username             VARCHAR(60)      NOT NULL COMMENT 'Login name, lower-case',
    display_name         VARCHAR(120)     NOT NULL,
    email                VARCHAR(160)     NULL,
    mobile               VARCHAR(15)      NULL,
    employee_code        VARCHAR(30)      NULL,
    password_hash        VARCHAR(255)     NOT NULL COMMENT 'Spring DelegatingPasswordEncoder format {bcrypt}...',
    status               VARCHAR(10)      NOT NULL DEFAULT 'ACTIVE',
    must_change_password BOOLEAN          NOT NULL DEFAULT TRUE,
    failed_attempts      SMALLINT UNSIGNED NOT NULL DEFAULT 0,
    locked_until         DATETIME(6)      NULL,
    password_changed_at  DATETIME(6)      NULL,
    last_login_at        DATETIME(6)      NULL,
    default_location_id  BIGINT UNSIGNED  NULL COMMENT 'organization-service location id',
    created_at           DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by           VARCHAR(64)      NOT NULL,
    updated_at           DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    updated_by           VARCHAR(64)      NOT NULL,
    version              INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_app_user_username UNIQUE (username),
    CONSTRAINT uk_app_user_email UNIQUE (email),
    CONSTRAINT uk_app_user_employee_code UNIQUE (employee_code),
    CONSTRAINT ck_app_user_status CHECK (status IN ('ACTIVE','LOCKED','DISABLED')),
    CONSTRAINT ck_app_user_username_lower CHECK (username = LOWER(username))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='ERP users (staff only)';

CREATE TABLE role (
    id              BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    code            VARCHAR(40)      NOT NULL COMMENT 'e.g. CASHIER, BRANCH_MANAGER',
    name            VARCHAR(100)     NOT NULL,
    description     VARCHAR(500)     NULL,
    scope_level     VARCHAR(10)      NOT NULL COMMENT 'ORG roles are org-wide; LOCATION roles need a location',
    system_role     BOOLEAN          NOT NULL DEFAULT FALSE COMMENT 'Seeded roles cannot be deleted',
    active          BOOLEAN          NOT NULL DEFAULT TRUE,
    created_at      DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by      VARCHAR(64)      NOT NULL,
    updated_at      DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    updated_by      VARCHAR(64)      NOT NULL,
    version         INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_role_code UNIQUE (code),
    CONSTRAINT ck_role_scope_level CHECK (scope_level IN ('ORG','LOCATION'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE permission (
    id              BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    code            VARCHAR(60)      NOT NULL COMMENT 'e.g. PURCHASE_PO_APPROVE',
    module          VARCHAR(30)      NOT NULL COMMENT 'ADMIN, CATALOG, PURCHASE, INVENTORY, TRANSFER, POS, REPORT',
    description     VARCHAR(300)     NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_permission_code UNIQUE (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE role_permission (
    role_id         BIGINT UNSIGNED  NOT NULL,
    permission_id   BIGINT UNSIGNED  NOT NULL,
    granted_at      DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    granted_by      VARCHAR(64)      NOT NULL,
    PRIMARY KEY (role_id, permission_id),
    CONSTRAINT fk_role_permission_role FOREIGN KEY (role_id) REFERENCES role (id),
    CONSTRAINT fk_role_permission_permission FOREIGN KEY (permission_id) REFERENCES permission (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- A user holds a role either org-wide (location_id = 0) or at one location.
CREATE TABLE user_role_scope (
    id              BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    user_id         BIGINT UNSIGNED  NOT NULL,
    role_id         BIGINT UNSIGNED  NOT NULL,
    scope_type      VARCHAR(10)      NOT NULL,
    location_id     BIGINT UNSIGNED  NOT NULL DEFAULT 0 COMMENT '0 = organization-wide',
    valid_from      DATE             NOT NULL,
    valid_to        DATE             NULL,
    created_at      DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by      VARCHAR(64)      NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_user_role_scope UNIQUE (user_id, role_id, location_id, valid_from),
    CONSTRAINT fk_user_role_scope_user FOREIGN KEY (user_id) REFERENCES app_user (id),
    CONSTRAINT fk_user_role_scope_role FOREIGN KEY (role_id) REFERENCES role (id),
    CONSTRAINT ck_user_role_scope_type CHECK (
        (scope_type = 'ORG' AND location_id = 0) OR (scope_type = 'LOCATION' AND location_id > 0)),
    CONSTRAINT ck_user_role_scope_dates CHECK (valid_to IS NULL OR valid_to >= valid_from),
    INDEX ix_user_role_scope_location (location_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE password_history (
    id              BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    user_id         BIGINT UNSIGNED  NOT NULL,
    password_hash   VARCHAR(255)     NOT NULL,
    created_at      DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_password_history_user FOREIGN KEY (user_id) REFERENCES app_user (id),
    INDEX ix_password_history_user (user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Prevents reuse of last N passwords';

CREATE TABLE login_attempt (
    id              BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    username        VARCHAR(60)      NOT NULL,
    user_id         BIGINT UNSIGNED  NULL,
    success         BOOLEAN          NOT NULL,
    failure_reason  VARCHAR(40)      NULL,
    client_ip       VARCHAR(45)      NULL,
    user_agent      VARCHAR(300)     NULL,
    attempted_at    DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    INDEX ix_login_attempt_username (username, attempted_at),
    INDEX ix_login_attempt_ip (client_ip, attempted_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Supervisor step-up approval for one specific POS action (BR-APR-03).
CREATE TABLE override_grant (
    id                   BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    grant_id             CHAR(36)         NOT NULL COMMENT 'Goes into the signed override token',
    action               VARCHAR(30)      NOT NULL,
    reference_type       VARCHAR(30)      NOT NULL COMMENT 'e.g. POS_BILL',
    reference_id         VARCHAR(60)      NOT NULL,
    location_id          BIGINT UNSIGNED  NOT NULL,
    requested_by_user_id BIGINT UNSIGNED  NOT NULL,
    approved_by_user_id  BIGINT UNSIGNED  NOT NULL,
    approved_value       DECIMAL(18,2)    NULL COMMENT 'Discount % or amount approved',
    reason_code          VARCHAR(30)      NOT NULL,
    issued_at            DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    expires_at           DATETIME(6)      NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_override_grant_grant_id UNIQUE (grant_id),
    CONSTRAINT fk_override_grant_requested FOREIGN KEY (requested_by_user_id) REFERENCES app_user (id),
    CONSTRAINT fk_override_grant_approved FOREIGN KEY (approved_by_user_id) REFERENCES app_user (id),
    CONSTRAINT ck_override_grant_action CHECK (action IN
        ('LINE_DISCOUNT','BILL_DISCOUNT','INVOICE_VOID','RETURN_WITHOUT_BILL','RETURN_OUTSIDE_WINDOW','CASH_REFUND_ABOVE_LIMIT')),
    CONSTRAINT ck_override_grant_sod CHECK (approved_by_user_id <> requested_by_user_id),
    CONSTRAINT ck_override_grant_expiry CHECK (expires_at > issued_at),
    INDEX ix_override_grant_reference (reference_type, reference_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Single-use consumption is enforced in sales-service (discount_override.override_grant_id unique)';
