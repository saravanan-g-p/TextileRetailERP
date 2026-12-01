# Service Catalog

Conventions for every service:
- Base path through gateway: `/api/{short-name}/v1/...` (e.g. `/api/inventory/v1/balances`). Inside the service: `/v1/...` with the gateway stripping `/api/{short-name}`.
- Every POST that creates a document or moves stock requires `Idempotency-Key` (UUID). Every list endpoint is paginated (`page`, `size` ≤ 200, `sort`).
- Errors use RFC 9457 Problem Details (`application/problem+json`) with `type`, `title`, `status`, `detail`, `instance`, plus `code` (stable business error code such as `INV-409-INSUFFICIENT-STOCK`) and `correlationId`.
- Each service owns tables `outbox_event`, `processed_event`, `idempotency_record`, `audit_log` in its own schema.
- Standard Java packages: `config, controller, dto, entity, repository, service, mapper, client, event, exception, security, validation`.
- Table names below are the planned core tables; full columns, keys and indexes come in Phase 3.

---

## 1. api-gateway (infrastructure, R1)

| Aspect | Definition |
|---|---|
| Responsibility | Single entry point; OIDC login as BFF; session; token relay; routing via `lb://`; CSRF; CORS (only if frontends are on a different origin); rate limiting; correlation ID; request size limits; security headers |
| Data owned | HTTP sessions only (`tre_gateway` schema, Spring Session JDBC tables) |
| Public endpoints | `/oauth2/**`, `/login/**`, `/logout`, `/api/session/me`, `/api/{service}/**` routes, `/actuator/health/**` |
| Events | None |
| Sync dependencies | identity-service (token endpoint, refresh), Eureka, all routed services |
| Failure behavior | Service down → 503 Problem with `code=GW-503-UPSTREAM` and correlation ID; identity down → existing sessions keep working until access token expires, then re-login fails with clear message |
| Packaging | Executable JAR (DEC-T11) |

## 2. service-discovery (infrastructure, R1)

| Aspect | Definition |
|---|---|
| Responsibility | Eureka server registry |
| Data owned | In-memory registry only |
| Failure behavior | Clients keep their last fetched registry and continue calling known instances; new instances are not discovered until it is back. Production: two Eureka peers on different machines if you run more than one server |
| Security | Bound to the internal network; basic auth credentials for registration from external config |
| Packaging | Executable JAR |

## 3. identity-service (R1)

