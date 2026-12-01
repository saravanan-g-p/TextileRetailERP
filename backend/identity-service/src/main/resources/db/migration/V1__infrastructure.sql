-- =====================================================================
-- V1__infrastructure.sql
-- Standard infrastructure tables. Identical in every service schema.
-- Conventions: docs/database-design/01-conventions.md
-- =====================================================================

-- Transactional outbox: written in the same transaction as business rows,
-- published to Kafka by the relay (DEC-T08).
CREATE TABLE outbox_event (
    id              BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    event_id        CHAR(36)         NOT NULL COMMENT 'UUID, also the Kafka record id header',
    event_type      VARCHAR(100)     NOT NULL COMMENT 'e.g. sales.invoice-posted',
    event_version   SMALLINT UNSIGNED NOT NULL,
    topic           VARCHAR(150)     NOT NULL COMMENT 'e.g. tre.sales.invoice-posted.v1',
    message_key     VARCHAR(100)     NOT NULL COMMENT 'Kafka partition key',
    aggregate_type  VARCHAR(60)      NOT NULL,
    aggregate_id    VARCHAR(60)      NOT NULL,
    payload         JSON             NOT NULL COMMENT 'Full event envelope',
    status          VARCHAR(10)      NOT NULL DEFAULT 'PENDING',
    attempts        INT UNSIGNED     NOT NULL DEFAULT 0,
    last_error      VARCHAR(1000)    NULL,
    created_at      DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    sent_at         DATETIME(6)      NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_outbox_event_event_id UNIQUE (event_id),
    CONSTRAINT ck_outbox_event_status CHECK (status IN ('PENDING','SENT','FAILED')),
    INDEX ix_outbox_event_status_id (status, id),
    INDEX ix_outbox_event_created_at (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Transactional outbox (DEC-T08)';

-- Idempotent consumer bookkeeping: insert in the same transaction as the effect.
CREATE TABLE processed_event (
    consumer_name   VARCHAR(100)     NOT NULL,
    event_id        CHAR(36)         NOT NULL,
    event_type      VARCHAR(100)     NOT NULL,
    processed_at    DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (consumer_name, event_id),
    INDEX ix_processed_event_processed_at (processed_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Duplicate-delivery guard for Kafka consumers';

-- Idempotency-Key storage for command endpoints (DEC-T15).
CREATE TABLE idempotency_record (
    id              BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    idem_key        CHAR(36)         NOT NULL COMMENT 'Idempotency-Key header (UUID)',
    operation       VARCHAR(100)     NOT NULL COMMENT 'e.g. POST /v1/reservations',
    request_hash    CHAR(64)         NOT NULL COMMENT 'SHA-256 of canonical request body; mismatch => 422',
    actor_id        VARCHAR(64)      NOT NULL,
    status          VARCHAR(12)      NOT NULL,
    response_status SMALLINT UNSIGNED NULL,
    response_body   JSON             NULL,
    resource_type   VARCHAR(60)      NULL,
    resource_id     VARCHAR(60)      NULL,
    created_at      DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    expires_at      DATETIME(6)      NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_idempotency_record_key_op UNIQUE (idem_key, operation),
    CONSTRAINT ck_idempotency_record_status CHECK (status IN ('IN_PROGRESS','COMPLETED')),
    INDEX ix_idempotency_record_expires_at (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Replay store for Idempotency-Key (24 h default)';

-- Business audit trail. Insert-only: enforced by triggers below.
CREATE TABLE audit_log (
    id              BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    occurred_at     DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    actor_type      VARCHAR(10)      NOT NULL,
    actor_id        VARCHAR(64)      NOT NULL,
    action          VARCHAR(80)      NOT NULL COMMENT 'e.g. PO_APPROVED, DISCOUNT_OVERRIDE',
    entity_type     VARCHAR(60)      NOT NULL,
    entity_id       VARCHAR(60)      NOT NULL,
    location_id     BIGINT UNSIGNED  NULL,
    reason_code     VARCHAR(30)      NULL,
    reason_text     VARCHAR(500)     NULL,
    changes         JSON             NULL COMMENT 'Changed fields only: {"field":[old,new]}',
    correlation_id  VARCHAR(64)      NULL,
    client_ip       VARCHAR(45)      NULL,
    PRIMARY KEY (id),
    CONSTRAINT ck_audit_log_actor_type CHECK (actor_type IN ('USER','SYSTEM','SERVICE')),
    INDEX ix_audit_log_entity (entity_type, entity_id),
    INDEX ix_audit_log_actor (actor_id, occurred_at),
    INDEX ix_audit_log_occurred_at (occurred_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Insert-only audit trail';

DELIMITER $$
CREATE TRIGGER trg_audit_log_no_update BEFORE UPDATE ON audit_log
FOR EACH ROW BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'audit_log is insert-only';
END$$
CREATE TRIGGER trg_audit_log_no_delete BEFORE DELETE ON audit_log
FOR EACH ROW BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'audit_log is insert-only';
END$$
DELIMITER ;
