-- =====================================================================
-- inventory-service  ·  schema tre_inventory  ·  V3__inventory.sql
-- Stock ledger (source of truth), balances (projection), reservations,
-- fabric rolls, average cost, transfers, adjustments, stock counts.
--
-- Zones (BR-INV-04): SALEABLE, QC_HOLD, DAMAGED, REJECTED, RETURNS,
-- REMNANT, DISCREPANCY, WIP (R2). In transit and discrepancy are also
-- virtual LOCATIONS from organization-service (VIRTUAL_IN_TRANSIT,
-- VIRTUAL_DISCREPANCY), so stock in them is never available anywhere.
--
-- Locking rule (DEC-T14): a posting locks stock_balance rows (and
-- fabric_roll rows) with SELECT ... FOR UPDATE in ascending
-- (variant_id, location_id, zone) order, then inserts ledger rows and
-- updates the locked rows in the same transaction.
-- =====================================================================

-- Copy of catalog-service variants, minimal fields only (catalog.variant-changed.v1).
CREATE TABLE ref_variant (
    variant_id       BIGINT UNSIGNED  NOT NULL,
    product_id       BIGINT UNSIGNED  NOT NULL,
    sku_code         VARCHAR(40)      NOT NULL,
    stock_uom_code   VARCHAR(10)      NOT NULL,
    uom_decimals     TINYINT UNSIGNED NOT NULL,
    tracking_type    VARCHAR(10)      NOT NULL,
    category_code    VARCHAR(30)      NOT NULL,
    active           BOOLEAN          NOT NULL,
    source_event_id  CHAR(36)         NULL,
    refreshed_at     DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (variant_id),
    CONSTRAINT uk_ref_variant_sku UNIQUE (sku_code),
    CONSTRAINT ck_ref_variant_tracking CHECK (tracking_type IN ('PIECE','ROLL'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE fabric_roll (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    roll_barcode     VARCHAR(48)      NOT NULL COMMENT 'RG... from GRN, RC... for child rolls',
    variant_id       BIGINT UNSIGNED  NOT NULL,
    parent_roll_id   BIGINT UNSIGNED  NULL,
    source_type      VARCHAR(12)      NOT NULL,
    source_doc_id    BIGINT UNSIGNED  NOT NULL,
    location_id      BIGINT UNSIGNED  NOT NULL COMMENT 'Current location (may be the in-transit virtual location)',
    zone             VARCHAR(12)      NOT NULL,
    original_length  DECIMAL(10,3)    NOT NULL,
    remaining_length DECIMAL(10,3)    NOT NULL,
    reserved_length  DECIMAL(10,3)    NOT NULL DEFAULT 0.000,
    available_length DECIMAL(10,3)    GENERATED ALWAYS AS (remaining_length - reserved_length) STORED,
    unit_cost        DECIMAL(18,4)    NOT NULL COMMENT 'Cost per meter at receipt (informational; valuation uses item_cost)',
    status           VARCHAR(10)      NOT NULL DEFAULT 'ACTIVE',
    received_at      DATETIME(6)      NOT NULL,
    created_at       DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at       DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    version          INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_fabric_roll_barcode UNIQUE (roll_barcode),
    CONSTRAINT fk_fabric_roll_parent FOREIGN KEY (parent_roll_id) REFERENCES fabric_roll (id),
    CONSTRAINT fk_fabric_roll_variant FOREIGN KEY (variant_id) REFERENCES ref_variant (variant_id),
    CONSTRAINT ck_fabric_roll_source CHECK (source_type IN ('GRN','SPLIT','PRODUCTION','ADJUSTMENT','RETURN')),
    CONSTRAINT ck_fabric_roll_lengths CHECK (original_length > 0 AND remaining_length >= 0
        AND reserved_length >= 0 AND reserved_length <= remaining_length AND remaining_length <= original_length),
    CONSTRAINT ck_fabric_roll_status CHECK (status IN ('ACTIVE','REMNANT','CLOSED')),
    CONSTRAINT ck_fabric_roll_closed CHECK (status <> 'CLOSED' OR remaining_length = 0),
    CONSTRAINT ck_fabric_roll_prefix CHECK (roll_barcode LIKE 'RG%' OR roll_barcode LIKE 'RC%'),
    CONSTRAINT ck_fabric_roll_zone CHECK (zone IN ('SALEABLE','QC_HOLD','DAMAGED','REJECTED','RETURNS','REMNANT','DISCREPANCY','WIP')),
    INDEX ix_fabric_roll_lookup (variant_id, location_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Roll-level fabric stock; remaining_length is proven by the ledger';

-- THE source of truth. Insert-only (triggers below). One row = one movement
-- of a positive quantity from (location, zone) to (location, zone).
CREATE TABLE stock_ledger (
    id                    BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    movement_type         VARCHAR(25)      NOT NULL,
    variant_id            BIGINT UNSIGNED  NOT NULL,
    roll_id               BIGINT UNSIGNED  NULL,
    quantity              DECIMAL(15,3)    NOT NULL COMMENT 'Always positive, in stock UOM',
    stock_uom_code        VARCHAR(10)      NOT NULL,
    txn_uom_code          VARCHAR(10)      NOT NULL COMMENT 'Unit on the source document',
    txn_qty               DECIMAL(15,3)    NOT NULL,
    conversion_factor     DECIMAL(18,6)    NOT NULL,
    from_location_id      BIGINT UNSIGNED  NULL COMMENT 'NULL = stock enters the business (GRN, gain)',
    from_zone             VARCHAR(12)      NULL,
    to_location_id        BIGINT UNSIGNED  NULL COMMENT 'NULL = stock leaves the business (sale, vendor return, loss)',
    to_zone               VARCHAR(12)      NULL,
    unit_cost             DECIMAL(18,4)    NOT NULL,
    total_value           DECIMAL(18,2)    NOT NULL,
    source_service        VARCHAR(30)      NOT NULL,
    source_doc_type       VARCHAR(30)      NOT NULL,
    source_doc_id         BIGINT UNSIGNED  NOT NULL,
    source_doc_number     VARCHAR(30)      NOT NULL,
    source_line_id        BIGINT UNSIGNED  NOT NULL,
    source_line_seq       SMALLINT UNSIGNED NOT NULL DEFAULT 0 COMMENT 'Distinguishes rolls on one source line',
    reversal_of_ledger_id BIGINT UNSIGNED  NULL,
    business_date         DATE             NOT NULL COMMENT 'Asia/Kolkata business date',
    posted_at             DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT 'UTC',
    actor_type            VARCHAR(10)      NOT NULL,
    actor_id              VARCHAR(64)      NOT NULL,
    event_id              CHAR(36)         NULL COMMENT 'Kafka event that caused it, if any',
    correlation_id        VARCHAR(64)      NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_stock_ledger_source UNIQUE (source_doc_type, source_line_id, movement_type, source_line_seq),
    CONSTRAINT uk_stock_ledger_reversal UNIQUE (reversal_of_ledger_id),
    CONSTRAINT fk_stock_ledger_roll FOREIGN KEY (roll_id) REFERENCES fabric_roll (id),
    CONSTRAINT fk_stock_ledger_reversal FOREIGN KEY (reversal_of_ledger_id) REFERENCES stock_ledger (id),
    CONSTRAINT fk_stock_ledger_variant FOREIGN KEY (variant_id) REFERENCES ref_variant (variant_id),
    CONSTRAINT ck_stock_ledger_type CHECK (movement_type IN (
        'GRN_RECEIPT','QC_ACCEPT','QC_REJECT','SALE_ISSUE','SALE_RETURN','SALE_VOID_RETURN','VENDOR_RETURN',
        'TRANSFER_DISPATCH','TRANSFER_RECEIPT','TRANSFER_SHORT','TRANSFER_DAMAGED','TRANSFER_EXCESS',
        'DISCREPANCY_FOUND','DISCREPANCY_WRITE_OFF','ADJUSTMENT_IN','ADJUSTMENT_OUT','COUNT_GAIN','COUNT_LOSS',
        'ZONE_MOVE','ROLL_SPLIT_OUT','ROLL_SPLIT_IN','REVERSAL','PRODUCTION_ISSUE','PRODUCTION_RETURN','PRODUCTION_RECEIPT')),
    CONSTRAINT ck_stock_ledger_qty CHECK (quantity > 0 AND txn_qty > 0 AND conversion_factor > 0),
    CONSTRAINT ck_stock_ledger_sides CHECK (from_location_id IS NOT NULL OR to_location_id IS NOT NULL),
    CONSTRAINT ck_stock_ledger_from_pair CHECK ((from_location_id IS NULL) = (from_zone IS NULL)),
    CONSTRAINT ck_stock_ledger_to_pair CHECK ((to_location_id IS NULL) = (to_zone IS NULL)),
    CONSTRAINT ck_stock_ledger_not_same CHECK (NOT (from_location_id <=> to_location_id AND from_zone <=> to_zone)),
    CONSTRAINT ck_stock_ledger_reversal CHECK ((movement_type = 'REVERSAL') = (reversal_of_ledger_id IS NOT NULL)),
    CONSTRAINT ck_stock_ledger_cost CHECK (unit_cost >= 0),
    CONSTRAINT ck_stock_ledger_actor CHECK (actor_type IN ('USER','SYSTEM','SERVICE')),
    INDEX ix_stock_ledger_variant_loc (variant_id, to_location_id, posted_at),
    INDEX ix_stock_ledger_variant_from (variant_id, from_location_id, posted_at),
    INDEX ix_stock_ledger_doc (source_doc_type, source_doc_id),
    INDEX ix_stock_ledger_business_date (business_date),
    INDEX ix_stock_ledger_roll (roll_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Auditable source of truth for stock (BR-INV-01). Insert-only.';

DELIMITER $$
CREATE TRIGGER trg_stock_ledger_no_update BEFORE UPDATE ON stock_ledger
FOR EACH ROW BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'stock_ledger is insert-only; post a REVERSAL instead';
END$$
CREATE TRIGGER trg_stock_ledger_no_delete BEFORE DELETE ON stock_ledger
FOR EACH ROW BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'stock_ledger is insert-only; post a REVERSAL instead';
END$$
DELIMITER ;

-- Projection of the ledger per variant x location x zone, maintained in the
-- same transaction as the ledger. CHECKs make overselling impossible even if
-- application code has a bug (BR-INV-02: negative stock not supported in R1).
CREATE TABLE stock_balance (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    variant_id       BIGINT UNSIGNED  NOT NULL,
    location_id      BIGINT UNSIGNED  NOT NULL,
    zone             VARCHAR(12)      NOT NULL,
    on_hand_qty      DECIMAL(15,3)    NOT NULL DEFAULT 0.000,
    reserved_qty     DECIMAL(15,3)    NOT NULL DEFAULT 0.000,
    available_qty    DECIMAL(15,3)    GENERATED ALWAYS AS (on_hand_qty - reserved_qty) STORED,
    last_ledger_id   BIGINT UNSIGNED  NULL,
    updated_at       DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    version          INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_stock_balance UNIQUE (variant_id, location_id, zone),
    CONSTRAINT fk_stock_balance_variant FOREIGN KEY (variant_id) REFERENCES ref_variant (variant_id),
    CONSTRAINT ck_stock_balance_non_negative CHECK (on_hand_qty >= 0 AND reserved_qty >= 0 AND reserved_qty <= on_hand_qty),
    CONSTRAINT ck_stock_balance_zone CHECK (zone IN ('SALEABLE','QC_HOLD','DAMAGED','REJECTED','RETURNS','REMNANT','DISCREPANCY','WIP')),
    INDEX ix_stock_balance_location (location_id, zone)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Controlled projection of stock_ledger; rebuilt and compared nightly';

CREATE TABLE stock_reservation (
    id                   BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    source_service       VARCHAR(30)      NOT NULL,
    source_ref_type      VARCHAR(30)      NOT NULL COMMENT 'POS_BILL_LINE, TRANSFER_LINE, PURCHASE_RETURN_LINE',
    source_ref_id        VARCHAR(60)      NOT NULL,
    variant_id           BIGINT UNSIGNED  NOT NULL,
    location_id          BIGINT UNSIGNED  NOT NULL,
    zone                 VARCHAR(12)      NOT NULL DEFAULT 'SALEABLE',
    roll_id              BIGINT UNSIGNED  NULL,
    quantity             DECIMAL(15,3)    NOT NULL,
    status               VARCHAR(10)      NOT NULL DEFAULT 'ACTIVE',
    expires_at           DATETIME(6)      NOT NULL,
    consumed_ledger_id   BIGINT UNSIGNED  NULL,
    released_at          DATETIME(6)      NULL,
    release_reason       VARCHAR(30)      NULL,
    created_at           DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by           VARCHAR(64)      NOT NULL,
    updated_at           DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    version              INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_stock_reservation_source UNIQUE (source_service, source_ref_type, source_ref_id),
    CONSTRAINT fk_stock_reservation_roll FOREIGN KEY (roll_id) REFERENCES fabric_roll (id),
    CONSTRAINT fk_stock_reservation_ledger FOREIGN KEY (consumed_ledger_id) REFERENCES stock_ledger (id),
    CONSTRAINT ck_stock_reservation_qty CHECK (quantity > 0),
    CONSTRAINT ck_stock_reservation_status CHECK (status IN ('ACTIVE','CONSUMED','RELEASED','EXPIRED')),
    CONSTRAINT ck_stock_reservation_consumed CHECK ((status = 'CONSUMED') = (consumed_ledger_id IS NOT NULL)),
    INDEX ix_stock_reservation_expiry (status, expires_at),
    INDEX ix_stock_reservation_stock (variant_id, location_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='BR-INV-03; reserved_qty in stock_balance = sum of ACTIVE rows';

-- Moving weighted average cost, organization-wide per variant (BR-INV-05).
CREATE TABLE item_cost (
    variant_id       BIGINT UNSIGNED  NOT NULL,
    avg_unit_cost    DECIMAL(18,4)    NOT NULL,
    valued_qty       DECIMAL(15,3)    NOT NULL COMMENT 'Total qty across all locations/zones incl. in transit',
    valued_amount    DECIMAL(18,2)    NOT NULL,
    last_ledger_id   BIGINT UNSIGNED  NOT NULL,
    updated_at       DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    version          INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (variant_id),
    CONSTRAINT fk_item_cost_variant FOREIGN KEY (variant_id) REFERENCES ref_variant (variant_id),
    CONSTRAINT ck_item_cost_values CHECK (avg_unit_cost >= 0 AND valued_qty >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE cost_history (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    variant_id       BIGINT UNSIGNED  NOT NULL,
    ledger_id        BIGINT UNSIGNED  NOT NULL,
    old_avg_cost     DECIMAL(18,4)    NOT NULL,
    new_avg_cost     DECIMAL(18,4)    NOT NULL,
    qty_in           DECIMAL(15,3)    NOT NULL,
    value_in         DECIMAL(18,2)    NOT NULL,
    cause            VARCHAR(30)      NOT NULL COMMENT 'GRN_RECEIPT, LANDED_COST, PRICE_VARIANCE, PRODUCTION_RECEIPT',
    changed_at       DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_cost_history_ledger FOREIGN KEY (ledger_id) REFERENCES stock_ledger (id),
    INDEX ix_cost_history_variant (variant_id, changed_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------- transfers
CREATE TABLE transfer_request (
    id                 BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    request_number     VARCHAR(16)      NOT NULL,
    fy_code            CHAR(4)          NOT NULL,
    requesting_location_id BIGINT UNSIGNED NOT NULL COMMENT 'Branch asking for stock',
    supplying_location_id  BIGINT UNSIGNED NOT NULL COMMENT 'Usually CW',
    required_by_date   DATE             NULL,
    status             VARCHAR(20)      NOT NULL DEFAULT 'DRAFT',
    remarks            VARCHAR(1000)    NULL,
    submitted_at       DATETIME(6)      NULL,
    decided_by         VARCHAR(64)      NULL,
    decided_at         DATETIME(6)      NULL,
    reject_reason      VARCHAR(500)     NULL,
    created_at         DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by         VARCHAR(64)      NOT NULL,
    updated_at         DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    updated_by         VARCHAR(64)      NOT NULL,
    version            INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_transfer_request_number UNIQUE (request_number),
    CONSTRAINT ck_transfer_request_locations CHECK (requesting_location_id <> supplying_location_id),
    CONSTRAINT ck_transfer_request_status CHECK (status IN
        ('DRAFT','SUBMITTED','APPROVED','PARTIALLY_APPROVED','REJECTED','CANCELLED','FULFILLED')),
    CONSTRAINT ck_transfer_request_sod CHECK (decided_by IS NULL OR decided_by <> created_by),
    INDEX ix_transfer_request_status (supplying_location_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE transfer_request_line (
    id                  BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    transfer_request_id BIGINT UNSIGNED  NOT NULL,
    line_no             SMALLINT UNSIGNED NOT NULL,
    variant_id          BIGINT UNSIGNED  NOT NULL,
    requested_qty       DECIMAL(15,3)    NOT NULL,
    approved_qty        DECIMAL(15,3)    NULL,
    remarks             VARCHAR(300)     NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_transfer_request_line UNIQUE (transfer_request_id, line_no),
    CONSTRAINT fk_transfer_request_line_req FOREIGN KEY (transfer_request_id) REFERENCES transfer_request (id),
    CONSTRAINT fk_transfer_request_line_variant FOREIGN KEY (variant_id) REFERENCES ref_variant (variant_id),
    CONSTRAINT ck_transfer_request_line_qty CHECK (requested_qty > 0 AND (approved_qty IS NULL OR approved_qty BETWEEN 0 AND requested_qty))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE transfer_order (
    id                     BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    transfer_number        VARCHAR(16)      NOT NULL,
    fy_code                CHAR(4)          NOT NULL,
    transfer_request_id    BIGINT UNSIGNED  NULL,
    from_location_id       BIGINT UNSIGNED  NOT NULL,
    to_location_id         BIGINT UNSIGNED  NOT NULL,
    transit_location_id    BIGINT UNSIGNED  NOT NULL COMMENT 'VIRTUAL_IN_TRANSIT location',
    return_of_transfer_id  BIGINT UNSIGNED  NULL COMMENT 'Set when this transfer returns goods of another (BR-TRF-02)',
    status                 VARCHAR(30)      NOT NULL DEFAULT 'APPROVED',
    expected_arrival_date  DATE             NULL,
    approved_by            VARCHAR(64)      NOT NULL,
    approved_at            DATETIME(6)      NOT NULL,
    cancelled_at           DATETIME(6)      NULL,
    cancel_reason_code     VARCHAR(30)      NULL,
    reconciled_at          DATETIME(6)      NULL,
    created_at             DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by             VARCHAR(64)      NOT NULL,
    updated_at             DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    updated_by             VARCHAR(64)      NOT NULL,
    version                INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_transfer_order_number UNIQUE (transfer_number),
    CONSTRAINT fk_transfer_order_request FOREIGN KEY (transfer_request_id) REFERENCES transfer_request (id),
    CONSTRAINT fk_transfer_order_return FOREIGN KEY (return_of_transfer_id) REFERENCES transfer_order (id),
    CONSTRAINT ck_transfer_order_locations CHECK (from_location_id <> to_location_id
        AND transit_location_id <> from_location_id AND transit_location_id <> to_location_id),
    CONSTRAINT ck_transfer_order_status CHECK (status IN ('APPROVED','PICKING','PARTIALLY_DISPATCHED','DISPATCHED',
        'RECEIVED','RECEIVED_WITH_DISCREPANCY','RECONCILED','CANCELLED')),
    INDEX ix_transfer_order_from (from_location_id, status),
    INDEX ix_transfer_order_to (to_location_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE transfer_order_line (
    id                 BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    transfer_order_id  BIGINT UNSIGNED  NOT NULL,
    line_no            SMALLINT UNSIGNED NOT NULL,
    variant_id         BIGINT UNSIGNED  NOT NULL,
    ordered_qty        DECIMAL(15,3)    NOT NULL,
    picked_qty         DECIMAL(15,3)    NOT NULL DEFAULT 0.000,
    dispatched_qty     DECIMAL(15,3)    NOT NULL DEFAULT 0.000,
    short_closed_qty   DECIMAL(15,3)    NOT NULL DEFAULT 0.000,
    reservation_id     BIGINT UNSIGNED  NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_transfer_order_line UNIQUE (transfer_order_id, line_no),
    CONSTRAINT fk_transfer_order_line_order FOREIGN KEY (transfer_order_id) REFERENCES transfer_order (id),
    CONSTRAINT fk_transfer_order_line_variant FOREIGN KEY (variant_id) REFERENCES ref_variant (variant_id),
    CONSTRAINT fk_transfer_order_line_resv FOREIGN KEY (reservation_id) REFERENCES stock_reservation (id),
    CONSTRAINT ck_transfer_order_line_qty CHECK (ordered_qty > 0 AND picked_qty >= 0 AND dispatched_qty >= 0
        AND dispatched_qty + short_closed_qty <= ordered_qty)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- One dispatch = one delivery challan. Partial dispatch = several dispatches.
CREATE TABLE transfer_dispatch (
    id                 BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    dispatch_number    VARCHAR(16)      NOT NULL COMMENT 'Delivery challan number',
    transfer_order_id  BIGINT UNSIGNED  NOT NULL,
    dispatched_at      DATETIME(6)      NOT NULL,
    dispatched_by      VARCHAR(64)      NOT NULL,
    vehicle_no         VARCHAR(20)      NULL,
    carrier_name       VARCHAR(120)     NULL,
    package_count      SMALLINT UNSIGNED NULL,
    total_value        DECIMAL(18,2)    NOT NULL COMMENT 'At cost; shown on challan',
    status             VARCHAR(30)      NOT NULL DEFAULT 'IN_TRANSIT',
    PRIMARY KEY (id),
    CONSTRAINT uk_transfer_dispatch_number UNIQUE (dispatch_number),
    CONSTRAINT fk_transfer_dispatch_order FOREIGN KEY (transfer_order_id) REFERENCES transfer_order (id),
    CONSTRAINT ck_transfer_dispatch_status CHECK (status IN ('IN_TRANSIT','RECEIVED','RECEIVED_WITH_DISCREPANCY'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE transfer_dispatch_line (
    id                     BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    transfer_dispatch_id   BIGINT UNSIGNED  NOT NULL,
    transfer_order_line_id BIGINT UNSIGNED  NOT NULL,
    variant_id             BIGINT UNSIGNED  NOT NULL,
    roll_id                BIGINT UNSIGNED  NULL,
    quantity               DECIMAL(15,3)    NOT NULL,
    unit_cost              DECIMAL(18,4)    NOT NULL,
    roll_key               BIGINT UNSIGNED  GENERATED ALWAYS AS (IFNULL(roll_id, 0)) STORED,
    PRIMARY KEY (id),
    CONSTRAINT uk_transfer_dispatch_line UNIQUE (transfer_dispatch_id, transfer_order_line_id, roll_key),
    CONSTRAINT fk_transfer_dispatch_line_disp FOREIGN KEY (transfer_dispatch_id) REFERENCES transfer_dispatch (id),
    CONSTRAINT fk_transfer_dispatch_line_tol FOREIGN KEY (transfer_order_line_id) REFERENCES transfer_order_line (id),
    CONSTRAINT fk_transfer_dispatch_line_roll FOREIGN KEY (roll_id) REFERENCES fabric_roll (id),
    CONSTRAINT ck_transfer_dispatch_line_qty CHECK (quantity > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE transfer_receipt (
    id                   BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    receipt_number       VARCHAR(16)      NOT NULL,
    transfer_dispatch_id BIGINT UNSIGNED  NOT NULL,
    received_at          DATETIME(6)      NOT NULL,
    received_by          VARCHAR(64)      NOT NULL,
    remarks              VARCHAR(1000)    NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_transfer_receipt_number UNIQUE (receipt_number),
    CONSTRAINT uk_transfer_receipt_dispatch UNIQUE (transfer_dispatch_id),
    CONSTRAINT fk_transfer_receipt_dispatch FOREIGN KEY (transfer_dispatch_id) REFERENCES transfer_dispatch (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='One receipt per dispatch; anything not received is SHORT, late arrivals use DISCREPANCY_FOUND';

CREATE TABLE transfer_receipt_line (
    id                        BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    transfer_receipt_id       BIGINT UNSIGNED  NOT NULL,
    transfer_dispatch_line_id BIGINT UNSIGNED  NOT NULL,
    dispatched_qty            DECIMAL(15,3)    NOT NULL COMMENT 'Copied from dispatch line for the check below',
    received_good_qty         DECIMAL(15,3)    NOT NULL,
    received_damaged_qty      DECIMAL(15,3)    NOT NULL DEFAULT 0.000,
    short_qty                 DECIMAL(15,3)    NOT NULL DEFAULT 0.000,
    excess_qty                DECIMAL(15,3)    NOT NULL DEFAULT 0.000,
    PRIMARY KEY (id),
    CONSTRAINT uk_transfer_receipt_line UNIQUE (transfer_dispatch_line_id),
    CONSTRAINT fk_transfer_receipt_line_rcpt FOREIGN KEY (transfer_receipt_id) REFERENCES transfer_receipt (id),
    CONSTRAINT fk_transfer_receipt_line_disp FOREIGN KEY (transfer_dispatch_line_id) REFERENCES transfer_dispatch_line (id),
    CONSTRAINT ck_transfer_receipt_line_non_neg CHECK (received_good_qty >= 0 AND received_damaged_qty >= 0
        AND short_qty >= 0 AND excess_qty >= 0),
    CONSTRAINT ck_transfer_receipt_line_balance CHECK (
        received_good_qty + received_damaged_qty + short_qty - excess_qty = dispatched_qty)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE transfer_discrepancy (
    id                       BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    transfer_receipt_line_id BIGINT UNSIGNED  NOT NULL,
    discrepancy_type         VARCHAR(10)      NOT NULL,
    quantity                 DECIMAL(15,3)    NOT NULL,
    value_at_cost            DECIMAL(18,2)    NOT NULL,
    status                   VARCHAR(20)      NOT NULL DEFAULT 'OPEN',
    resolution_reason_code   VARCHAR(30)      NULL,
    resolution_note          VARCHAR(500)     NULL,
    recorded_by              VARCHAR(64)      NOT NULL,
    recorded_at              DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    resolved_by              VARCHAR(64)      NULL,
    resolved_at              DATETIME(6)      NULL,
    version                  INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_transfer_discrepancy UNIQUE (transfer_receipt_line_id, discrepancy_type),
    CONSTRAINT fk_transfer_discrepancy_line FOREIGN KEY (transfer_receipt_line_id) REFERENCES transfer_receipt_line (id),
    CONSTRAINT ck_transfer_discrepancy_type CHECK (discrepancy_type IN ('SHORT','DAMAGED','EXCESS')),
    CONSTRAINT ck_transfer_discrepancy_status CHECK (status IN
        ('OPEN','FOUND_AT_SOURCE','FOUND_AT_DESTINATION','WRITTEN_OFF','CARRIER_CLAIM','ACCEPTED')),
    CONSTRAINT ck_transfer_discrepancy_qty CHECK (quantity > 0),
    CONSTRAINT ck_transfer_discrepancy_sod CHECK (resolved_by IS NULL OR resolved_by <> recorded_by),
    CONSTRAINT ck_transfer_discrepancy_resolved CHECK (status = 'OPEN' OR (resolved_by IS NOT NULL AND resolution_reason_code IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='BR-TRF-03';

-- -------------------------------------------------------------- adjustments
CREATE TABLE stock_adjustment (
    id                 BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    adjustment_number  VARCHAR(16)      NOT NULL,
    fy_code            CHAR(4)          NOT NULL,
    location_id        BIGINT UNSIGNED  NOT NULL,
    reason_code        VARCHAR(30)      NOT NULL,
    reason_text        VARCHAR(500)     NULL,
    status             VARCHAR(20)      NOT NULL DEFAULT 'DRAFT',
    net_value          DECIMAL(18,2)    NOT NULL DEFAULT 0.00,
    requested_by       VARCHAR(64)      NOT NULL,
    approved_by        VARCHAR(64)      NULL,
    approved_at        DATETIME(6)      NULL,
    posted_at          DATETIME(6)      NULL,
    created_at         DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at         DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    version            INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_stock_adjustment_number UNIQUE (adjustment_number),
    CONSTRAINT ck_stock_adjustment_status CHECK (status IN ('DRAFT','PENDING_APPROVAL','APPROVED','POSTED','REJECTED')),
    CONSTRAINT ck_stock_adjustment_sod CHECK (approved_by IS NULL OR approved_by <> requested_by),
    CONSTRAINT ck_stock_adjustment_posted CHECK (status <> 'POSTED' OR approved_by IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE stock_adjustment_line (
    id                  BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    stock_adjustment_id BIGINT UNSIGNED  NOT NULL,
    line_no             SMALLINT UNSIGNED NOT NULL,
    variant_id          BIGINT UNSIGNED  NOT NULL,
    roll_id             BIGINT UNSIGNED  NULL,
    zone                VARCHAR(12)      NOT NULL,
    direction           VARCHAR(3)       NOT NULL,
    quantity            DECIMAL(15,3)    NOT NULL,
    unit_cost           DECIMAL(18,4)    NOT NULL,
    line_value          DECIMAL(18,2)    NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_stock_adjustment_line UNIQUE (stock_adjustment_id, line_no),
    CONSTRAINT fk_stock_adjustment_line_adj FOREIGN KEY (stock_adjustment_id) REFERENCES stock_adjustment (id),
    CONSTRAINT fk_stock_adjustment_line_roll FOREIGN KEY (roll_id) REFERENCES fabric_roll (id),
    CONSTRAINT fk_stock_adjustment_line_variant FOREIGN KEY (variant_id) REFERENCES ref_variant (variant_id),
    CONSTRAINT ck_stock_adjustment_line_dir CHECK (direction IN ('IN','OUT')),
    CONSTRAINT ck_stock_adjustment_line_qty CHECK (quantity > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Stock count: system qty is captured at freeze; movements after freeze are
-- added back when computing variance, so selling can continue during a count.
CREATE TABLE stock_count (
    id                 BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    count_number       VARCHAR(16)      NOT NULL,
    fy_code            CHAR(4)          NOT NULL,
    location_id        BIGINT UNSIGNED  NOT NULL,
    count_type         VARCHAR(10)      NOT NULL,
    scope_filter       JSON             NULL COMMENT 'Categories / zones included for cycle counts',
    status             VARCHAR(12)      NOT NULL DEFAULT 'DRAFT',
    frozen_at          DATETIME(6)      NULL,
    freeze_ledger_id   BIGINT UNSIGNED  NULL COMMENT 'Highest ledger id at freeze',
    submitted_by       VARCHAR(64)      NULL,
    approved_by        VARCHAR(64)      NULL,
    approved_at        DATETIME(6)      NULL,
    posted_at          DATETIME(6)      NULL,
    created_at         DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by         VARCHAR(64)      NOT NULL,
    version            INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_stock_count_number UNIQUE (count_number),
    CONSTRAINT ck_stock_count_type CHECK (count_type IN ('FULL','CYCLE')),
    CONSTRAINT ck_stock_count_status CHECK (status IN ('DRAFT','FROZEN','SUBMITTED','APPROVED','POSTED','CANCELLED')),
    CONSTRAINT ck_stock_count_sod CHECK (approved_by IS NULL OR approved_by <> submitted_by)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE stock_count_line (
    id                 BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    stock_count_id     BIGINT UNSIGNED  NOT NULL,
    variant_id         BIGINT UNSIGNED  NOT NULL,
    roll_id            BIGINT UNSIGNED  NULL,
    zone               VARCHAR(12)      NOT NULL,
    system_qty_at_freeze DECIMAL(15,3)  NOT NULL,
    movements_after_freeze DECIMAL(15,3) NOT NULL DEFAULT 0.000,
    counted_qty        DECIMAL(15,3)    NULL,
    variance_qty       DECIMAL(15,3)    GENERATED ALWAYS AS (counted_qty - (system_qty_at_freeze + movements_after_freeze)) STORED,
    unit_cost          DECIMAL(18,4)    NOT NULL,
    counted_by         VARCHAR(64)      NULL,
    counted_at         DATETIME(6)      NULL,
    roll_key           BIGINT UNSIGNED  GENERATED ALWAYS AS (IFNULL(roll_id, 0)) STORED,
    PRIMARY KEY (id),
    CONSTRAINT uk_stock_count_line UNIQUE (stock_count_id, variant_id, zone, roll_key),
    CONSTRAINT fk_stock_count_line_count FOREIGN KEY (stock_count_id) REFERENCES stock_count (id),
    CONSTRAINT fk_stock_count_line_roll FOREIGN KEY (roll_id) REFERENCES fabric_roll (id),
    CONSTRAINT fk_stock_count_line_variant FOREIGN KEY (variant_id) REFERENCES ref_variant (variant_id),
    CONSTRAINT ck_stock_count_line_qty CHECK (system_qty_at_freeze >= 0 AND (counted_qty IS NULL OR counted_qty >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
