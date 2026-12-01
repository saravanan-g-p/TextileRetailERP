# ER Diagrams

Diagrams show keys and the columns that explain relationships. Every column, type, constraint and index is in `migrations/<service>/*.sql`. The four infrastructure tables present in every schema (`outbox_event`, `processed_event`, `idempotency_record`, `audit_log`) are omitted from the diagrams.

## 0. Cross-service reference map (no foreign keys across schemas)

```mermaid
flowchart LR
    ORG["organization-service<br/>location, settings"] -- "organization.* events" --> COPY1["ref_location, ref_setting<br/>in purchase, inventory, sales"]
    CAT["catalog-service<br/>variant"] -- "catalog.variant-changed" --> COPY2["ref_variant<br/>in inventory"]
    CAT -. "variant_id values, no FK" .-> PUR["purchase lines"]
    CAT -. "variant_id values, no FK" .-> SAL["sales lines"]
    INV["inventory-service<br/>stock_reservation, fabric_roll"] -. "reservation_id, roll_id values" .-> SAL
    INV -. "reservation_id values" .-> PUR
    PUR -- "purchase.grn-posted, rolls RG..." --> INV
    IDN["identity-service<br/>override_grant"] -. "grant_id in signed token" .-> SAL
```

## 1. identity-service (`tre_identity`)

```mermaid
erDiagram
    app_user ||--o{ user_role_scope : holds
    role ||--o{ user_role_scope : "granted as"
    role ||--o{ role_permission : bundles
    permission ||--o{ role_permission : "included in"
    app_user ||--o{ password_history : "previous passwords"
    app_user ||--o{ override_grant : "requests (cashier)"
    app_user ||--o{ override_grant : "approves (supervisor)"

    app_user {
        bigint id PK
        varchar username UK
        varchar password_hash
        varchar status
        bigint default_location_id "org-service id"
    }
    role {
        bigint id PK
        varchar code UK
        varchar scope_level "ORG or LOCATION"
    }
    permission {
        bigint id PK
        varchar code UK
        varchar module
    }
    role_permission {
        bigint role_id PK,FK
        bigint permission_id PK,FK
    }
    user_role_scope {
        bigint id PK
        bigint user_id FK
        bigint role_id FK
        bigint location_id "0 = org-wide"
        date valid_from
    }
    password_history {
        bigint id PK
        bigint user_id FK
    }
    override_grant {
        bigint id PK
        char grant_id UK
        varchar action
        bigint requested_by_user_id FK
        bigint approved_by_user_id FK "must differ"
        datetime expires_at
    }
```

Authorization-server tables (`oauth2_registered_client`, `oauth2_authorization`, `oauth2_authorization_consent`) follow Spring Security's own schema and are not shown.

## 2. organization-service (`tre_organization`)

```mermaid
erDiagram
    organization ||--o{ gst_registration : registers
    organization ||--o{ location : has
    gst_registration ||--o{ location : "covers"
    organization ||--o{ financial_year : has
    financial_year ||--|{ accounting_period : "split into"
    setting_definition ||--o{ setting_value : "effective-dated values"
    location ||--o{ transfer_route : "from"
    location ||--o{ transfer_route : "to"

    organization {
        bigint id PK
        varchar code UK
        char pan
        char state_code
    }
    gst_registration {
        bigint id PK
        char gstin UK
        char state_code "= LEFT(gstin,2)"
    }
    location {
        bigint id PK
        varchar code UK "B01, CW01"
        varchar location_type "HO, CW, CMU, BRANCH, VIRTUAL_*"
        boolean stock_holding
        bigint gst_registration_id FK
    }
    financial_year {
        bigint id PK
        char fy_code UK "2627"
        varchar status
    }
    accounting_period {
        bigint id PK
        bigint financial_year_id FK
        tinyint period_no
        varchar status
    }
    setting_definition {
        bigint id PK
        varchar setting_key UK
        varchar business_rule_id "BR-*"
    }
    setting_value {
        bigint id PK
        bigint setting_definition_id FK
        varchar scope_type
        varchar scope_ref
        date effective_from
    }
    approval_rule {
        bigint id PK
        varchar document_type
        decimal min_amount
        decimal max_amount
        varchar approver_role_code
    }
    reason_code {
        bigint id PK
        varchar reason_group
        varchar code
    }
    transfer_route {
        bigint id PK
        bigint from_location_id FK
        bigint to_location_id FK
        boolean requires_ho_approval
    }
```

