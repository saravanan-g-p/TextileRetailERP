-- =====================================================================
-- sales-service  ·  schema tre_sales  ·  V3__sales.sql
-- Customers, payment methods, terminals, shifts and cash, POS bills
-- (drafts), sales invoices with GST lines, tenders, discount overrides,
-- returns/exchanges, credit notes.
-- =====================================================================

CREATE TABLE customer (
    id                 BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    mobile             VARCHAR(15)      NULL COMMENT 'Lookup key at POS; E.164 without +, e.g. 919876543210',
    name               VARCHAR(150)     NULL,
    email              VARCHAR(160)     NULL,
    gstin              CHAR(15)         NULL COMMENT 'Present => B2B invoices',
    legal_name         VARCHAR(200)     NULL,
    state_code         CHAR(2)          NULL,
    address_line1      VARCHAR(200)     NULL,
    city               VARCHAR(80)      NULL,
    pincode            CHAR(6)          NULL,
    marketing_consent  BOOLEAN          NOT NULL DEFAULT FALSE,
    consent_at         DATETIME(6)      NULL,
    created_at         DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by         VARCHAR(64)      NOT NULL,
    updated_at         DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    updated_by         VARCHAR(64)      NOT NULL,
    version            INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_customer_mobile UNIQUE (mobile),
    CONSTRAINT uk_customer_gstin UNIQUE (gstin),
    CONSTRAINT ck_customer_mobile CHECK (mobile IS NULL OR REGEXP_LIKE(mobile, '^[0-9]{10,15}$')),
    CONSTRAINT ck_customer_gstin CHECK (gstin IS NULL OR
        (REGEXP_LIKE(gstin, '^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$', 'c') AND legal_name IS NOT NULL AND LEFT(gstin, 2) = state_code)),
    CONSTRAINT ck_customer_identified CHECK (mobile IS NOT NULL OR gstin IS NOT NULL),
    CONSTRAINT ck_customer_consent CHECK (marketing_consent = FALSE OR consent_at IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Walk-in sales need no customer row (customer_id NULL on invoice)';

CREATE TABLE payment_method (
    id                 BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    code               VARCHAR(20)      NOT NULL COMMENT 'CASH, CARD, UPI, CREDIT_NOTE, ...',
    name               VARCHAR(60)      NOT NULL,
    is_cash            BOOLEAN          NOT NULL DEFAULT FALSE,
    requires_reference BOOLEAN          NOT NULL DEFAULT FALSE COMMENT 'BR-POS-04 card/UPI reference mandatory',
    allows_refund      BOOLEAN          NOT NULL DEFAULT TRUE,
    sort_order         SMALLINT UNSIGNED NOT NULL DEFAULT 0,
    active             BOOLEAN          NOT NULL DEFAULT TRUE,
    PRIMARY KEY (id),
    CONSTRAINT uk_payment_method_code UNIQUE (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE pos_terminal (
    id                 BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    code               VARCHAR(10)      NOT NULL COMMENT 'e.g. B01T03',
    location_id        BIGINT UNSIGNED  NOT NULL,
    name               VARCHAR(60)      NOT NULL,
    receipt_profile    VARCHAR(20)      NOT NULL DEFAULT 'THERMAL_80MM',
    active             BOOLEAN          NOT NULL DEFAULT TRUE,
    PRIMARY KEY (id),
    CONSTRAINT uk_pos_terminal_code UNIQUE (code),
    INDEX ix_pos_terminal_location (location_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE shift (
    id                 BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    shift_number       VARCHAR(20)      NOT NULL,
    terminal_id        BIGINT UNSIGNED  NOT NULL,
    location_id        BIGINT UNSIGNED  NOT NULL,
    cashier_user_id    VARCHAR(64)      NOT NULL,
    business_date      DATE             NOT NULL,
    opened_at          DATETIME(6)      NOT NULL,
    opening_float      DECIMAL(18,2)    NOT NULL,
    closed_at          DATETIME(6)      NULL,
    expected_cash      DECIMAL(18,2)    NULL,
    counted_cash       DECIMAL(18,2)    NULL,
    cash_variance      DECIMAL(18,2)    GENERATED ALWAYS AS (counted_cash - expected_cash) STORED,
    closed_by          VARCHAR(64)      NULL,
    status             VARCHAR(10)      NOT NULL DEFAULT 'OPEN',
    open_terminal_key  BIGINT UNSIGNED  GENERATED ALWAYS AS (IF(status = 'OPEN', terminal_id, NULL)) STORED,
    version            INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_shift_number UNIQUE (shift_number),
    CONSTRAINT uk_shift_one_open_per_terminal UNIQUE (open_terminal_key),
    CONSTRAINT fk_shift_terminal FOREIGN KEY (terminal_id) REFERENCES pos_terminal (id),
    CONSTRAINT ck_shift_status CHECK (status IN ('OPEN','CLOSED')),
    CONSTRAINT ck_shift_closed CHECK (status = 'OPEN' OR (closed_at IS NOT NULL AND counted_cash IS NOT NULL AND expected_cash IS NOT NULL)),
    CONSTRAINT ck_shift_float CHECK (opening_float >= 0),
    INDEX ix_shift_location_date (location_id, business_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='BR-POS-06';

CREATE TABLE cash_movement (
    id                 BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    shift_id           BIGINT UNSIGNED  NOT NULL,
    movement_type      VARCHAR(15)      NOT NULL,
    amount             DECIMAL(18,2)    NOT NULL,
    reference          VARCHAR(60)      NULL,
    reason_code        VARCHAR(30)      NULL,
    recorded_by        VARCHAR(64)      NOT NULL,
    recorded_at        DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_cash_movement_shift FOREIGN KEY (shift_id) REFERENCES shift (id),
    CONSTRAINT ck_cash_movement_type CHECK (movement_type IN ('PAY_IN','PAY_OUT','BANK_DEPOSIT')),
    CONSTRAINT ck_cash_movement_amount CHECK (amount > 0),
    CONSTRAINT ck_cash_movement_reason CHECK (movement_type = 'PAY_IN' OR reason_code IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Non-sale cash in/out; sale and refund cash comes from tender rows';

-- POS draft bill. bill_uuid is generated by pos-app and doubles as the
-- idempotency anchor for reservations and finalize.
CREATE TABLE bill (
    id                 BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    bill_uuid          CHAR(36)         NOT NULL,
    terminal_id        BIGINT UNSIGNED  NOT NULL,
    shift_id           BIGINT UNSIGNED  NOT NULL,
    location_id        BIGINT UNSIGNED  NOT NULL,
    customer_id        BIGINT UNSIGNED  NULL,
    cashier_user_id    VARCHAR(64)      NOT NULL,
    price_list_id      BIGINT UNSIGNED  NOT NULL,
    bill_discount_pct  DECIMAL(5,2)     NOT NULL DEFAULT 0.00,
    bill_discount_override_id BIGINT UNSIGNED NULL,
    status             VARCHAR(10)      NOT NULL DEFAULT 'DRAFT',
    started_at         DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    last_activity_at   DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    abandoned_reason   VARCHAR(30)      NULL,
    version            INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_bill_uuid UNIQUE (bill_uuid),
    CONSTRAINT fk_bill_terminal FOREIGN KEY (terminal_id) REFERENCES pos_terminal (id),
    CONSTRAINT fk_bill_shift FOREIGN KEY (shift_id) REFERENCES shift (id),
    CONSTRAINT fk_bill_customer FOREIGN KEY (customer_id) REFERENCES customer (id),
    CONSTRAINT ck_bill_status CHECK (status IN ('DRAFT','POSTED','ABANDONED')),
    CONSTRAINT ck_bill_discount CHECK (bill_discount_pct BETWEEN 0 AND 100),
    INDEX ix_bill_status_activity (status, last_activity_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE bill_line (
    id                   BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    bill_id              BIGINT UNSIGNED  NOT NULL,
    line_no              SMALLINT UNSIGNED NOT NULL,
    line_uuid            CHAR(36)         NOT NULL COMMENT 'Reservation source_ref_id',
    variant_id           BIGINT UNSIGNED  NOT NULL,
    scanned_code         VARCHAR(48)      NOT NULL COMMENT 'Barcode or roll barcode as scanned',
    roll_id              BIGINT UNSIGNED  NULL,
    quantity             DECIMAL(15,3)    NOT NULL,
    uom_code             VARCHAR(10)      NOT NULL,
    unit_mrp             DECIMAL(18,2)    NULL,
    unit_price           DECIMAL(18,2)    NOT NULL COMMENT 'Tax-inclusive selling price at time of scan',
    line_discount_pct    DECIMAL(5,2)     NOT NULL DEFAULT 0.00,
    discount_override_id BIGINT UNSIGNED  NULL,
    reservation_id       BIGINT UNSIGNED  NULL COMMENT 'inventory-service stock_reservation.id',
    catalog_snapshot     JSON             NOT NULL COMMENT 'Price list item id, HSN, tax rule ids, fetched_at',
    added_at             DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_bill_line UNIQUE (bill_id, line_no),
    CONSTRAINT uk_bill_line_uuid UNIQUE (line_uuid),
    CONSTRAINT fk_bill_line_bill FOREIGN KEY (bill_id) REFERENCES bill (id),
    CONSTRAINT ck_bill_line_qty CHECK (quantity > 0 AND unit_price > 0),
    CONSTRAINT ck_bill_line_mrp CHECK (unit_mrp IS NULL OR unit_price <= unit_mrp),
    CONSTRAINT ck_bill_line_discount CHECK (line_discount_pct BETWEEN 0 AND 100)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Supervisor approvals consumed by bills/returns. override_grant_id is unique,
-- so a signed override token can be used exactly once (BR-APR-03).
CREATE TABLE discount_override (
    id                 BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    override_grant_id  CHAR(36)         NOT NULL COMMENT 'identity-service override_grant.grant_id',
    action             VARCHAR(30)      NOT NULL,
    bill_id            BIGINT UNSIGNED  NULL,
    reference_id       VARCHAR(60)      NOT NULL,
    requested_by       VARCHAR(64)      NOT NULL,
    approved_by        VARCHAR(64)      NOT NULL,
    approved_value     DECIMAL(18,2)    NULL,
    reason_code        VARCHAR(30)      NOT NULL,
    consumed_at        DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_discount_override_grant UNIQUE (override_grant_id),
    CONSTRAINT fk_discount_override_bill FOREIGN KEY (bill_id) REFERENCES bill (id),
    CONSTRAINT ck_discount_override_sod CHECK (approved_by <> requested_by),
    CONSTRAINT ck_discount_override_action CHECK (action IN
        ('LINE_DISCOUNT','BILL_DISCOUNT','INVOICE_VOID','RETURN_WITHOUT_BILL','RETURN_OUTSIDE_WINDOW','CASH_REFUND_ABOVE_LIMIT'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

ALTER TABLE bill
    ADD CONSTRAINT fk_bill_discount_override FOREIGN KEY (bill_discount_override_id) REFERENCES discount_override (id);
ALTER TABLE bill_line
    ADD CONSTRAINT fk_bill_line_override FOREIGN KEY (discount_override_id) REFERENCES discount_override (id);

CREATE TABLE sales_invoice (
    id                    BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    invoice_number        VARCHAR(16)      NOT NULL COMMENT 'BR-DOC-02: <= 16 chars, consecutive per series',
    fy_code               CHAR(4)          NOT NULL,
    location_id           BIGINT UNSIGNED  NOT NULL,
    seller_gstin          CHAR(15)         NOT NULL,
    seller_state_code     CHAR(2)          NOT NULL,
    terminal_id           BIGINT UNSIGNED  NOT NULL,
    shift_id              BIGINT UNSIGNED  NOT NULL,
    bill_id               BIGINT UNSIGNED  NOT NULL,
    invoice_date          DATE             NOT NULL COMMENT 'Asia/Kolkata business date',
    invoiced_at           DATETIME(6)      NOT NULL COMMENT 'UTC',
    invoice_type          VARCHAR(5)       NOT NULL,
    customer_id           BIGINT UNSIGNED  NULL,
    customer_name         VARCHAR(200)     NULL,
    customer_gstin        CHAR(15)         NULL,
    place_of_supply_state CHAR(2)          NOT NULL,
    supply_type           VARCHAR(12)      NOT NULL,
    gross_amount          DECIMAL(18,2)    NOT NULL COMMENT 'Sum of qty x unit price (tax-inclusive) before discounts',
    line_discount_total   DECIMAL(18,2)    NOT NULL DEFAULT 0.00,
    bill_discount_total   DECIMAL(18,2)    NOT NULL DEFAULT 0.00,
    taxable_total         DECIMAL(18,2)    NOT NULL,
    cgst_total            DECIMAL(18,2)    NOT NULL DEFAULT 0.00,
    sgst_total            DECIMAL(18,2)    NOT NULL DEFAULT 0.00,
    igst_total            DECIMAL(18,2)    NOT NULL DEFAULT 0.00,
    cess_total            DECIMAL(18,2)    NOT NULL DEFAULT 0.00,
    round_off             DECIMAL(6,2)     NOT NULL DEFAULT 0.00,
    net_total             DECIMAL(18,2)    NOT NULL COMMENT 'Amount payable by customer',
    status                VARCHAR(20)      NOT NULL DEFAULT 'POSTED',
    stock_status          VARCHAR(10)      NOT NULL DEFAULT 'PENDING',
    cashier_user_id       VARCHAR(64)      NOT NULL,
    voided_at             DATETIME(6)      NULL,
    void_override_id      BIGINT UNSIGNED  NULL,
    void_reason_code      VARCHAR(30)      NULL,
    created_at            DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at            DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    version               INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_sales_invoice_number UNIQUE (invoice_number),
    CONSTRAINT uk_sales_invoice_bill UNIQUE (bill_id),
    CONSTRAINT fk_sales_invoice_bill FOREIGN KEY (bill_id) REFERENCES bill (id),
    CONSTRAINT fk_sales_invoice_shift FOREIGN KEY (shift_id) REFERENCES shift (id),
    CONSTRAINT fk_sales_invoice_terminal FOREIGN KEY (terminal_id) REFERENCES pos_terminal (id),
    CONSTRAINT fk_sales_invoice_customer FOREIGN KEY (customer_id) REFERENCES customer (id),
    CONSTRAINT fk_sales_invoice_void FOREIGN KEY (void_override_id) REFERENCES discount_override (id),
    CONSTRAINT ck_sales_invoice_number CHECK (CHAR_LENGTH(invoice_number) <= 16
        AND REGEXP_LIKE(invoice_number, '^[A-Za-z0-9/-]+$', 'c')),
    CONSTRAINT ck_sales_invoice_type CHECK (invoice_type IN ('B2C','B2B')),
    CONSTRAINT ck_sales_invoice_b2b CHECK (invoice_type = 'B2C' OR (customer_gstin IS NOT NULL AND customer_name IS NOT NULL)),
    CONSTRAINT ck_sales_invoice_supply CHECK (supply_type IN ('INTRA_STATE','INTER_STATE')),
    CONSTRAINT ck_sales_invoice_tax_heads CHECK (
        (supply_type = 'INTRA_STATE' AND igst_total = 0) OR (supply_type = 'INTER_STATE' AND cgst_total = 0 AND sgst_total = 0)),
    CONSTRAINT ck_sales_invoice_totals CHECK (
        net_total = taxable_total + cgst_total + sgst_total + igst_total + cess_total + round_off AND net_total >= 0),
    CONSTRAINT ck_sales_invoice_status CHECK (status IN ('POSTED','VOIDED','PARTIALLY_RETURNED','FULLY_RETURNED')),
    CONSTRAINT ck_sales_invoice_stock_status CHECK (stock_status IN ('PENDING','ISSUED','EXCEPTION','REVERSED')),
    CONSTRAINT ck_sales_invoice_void CHECK (status <> 'VOIDED' OR (voided_at IS NOT NULL AND void_override_id IS NOT NULL)),
    INDEX ix_sales_invoice_location_date (location_id, invoice_date),
    INDEX ix_sales_invoice_customer (customer_id, invoice_date),
    INDEX ix_sales_invoice_stock_status (stock_status, invoiced_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Posted tax invoice; never edited or deleted';

CREATE TABLE sales_invoice_line (
    id                   BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    sales_invoice_id     BIGINT UNSIGNED  NOT NULL,
    line_no              SMALLINT UNSIGNED NOT NULL,
    bill_line_id         BIGINT UNSIGNED  NOT NULL,
    variant_id           BIGINT UNSIGNED  NOT NULL,
    sku_code             VARCHAR(40)      NOT NULL,
    description          VARCHAR(200)     NOT NULL,
    hsn_code             VARCHAR(8)       NOT NULL,
    roll_id              BIGINT UNSIGNED  NULL,
    roll_barcode         VARCHAR(48)      NULL,
    uom_code             VARCHAR(10)      NOT NULL,
    quantity             DECIMAL(15,3)    NOT NULL,
    unit_mrp             DECIMAL(18,2)    NULL,
    unit_price           DECIMAL(18,2)    NOT NULL COMMENT 'Tax-inclusive',
    gross_amount         DECIMAL(18,2)    NOT NULL,
    line_discount_amount DECIMAL(18,2)    NOT NULL DEFAULT 0.00,
    bill_discount_share  DECIMAL(18,2)    NOT NULL DEFAULT 0.00,
    net_amount           DECIMAL(18,2)    NOT NULL COMMENT 'Tax-inclusive amount paid for this line; BR-RET-05 refund ceiling',
    taxable_value        DECIMAL(18,2)    NOT NULL,
    tax_rule_id          BIGINT UNSIGNED  NOT NULL COMMENT 'catalog-service tax_rule.id applied',
    gst_rate             DECIMAL(5,2)     NOT NULL,
    cgst_amount          DECIMAL(18,2)    NOT NULL DEFAULT 0.00,
    sgst_amount          DECIMAL(18,2)    NOT NULL DEFAULT 0.00,
    igst_amount          DECIMAL(18,2)    NOT NULL DEFAULT 0.00,
    cess_amount          DECIMAL(18,2)    NOT NULL DEFAULT 0.00,
    returned_qty         DECIMAL(15,3)    NOT NULL DEFAULT 0.000,
    reservation_id       BIGINT UNSIGNED  NULL,
    discount_override_id BIGINT UNSIGNED  NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_sales_invoice_line UNIQUE (sales_invoice_id, line_no),
    CONSTRAINT uk_sales_invoice_line_bill_line UNIQUE (bill_line_id),
    CONSTRAINT fk_sales_invoice_line_inv FOREIGN KEY (sales_invoice_id) REFERENCES sales_invoice (id),
    CONSTRAINT fk_sales_invoice_line_bill FOREIGN KEY (bill_line_id) REFERENCES bill_line (id),
    CONSTRAINT fk_sales_invoice_line_override FOREIGN KEY (discount_override_id) REFERENCES discount_override (id),
    CONSTRAINT ck_sales_invoice_line_qty CHECK (quantity > 0 AND returned_qty >= 0 AND returned_qty <= quantity),
    CONSTRAINT ck_sales_invoice_line_mrp CHECK (unit_mrp IS NULL OR unit_price <= unit_mrp),
    CONSTRAINT ck_sales_invoice_line_amounts CHECK (
        net_amount = gross_amount - line_discount_amount - bill_discount_share
        AND net_amount = taxable_value + cgst_amount + sgst_amount + igst_amount + cess_amount
        AND net_amount >= 0),
    INDEX ix_sales_invoice_line_variant (variant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE sales_return (
    id                    BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    return_number         VARCHAR(16)      NOT NULL,
    fy_code               CHAR(4)          NOT NULL,
    location_id           BIGINT UNSIGNED  NOT NULL COMMENT 'Branch where the goods came back',
    shift_id              BIGINT UNSIGNED  NOT NULL,
    original_invoice_id   BIGINT UNSIGNED  NULL,
    return_type           VARCHAR(15)      NOT NULL,
    customer_id           BIGINT UNSIGNED  NULL,
    reason_code           VARCHAR(30)      NOT NULL,
    override_id           BIGINT UNSIGNED  NULL COMMENT 'Manager approval for no-bill / outside-window returns',
    taxable_total         DECIMAL(18,2)    NOT NULL,
    cgst_total            DECIMAL(18,2)    NOT NULL DEFAULT 0.00,
    sgst_total            DECIMAL(18,2)    NOT NULL DEFAULT 0.00,
    igst_total            DECIMAL(18,2)    NOT NULL DEFAULT 0.00,
    cess_total            DECIMAL(18,2)    NOT NULL DEFAULT 0.00,
    return_value          DECIMAL(18,2)    NOT NULL COMMENT 'Tax-inclusive value returned to customer',
    settlement_mode       VARCHAR(15)      NOT NULL,
    exchange_invoice_id   BIGINT UNSIGNED  NULL,
    stock_status          VARCHAR(10)      NOT NULL DEFAULT 'PENDING',
    status                VARCHAR(10)      NOT NULL DEFAULT 'POSTED',
    created_at            DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_by            VARCHAR(64)      NOT NULL,
    version               INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_sales_return_number UNIQUE (return_number),
    CONSTRAINT fk_sales_return_invoice FOREIGN KEY (original_invoice_id) REFERENCES sales_invoice (id),
    CONSTRAINT fk_sales_return_exchange FOREIGN KEY (exchange_invoice_id) REFERENCES sales_invoice (id),
    CONSTRAINT fk_sales_return_shift FOREIGN KEY (shift_id) REFERENCES shift (id),
    CONSTRAINT fk_sales_return_customer FOREIGN KEY (customer_id) REFERENCES customer (id),
    CONSTRAINT fk_sales_return_override FOREIGN KEY (override_id) REFERENCES discount_override (id),
    CONSTRAINT ck_sales_return_type CHECK (return_type IN ('WITH_BILL','WITHOUT_BILL')),
    CONSTRAINT ck_sales_return_bill CHECK (
        (return_type = 'WITH_BILL' AND original_invoice_id IS NOT NULL)
        OR (return_type = 'WITHOUT_BILL' AND original_invoice_id IS NULL AND override_id IS NOT NULL)),
    CONSTRAINT ck_sales_return_no_bill_cn CHECK (return_type = 'WITH_BILL' OR settlement_mode IN ('CREDIT_NOTE','EXCHANGE')),
    CONSTRAINT ck_sales_return_settlement CHECK (settlement_mode IN ('REFUND','CREDIT_NOTE','EXCHANGE')),
    CONSTRAINT ck_sales_return_stock_status CHECK (stock_status IN ('PENDING','POSTED','EXCEPTION')),
    CONSTRAINT ck_sales_return_status CHECK (status IN ('POSTED')),
    CONSTRAINT ck_sales_return_value CHECK (return_value > 0),
    INDEX ix_sales_return_location (location_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE sales_return_line (
    id                       BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    sales_return_id          BIGINT UNSIGNED  NOT NULL,
    line_no                  SMALLINT UNSIGNED NOT NULL,
    original_invoice_line_id BIGINT UNSIGNED  NULL,
    variant_id               BIGINT UNSIGNED  NOT NULL,
    roll_id                  BIGINT UNSIGNED  NULL,
    quantity                 DECIMAL(15,3)    NOT NULL,
    item_condition           VARCHAR(15)      NOT NULL,
    target_zone              VARCHAR(12)      NOT NULL,
    hsn_code                 VARCHAR(8)       NOT NULL,
    gst_rate                 DECIMAL(5,2)     NOT NULL,
    taxable_value            DECIMAL(18,2)    NOT NULL,
    cgst_amount              DECIMAL(18,2)    NOT NULL DEFAULT 0.00,
    sgst_amount              DECIMAL(18,2)    NOT NULL DEFAULT 0.00,
    igst_amount              DECIMAL(18,2)    NOT NULL DEFAULT 0.00,
    cess_amount              DECIMAL(18,2)    NOT NULL DEFAULT 0.00,
    line_value               DECIMAL(18,2)    NOT NULL COMMENT 'Tax-inclusive; <= apportioned net paid (checked in service)',
    PRIMARY KEY (id),
    CONSTRAINT uk_sales_return_line UNIQUE (sales_return_id, line_no),
    CONSTRAINT fk_sales_return_line_ret FOREIGN KEY (sales_return_id) REFERENCES sales_return (id),
    CONSTRAINT fk_sales_return_line_orig FOREIGN KEY (original_invoice_line_id) REFERENCES sales_invoice_line (id),
    CONSTRAINT ck_sales_return_line_qty CHECK (quantity > 0),
    CONSTRAINT ck_sales_return_line_condition CHECK (item_condition IN ('RESALEABLE','DAMAGED','VENDOR_DEFECT')),
    CONSTRAINT ck_sales_return_line_zone CHECK (
        (item_condition = 'RESALEABLE' AND target_zone = 'RETURNS')
        OR (item_condition = 'DAMAGED' AND target_zone = 'DAMAGED')
        OR (item_condition = 'VENDOR_DEFECT' AND target_zone = 'REJECTED')),
    CONSTRAINT ck_sales_return_line_amounts CHECK (
        line_value = taxable_value + cgst_amount + sgst_amount + igst_amount + cess_amount AND line_value > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE credit_note (
    id                  BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    credit_note_number  VARCHAR(16)      NOT NULL,
    fy_code             CHAR(4)          NOT NULL,
    location_id         BIGINT UNSIGNED  NOT NULL,
    customer_id         BIGINT UNSIGNED  NULL,
    sales_return_id     BIGINT UNSIGNED  NOT NULL,
    issued_amount       DECIMAL(18,2)    NOT NULL,
    balance_amount      DECIMAL(18,2)    NOT NULL,
    issued_at           DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    expires_on          DATE             NOT NULL COMMENT 'BR-RET-03 default 180 days',
    status              VARCHAR(15)      NOT NULL DEFAULT 'ACTIVE',
    version             INT UNSIGNED     NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_credit_note_number UNIQUE (credit_note_number),
    CONSTRAINT uk_credit_note_return UNIQUE (sales_return_id),
    CONSTRAINT fk_credit_note_return FOREIGN KEY (sales_return_id) REFERENCES sales_return (id),
    CONSTRAINT fk_credit_note_customer FOREIGN KEY (customer_id) REFERENCES customer (id),
    CONSTRAINT ck_credit_note_balance CHECK (issued_amount > 0 AND balance_amount >= 0 AND balance_amount <= issued_amount),
    CONSTRAINT ck_credit_note_status CHECK (status IN ('ACTIVE','FULLY_REDEEMED','EXPIRED','CANCELLED')),
    CONSTRAINT ck_credit_note_redeemed CHECK (status <> 'FULLY_REDEEMED' OR balance_amount = 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Money in (invoice tenders) and money out (refunds). Exactly one of
-- invoice / return is set. Cash tenders feed the shift's expected cash.
CREATE TABLE tender (
    id                  BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    direction           VARCHAR(8)       NOT NULL,
    sales_invoice_id    BIGINT UNSIGNED  NULL,
    sales_return_id     BIGINT UNSIGNED  NULL,
    payment_method_id   BIGINT UNSIGNED  NOT NULL,
    amount              DECIMAL(18,2)    NOT NULL,
    reference_no        VARCHAR(60)      NULL COMMENT 'Card approval code / UPI RRN; never a card number',
    credit_note_id      BIGINT UNSIGNED  NULL COMMENT 'When paying with a credit note',
    shift_id            BIGINT UNSIGNED  NOT NULL,
    recorded_at         DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_tender_invoice FOREIGN KEY (sales_invoice_id) REFERENCES sales_invoice (id),
    CONSTRAINT fk_tender_return FOREIGN KEY (sales_return_id) REFERENCES sales_return (id),
    CONSTRAINT fk_tender_method FOREIGN KEY (payment_method_id) REFERENCES payment_method (id),
    CONSTRAINT fk_tender_credit_note FOREIGN KEY (credit_note_id) REFERENCES credit_note (id),
    CONSTRAINT fk_tender_shift FOREIGN KEY (shift_id) REFERENCES shift (id),
    CONSTRAINT ck_tender_direction CHECK (direction IN ('RECEIPT','REFUND')),
    CONSTRAINT ck_tender_one_document CHECK ((sales_invoice_id IS NULL) XOR (sales_return_id IS NULL)),
    CONSTRAINT ck_tender_direction_doc CHECK (
        (direction = 'RECEIPT' AND sales_invoice_id IS NOT NULL) OR (direction = 'REFUND' AND sales_return_id IS NOT NULL)),
    CONSTRAINT ck_tender_amount CHECK (amount > 0),
    INDEX ix_tender_invoice (sales_invoice_id),
    INDEX ix_tender_return (sales_return_id),
    INDEX ix_tender_shift (shift_id, payment_method_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Sum of RECEIPT tenders = invoice net_total (checked in service, same transaction)';

CREATE TABLE credit_note_redemption (
    id                 BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
    credit_note_id     BIGINT UNSIGNED  NOT NULL,
    sales_invoice_id   BIGINT UNSIGNED  NOT NULL,
    tender_id          BIGINT UNSIGNED  NOT NULL,
    amount             DECIMAL(18,2)    NOT NULL,
    location_id        BIGINT UNSIGNED  NOT NULL,
    redeemed_at        DATETIME(6)      NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    redeemed_by        VARCHAR(64)      NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_credit_note_redemption_tender UNIQUE (tender_id),
    CONSTRAINT fk_cn_redemption_cn FOREIGN KEY (credit_note_id) REFERENCES credit_note (id),
    CONSTRAINT fk_cn_redemption_invoice FOREIGN KEY (sales_invoice_id) REFERENCES sales_invoice (id),
    CONSTRAINT fk_cn_redemption_tender FOREIGN KEY (tender_id) REFERENCES tender (id),
    CONSTRAINT ck_cn_redemption_amount CHECK (amount > 0),
    INDEX ix_cn_redemption_cn (credit_note_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