| Aspect | Definition |
|---|---|
| Responsibility | OIDC/OAuth2 authorization server; login UI (server-rendered Thymeleaf login page, branded #0014D1, light theme); users; roles; permissions; user location scopes; password policy, lockout; registered clients (gateway, service clients); signing key management (JWK set); supervisor step-up authentication for POS overrides |
| Data owned (`tre_identity`) | `app_user`, `role`, `permission`, `role_permission`, `user_role`, `user_location_scope`, `password_history`, `login_attempt`, `oauth2_registered_client`, `oauth2_authorization`, `oauth2_authorization_consent`, `override_grant`, `audit_log` |
| Public APIs | Standard OIDC endpoints (`/.well-known/openid-configuration`, `/oauth2/authorize`, `/oauth2/token`, `/oauth2/jwks`, `/userinfo`, `/connect/logout`); admin APIs `/v1/users`, `/v1/roles`, `/v1/permissions`, `/v1/users/{id}/locations`; `/v1/overrides` (supervisor authenticates for a specific action, returns a short-lived single-use override token bound to action + bill) |
| Events published | `identity.user-changed.v1` (for caches of user names in other services) |
| Events consumed | `organization.location-changed.v1` (to validate location scopes) |
| Sync dependencies | None at runtime (organization data arrives by event) |
| Failure behavior | Down → no new logins, no token refresh, no POS overrides. Services keep validating existing JWTs (cached JWK set). Access token lifetime 10 min, refresh 8 h (12 h for POS) |
| Packaging | Executable WAR |

## 4. organization-service (R1)

| Aspect | Definition |
|---|---|
| Responsibility | Organization profile (legal name, PAN, GSTINs); locations (HO, CW, CMU, branches) with state, GSTIN, address, type; financial years and period locks; business-rule settings (approval matrices, discount limits, tolerances, return rules) with effective dates and scope; reason-code lists; transfer route matrix |
| Data owned (`tre_organization`) | `organization`, `location`, `financial_year`, `accounting_period`, `setting_definition`, `setting_value`, `approval_rule`, `reason_code`, `transfer_route`, `audit_log` |
| Public APIs | `/v1/organization`, `/v1/locations`, `/v1/financial-years`, `/v1/periods/{id}/close`, `/v1/settings?scope=`, `/v1/approval-rules`, `/v1/reason-codes`, `/v1/transfer-routes` |
| Events published | `organization.location-changed.v1`, `organization.setting-changed.v1`, `organization.period-status-changed.v1` |
| Events consumed | none |
| Sync dependencies | none |
| Consumers' copy | Every service keeps a local read-only copy of the settings and locations it needs (`ref_location`, `ref_setting` tables), refreshed by events, so organization-service being down does not stop billing |
| Failure behavior | Down → admins cannot change settings; all other work continues on local copies |
| Packaging | Executable WAR |

## 5. catalog-service (R1)

| Aspect | Definition |
|---|---|
| Responsibility | Category tree; products (styles); variants (size × color); size and color sets; UOM and product-specific conversions; barcodes (internal and vendor alternates); HSN; **tax rules** (effective-dated, value slabs); price lists, MRP, branch price overrides; fabric settings (min cut, increment); QC-required flag; label print data |
| Data owned (`tre_catalog`) | `category`, `product`, `variant`, `size_set`, `size`, `color`, `uom`, `uom_conversion`, `barcode`, `hsn_code`, `tax_rule`, `price_list`, `price_list_item`, `price_override`, `audit_log`, `outbox_event` |
| Public APIs | `/v1/categories`, `/v1/products`, `/v1/products/{id}/variants`, `/v1/variants/lookup?barcode=`, `/v1/variants/batch` (POST, by ids), `/v1/uoms`, `/v1/products/{id}/conversions`, `/v1/hsn`, `/v1/tax-rules`, `/v1/tax/quote` (POST: lines → taxable value and tax heads, used for previews), `/v1/prices/effective?variantIds=&locationId=&at=`, `/v1/labels` (barcode label data) |
| Events published | `catalog.variant-changed.v1`, `catalog.price-changed.v1`, `catalog.tax-rule-changed.v1` |
| Events consumed | `manufacturing.design-released.v1` (R2: create variants for own designs) |
| Sync dependencies | none |
| Failure behavior | Down → no new products; POS continues from sales-service cache for cached items but **finalize revalidation fails for stale entries**, so billing degrades rather than silently using old prices. Run 2 instances in production |
| Packaging | Executable WAR |

## 6. purchase-service (R1)

| Aspect | Definition |
|---|---|
| Responsibility | Vendors, vendor item codes, vendor terms; (R2) indents, quotations, comparison; purchase orders with approval, amendment versions, cancel, short-close; GRN with partial/over-receipt rules, roll capture and QC; purchase invoices with 3-way match and landed costs; purchase returns and debit notes |
| Data owned (`tre_purchase`) | `vendor`, `vendor_contact`, `vendor_bank_account` (masked + encrypted), `vendor_item`, `purchase_order`, `purchase_order_line`, `purchase_order_version`, `approval_record`, `goods_receipt`, `goods_receipt_line`, `goods_receipt_roll`, `qc_inspection`, `qc_inspection_line`, `purchase_invoice`, `purchase_invoice_line`, `purchase_invoice_charge`, `purchase_return`, `purchase_return_line`, `debit_note`, `document_series`, `ref_location`, `ref_setting`, `outbox_event`, `processed_event`, `idempotency_record`, `audit_log` |
| Public APIs | `/v1/vendors`, `/v1/vendors/{id}/items`, `/v1/purchase-orders` (+ `/submit`, `/approve`, `/reject`, `/amend`, `/cancel`, `/short-close`), `/v1/goods-receipts` (+ `/post`), `/v1/qc-inspections`, `/v1/purchase-invoices` (+ `/post`), `/v1/purchase-returns` (+ `/post`), `/v1/debit-notes`, `/v1/reports/open-po`, `/v1/reports/grn-register`, `/v1/reports/purchase-gst-summary` |
| Events published | `purchase.grn-posted.v1`, `purchase.qc-completed.v1`, `purchase.invoice-posted.v1`, `purchase.return-posted.v1`, `purchase.landed-cost-applied.v1` |
| Events consumed | `inventory.stock-received.v1`, `inventory.stock-receipt-rejected.v1`, `inventory.stock-issued.v1` (vendor return), `catalog.variant-changed.v1`, `organization.*` |
| Sync dependencies | catalog (variant/UOM/HSN validation), inventory (reserve stock for vendor return) |
| Failure behavior | Catalog down → cannot create/modify PO lines (clear error). Inventory down → GRNs still post (stock posting queues via outbox; stock appears when inventory consumes); purchase returns cannot post. Kafka down → outbox holds events, UI shows "stock posting pending" |
| Packaging | Executable WAR |

## 7. inventory-service (R1)

| Aspect | Definition |
|---|---|
| Responsibility | Stock ledger (source of truth); balances per variant × location × zone; reservations with TTL; fabric rolls, cuts, child rolls, remnants; moving weighted average cost; zone moves (QC, damaged, returns); **transfers** (request, approve, pick, dispatch, in-transit, receive, discrepancy, reconcile); stock adjustments; stock counts; stock reports |
| Data owned (`tre_inventory`) | `stock_ledger`, `stock_balance`, `stock_reservation`, `fabric_roll`, `item_cost` (average cost per variant), `cost_history`, `transfer_request`, `transfer_request_line`, `transfer_order`, `transfer_order_line`, `transfer_dispatch`, `transfer_dispatch_line`, `transfer_receipt`, `transfer_receipt_line`, `transfer_discrepancy`, `stock_adjustment`, `stock_adjustment_line`, `stock_count`, `stock_count_line`, `document_series`, `ref_location`, `ref_variant` (minimal copy: id, product, UOM, tracking type, active), `ref_setting`, `outbox_event`, `processed_event`, `idempotency_record`, `audit_log` |
| Public APIs | `/v1/balances?locationId=&variantId=`, `/v1/availability` (POST batch), `/v1/reservations` (POST create, `/{id}/release`, `/{id}/extend`), `/v1/rolls?locationId=&variantId=`, `/v1/rolls/{barcode}`, `/v1/ledger?variantId=&locationId=&from=&to=`, `/v1/transfer-requests` (+ `/approve`, `/reject`), `/v1/transfer-orders` (+ `/pick`, `/dispatch`, `/cancel`), `/v1/transfer-receipts`, `/v1/transfer-discrepancies/{id}/resolve`, `/v1/adjustments` (+ `/approve`, `/post`), `/v1/stock-counts` (+ `/freeze`, `/submit`, `/approve`), `/v1/reports/stock-on-hand`, `/v1/reports/in-transit`, `/v1/reports/stock-valuation` |
| Events published | `inventory.stock-received.v1`, `inventory.stock-receipt-rejected.v1`, `inventory.stock-issued.v1`, `inventory.sale-issue-failed.v1`, `inventory.transfer-dispatched.v1`, `inventory.transfer-received.v1`, `inventory.stock-adjusted.v1`, `inventory.stock-valuation-changed.v1` |
| Events consumed | `purchase.grn-posted.v1`, `purchase.qc-completed.v1`, `purchase.return-posted.v1`, `purchase.landed-cost-applied.v1`, `sales.invoice-posted.v1`, `sales.return-posted.v1`, `sales.bill-abandoned.v1`, `catalog.variant-changed.v1`, `organization.*`; R2: `manufacturing.*` |
| Sync dependencies | **None outbound.** It is the system of record; others call it |
| Failure behavior | Down → POS cannot add lines; transfers stop; purchase GRN events queue. This is the most critical service: run 2 instances in production on separate JVMs. Background job releases expired reservations every minute. Nightly ledger-vs-balance check alerts on drift |
| Concurrency | `SELECT … FOR UPDATE` on `stock_balance` (and `fabric_roll`) rows, locked in ascending key order to avoid deadlocks; unique key on ledger `(source_type, source_line_id, movement_type, seq)` to block duplicates; check constraint and service check that SALEABLE available ≥ 0 |
| Packaging | Executable WAR |

## 8. sales-service (R1)

| Aspect | Definition |
|---|---|
| Responsibility | POS bills (draft → posted), lines with fabric cuts, price/discount/tax calculation using catalog data and `tre-tax-core`, discount overrides, split tenders, invoice numbering, receipt data; customers; returns and exchanges; customer credit notes and redemption; refunds; shift open/close, cash drawer, Z-report; POS reports |
| Data owned (`tre_sales`) | `customer`, `pos_terminal`, `shift`, `cash_movement`, `bill` (draft), `bill_line`, `sales_invoice`, `sales_invoice_line`, `invoice_tax_line`, `tender`, `payment_method`, `discount_override`, `sales_return`, `sales_return_line`, `credit_note`, `credit_note_redemption`, `refund`, `document_series`, `ref_location`, `ref_setting`, `outbox_event`, `processed_event`, `idempotency_record`, `audit_log` |
| Public APIs | `/v1/terminals`, `/v1/shifts` (+ `/open`, `/close`), `/v1/bills` (draft create), `/v1/bills/{id}/lines` (add/update/remove), `/v1/bills/{id}/discounts`, `/v1/bills/{id}/finalize`, `/v1/invoices/{number}`, `/v1/invoices/{id}/void`, `/v1/invoices/{id}/receipt` (print model), `/v1/customers`, `/v1/returns` (+ `/post`), `/v1/exchanges`, `/v1/credit-notes/{number}`, `/v1/reports/daily-sales`, `/v1/reports/tender-summary`, `/v1/reports/gst-sales-summary`, `/v1/reports/exceptions` |
| Events published | `sales.invoice-posted.v1`, `sales.invoice-voided.v1`, `sales.return-posted.v1`, `sales.bill-abandoned.v1`, `sales.credit-note-issued.v1`, `sales.shift-closed.v1` |
| Events consumed | `inventory.sale-issue-failed.v1` (alert + exception queue), `catalog.price-changed.v1` / `variant-changed` / `tax-rule-changed` (cache eviction), `organization.*` |
| Sync dependencies | inventory (reserve/release), catalog (lookup, cached), identity (override token validation via JWT signature, no call) |
| Failure behavior | Inventory down → cannot add lines, honest error. Catalog down → cached items still scan; finalize fails if any line's cached data is older than TTL. Kafka down → invoice posted, stock reservation stays until event delivered (no oversell, no double issue) |
| Packaging | Executable WAR |

## 9. manufacturing-service (R2)

| Aspect | Definition |
|---|---|
| Responsibility | Designs and versions, samples, approvals; BOM per size; production orders; material requisition and issue/return; cutting; tailors and job cards (piece rate); production entries (completed/rework/rejected); QC; FG receipt; production costing; traceability |
| Data owned (`tre_manufacturing`) | `design`, `design_version`, `sample`, `bom`, `bom_line`, `production_order`, `production_order_line`, `material_issue`, `material_issue_line`, `material_return`, `tailor`, `job_card`, `production_entry`, `mfg_qc`, `fg_receipt`, `production_cost`, plus standard tables |
| Events | Publishes `manufacturing.design-released.v1`, `manufacturing.material-issued.v1`, `manufacturing.material-returned.v1`, `manufacturing.fg-received.v1`. Consumes `inventory.stock-issued.v1`, `inventory.stock-valuation-changed.v1` |
| Sync | inventory (reserve raw material, rolls), catalog (variants for raw material and FG) |
| Failure | Inventory down → cannot issue material; production entries continue offline from stock |

## 10. finance-service (R2)

Payables from `purchase.invoice-posted`, vendor payments, debit note adjustment, expenses, customer refund ledger, tender reconciliation, GST input/output summaries, period close support, and either a double-entry GL or an export to accounting software (DEC-B01). Consumes events from purchase, sales and inventory; publishes `finance.vendor-payment-posted.v1`. Owns `tre_finance`.

## 11. reporting-service (R2)

Builds read-optimized tables from events of all services: sales by branch/category/day, margin (sale value vs cost from `inventory.stock-issued`), stock ageing from receipt dates, slow-moving and dead stock, manufacturing cost. No writes back to other services. Rebuildable by replaying topics (topics retained 30 days minimum plus periodic snapshots). Owns `tre_reporting`.

## 12. notification-service (R3)

Email/SMS/WhatsApp for approvals pending, low stock, transfer arrival, customer receipts. Consumes events only.

---

## Shared internal artifacts (not services)

| Artifact | Contents | Rule |
|---|---|---|
| `tre-tax-core` (Maven jar) | Pure Java GST calculation: inclusive/exclusive back-calculation, slab selection, CGST/SGST/IGST split, rounding. No Spring, no DB | Versioned; sales, purchase and catalog depend on a fixed version. Built independently from `backend/libraries/tre-tax-core` |
| `tre-service-commons` (Maven jar) | Problem-details error model, correlation ID filter, idempotency filter, outbox entity + relay, processed-event helper, JWT authority converter, audit AOP aspect | Infrastructure only, **no business logic**. Optional: you can vendor its sources into each service if you prefer zero shared jars |
| `tre-event-contracts` | JSON Schemas for every event (`docs/api-documentation/events/*.schema.json`) | Contracts are files, not a shared Java class library, so services do not couple through a jar |