## 3. catalog-service (`tre_catalog`)

```mermaid
erDiagram
    category ||--o{ category : parent
    category ||--o{ product : classifies
    brand ||--o{ product : brands
    hsn_code ||--o{ product : "tax class"
    hsn_code ||--o{ tax_rule : "rates over time"
    uom ||--o{ product : "stock unit"
    size_scale ||--|{ size : contains
    size_scale ||--o{ product : "size range"
    product ||--|{ variant : "size x color"
    size ||--o{ variant : ""
    color ||--o{ variant : ""
    variant ||--|{ barcode : "scanned as"
    product ||--o{ uom_conversion : "explicit factors"
    uom ||--o{ uom_conversion : "from / to"
    price_list ||--o{ price_list_item : contains
    variant ||--o{ price_list_item : "priced"

    category {
        bigint id PK
        varchar code UK
        varchar path UK
        varchar product_class "READYMADE SAREE FABRIC OTHER"
        boolean qc_required
    }
    product {
        bigint id PK
        varchar code UK
        bigint stock_uom_id FK
        varchar tracking_type "PIECE or ROLL"
        decimal min_cut_length "ROLL only"
        decimal cut_increment "ROLL only"
    }
    variant {
        bigint id PK
        varchar sku_code UK
        bigint product_id FK
        bigint size_id FK
        bigint color_id FK
        decimal mrp
    }
    barcode {
        bigint id PK
        varchar barcode UK
        bigint variant_id FK
        boolean is_primary "one per variant"
    }
    hsn_code {
        bigint id PK
        varchar code UK
    }
    tax_rule {
        bigint id PK
        bigint hsn_code_id FK
        date effective_from
        varchar value_basis "NONE or PER_UNIT"
        decimal slab_min
        decimal slab_max
        decimal gst_rate
    }
    uom_conversion {
        bigint id PK
        bigint product_id FK
        bigint from_uom_id FK
        bigint to_uom_id FK
        decimal factor
    }
    price_list_item {
        bigint id PK
        bigint variant_id FK
        bigint location_id "0 = all branches"
        decimal selling_price
        datetime effective_from
    }
    uom {
        bigint id PK
        varchar code UK
        tinyint decimal_places
    }
    size_scale {
        bigint id PK
    }
    size {
        bigint id PK
    }
    color {
        bigint id PK
    }
    brand {
        bigint id PK
    }
    price_list {
        bigint id PK
        boolean tax_inclusive
    }
```

## 4. purchase-service (`tre_purchase`)

```mermaid
erDiagram
    vendor ||--o{ vendor_contact : ""
    vendor ||--o{ vendor_bank_account : ""
    vendor ||--o{ vendor_item : "vendor codes"
    vendor ||--o{ vendor_direct_delivery : "branches"
    vendor ||--o{ purchase_order : ""
    purchase_order ||--|{ purchase_order_line : ""
    purchase_order ||--o{ purchase_order_revision : "amendments"
    purchase_order ||--o{ goods_receipt : "received by"
    goods_receipt ||--|{ goods_receipt_line : ""
    purchase_order_line ||--o{ goods_receipt_line : "partial receipts"
    goods_receipt_line ||--o{ goods_receipt_roll : "fabric rolls RG..."
    approval_record |o--o{ goods_receipt_line : "over-receipt approval"
    goods_receipt ||--o{ qc_inspection : ""
    qc_inspection ||--|{ qc_inspection_line : ""
    goods_receipt_line ||--o{ qc_inspection_line : ""
    vendor ||--o{ purchase_invoice : ""
    purchase_invoice ||--|{ purchase_invoice_line : ""
    purchase_invoice ||--o{ purchase_invoice_charge : "freight, landed cost"
    goods_receipt_line ||--o{ purchase_invoice_line : "3-way match"
    vendor ||--o{ purchase_return : ""
    purchase_return ||--|{ purchase_return_line : ""
    purchase_return ||--o| debit_note : ""
    goods_receipt |o--o| goods_receipt : "reversal of"

    purchase_order {
        bigint id PK
        varchar po_number UK
        bigint vendor_id FK
        bigint ship_to_location_id
        varchar status
        varchar supply_type
        varchar approved_by "<> created_by"
    }
    purchase_order_line {
        bigint id PK
        bigint purchase_order_id FK
        bigint variant_id
        varchar txn_uom_code
        decimal txn_qty
        decimal conversion_factor
        decimal stock_qty
        decimal received_stock_qty
        decimal over_receipt_approved_qty
    }
    goods_receipt {
        bigint id PK
        varchar grn_number UK
        bigint purchase_order_id FK
        varchar status
        varchar stock_status "PENDING POSTED FAILED"
        varchar qc_status
    }
    goods_receipt_line {
        bigint id PK
        bigint purchase_order_line_id FK
        decimal received_stock_qty
        decimal unit_cost
        decimal landed_cost_per_unit
        varchar target_zone "SALEABLE or QC_HOLD"
    }
    goods_receipt_roll {
        bigint id PK
        varchar roll_barcode UK "RG..."
        decimal labelled_length
        decimal measured_length
    }
    purchase_invoice {
        bigint id PK
        bigint vendor_id FK
        varchar vendor_invoice_no "UK with vendor, FY"
        varchar match_status
    }
    purchase_invoice_line {
        bigint id PK
        bigint goods_receipt_line_id FK
        decimal price_variance_amount
    }
    debit_note {
        bigint id PK
        varchar debit_note_number UK
        bigint purchase_return_id FK
    }
    vendor {
        bigint id PK
        varchar code UK
        char gstin UK
    }
    vendor_item {
        bigint id PK
        bigint variant_id "UK with vendor"
        varchar vendor_item_code "UK with vendor"
    }
    approval_record {
        bigint id PK
        varchar document_type
        bigint document_id
        varchar decision
    }
    purchase_return_line {
        bigint id PK
        bigint reservation_id "inventory id"
    }
```

## 5. inventory-service (`tre_inventory`)

```mermaid
erDiagram
    ref_variant ||--o{ stock_ledger : ""
    ref_variant ||--o{ stock_balance : ""
    ref_variant ||--o{ fabric_roll : ""
    ref_variant ||--|| item_cost : "moving average"
    fabric_roll ||--o{ fabric_roll : "child rolls RC..."
    fabric_roll ||--o{ stock_ledger : "cuts and moves"
    fabric_roll ||--o{ stock_reservation : ""
    stock_ledger |o--o| stock_ledger : "reversal of"
    stock_ledger ||--o| stock_reservation : "consumes"
    stock_ledger ||--o{ cost_history : ""
    transfer_request ||--|{ transfer_request_line : ""
    transfer_request ||--o{ transfer_order : "fulfilled by"
    transfer_order ||--|{ transfer_order_line : ""
    transfer_order ||--o{ transfer_dispatch : "partial dispatches"
    transfer_order |o--o{ transfer_order : "return of"
    transfer_order_line ||--o| stock_reservation : "picked stock"
    transfer_dispatch ||--|{ transfer_dispatch_line : "challan lines"
    transfer_order_line ||--o{ transfer_dispatch_line : ""
    transfer_dispatch ||--o| transfer_receipt : "one receipt"
    transfer_receipt ||--|{ transfer_receipt_line : ""
    transfer_dispatch_line ||--o| transfer_receipt_line : ""
    transfer_receipt_line ||--o{ transfer_discrepancy : "short, damaged, excess"
    stock_adjustment ||--|{ stock_adjustment_line : ""
    stock_count ||--|{ stock_count_line : ""

    stock_ledger {
        bigint id PK
        varchar movement_type
        bigint variant_id FK
        bigint roll_id FK
        decimal quantity "always > 0"
        bigint from_location_id
        varchar from_zone
        bigint to_location_id
        varchar to_zone
        decimal unit_cost
        varchar source_doc_type "UK part"
        bigint source_line_id "UK part"
        bigint reversal_of_ledger_id FK,UK
    }
    stock_balance {
        bigint id PK
        bigint variant_id "UK part"
        bigint location_id "UK part"
        varchar zone "UK part"
        decimal on_hand_qty ">= 0"
        decimal reserved_qty "<= on hand"
        decimal available_qty "generated"
    }
    stock_reservation {
        bigint id PK
        varchar source_ref_id "UK with service, type"
        decimal quantity
        varchar status
        datetime expires_at
        bigint consumed_ledger_id FK
    }
    fabric_roll {
        bigint id PK
        varchar roll_barcode UK
        bigint parent_roll_id FK
        bigint location_id
        decimal original_length
        decimal remaining_length
        decimal reserved_length
        decimal available_length "generated"
    }
    item_cost {
        bigint variant_id PK,FK
        decimal avg_unit_cost
        decimal valued_qty
    }
    transfer_order {
        bigint id PK
        varchar transfer_number UK
        bigint from_location_id
        bigint to_location_id
        bigint transit_location_id
        varchar status
    }
    transfer_dispatch {
        bigint id PK
        varchar dispatch_number UK "delivery challan"
    }
    transfer_receipt_line {
        bigint id PK
        decimal dispatched_qty
        decimal received_good_qty
        decimal received_damaged_qty
        decimal short_qty
        decimal excess_qty
    }
    transfer_discrepancy {
        bigint id PK
        varchar discrepancy_type
        varchar status
        varchar recorded_by
        varchar resolved_by "<> recorded_by"
    }
    ref_variant {
        bigint variant_id PK
        varchar tracking_type
    }
    stock_count_line {
        bigint id PK
        decimal system_qty_at_freeze
        decimal movements_after_freeze
        decimal counted_qty
        decimal variance_qty "generated"
    }
```

## 6. sales-service (`tre_sales`)

```mermaid
erDiagram
    pos_terminal ||--o{ shift : ""
    shift ||--o{ cash_movement : "pay in, pay out"
    shift ||--o{ bill : ""
    customer |o--o{ bill : ""
    bill ||--|{ bill_line : ""
    bill ||--o| sales_invoice : "finalized as"
    bill_line ||--o| sales_invoice_line : ""
    sales_invoice ||--|{ sales_invoice_line : ""
    sales_invoice ||--o{ tender : "receipts"
    payment_method ||--o{ tender : ""
    discount_override |o--o{ bill_line : "approves discount"
    discount_override |o--o| sales_invoice : "approves void"
    sales_invoice |o--o{ sales_return : "returned against"
    sales_return ||--|{ sales_return_line : ""
    sales_invoice_line |o--o{ sales_return_line : ""
    sales_return ||--o{ tender : "refunds"
    sales_return ||--o| credit_note : "issues"
    credit_note ||--o{ credit_note_redemption : "used on"
    tender ||--o| credit_note_redemption : ""

    sales_invoice {
        bigint id PK
        varchar invoice_number UK "max 16"
        bigint bill_id FK,UK
        varchar invoice_type "B2C B2B"
        varchar supply_type
        decimal taxable_total
        decimal cgst_total
        decimal sgst_total
        decimal igst_total
        decimal net_total "= taxable + taxes + round off"
        varchar stock_status
    }
    sales_invoice_line {
        bigint id PK
        bigint variant_id
        bigint roll_id
        decimal quantity
        decimal net_amount "refund ceiling"
        decimal taxable_value
        decimal gst_rate
        bigint tax_rule_id
        decimal returned_qty "<= quantity"
    }
    bill {
        bigint id PK
        char bill_uuid UK "idempotency anchor"
        varchar status
    }
    bill_line {
        bigint id PK
        char line_uuid UK "reservation ref"
        bigint reservation_id
        decimal unit_price "<= unit_mrp"
    }
    tender {
        bigint id PK
        varchar direction
        bigint sales_invoice_id FK "xor"
        bigint sales_return_id FK "xor"
        decimal amount
        varchar reference_no
    }
    discount_override {
        bigint id PK
        char override_grant_id UK "single use"
        varchar requested_by
        varchar approved_by "<> requested_by"
    }
    sales_return {
        bigint id PK
        varchar return_number UK
        bigint original_invoice_id FK
        varchar return_type
        varchar settlement_mode
    }
    sales_return_line {
        bigint id PK
        varchar item_condition
        varchar target_zone
    }
    credit_note {
        bigint id PK
        varchar credit_note_number UK
        decimal issued_amount
        decimal balance_amount
        date expires_on
    }
    shift {
        bigint id PK
        bigint terminal_id FK
        bigint open_terminal_key UK "one open shift"
        decimal cash_variance "generated"
    }
    customer {
        bigint id PK
        varchar mobile UK
        char gstin UK
    }
```
