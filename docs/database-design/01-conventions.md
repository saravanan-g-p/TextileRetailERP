# Phase 3 — Data Design: Conventions

Status: **Draft for review.** SQL migrations are written and executed against MySQL (see [04-migrations-and-verification.md](04-migrations-and-verification.md)). They will be copied unchanged into each service's `src/main/resources/db/migration/` in Phase 4.

Documents in this folder:
- **01-conventions.md**: this file.
- [02-er-diagrams.md](02-er-diagrams.md): ER diagram per service plus a cross-service reference map.
- [03-relationships-and-sample-records.md](03-relationships-and-sample-records.md): the relationships that matter, worked examples (100 m roll, GST invoice, transfer with shortage), sample records.
- [04-migrations-and-verification.md](04-migrations-and-verification.md): migration list, how to run, test results.
- `migrations/<service>/V*.sql`: the table definitions (the source of truth for columns, types, keys, constraints, indexes, comments).
- `tests/constraint-tests.sql`, `tests/concurrency-reservation-test.sql`.

## 1. Schemas

| Service | Schema | Flyway files |
|---|---|---|
| identity-service | `tre_identity` | V1 infrastructure, V2 identity, V3 authorization server, V4 roles and permissions |
| organization-service | `tre_organization` | V1 infrastructure, V2 organization, V3 settings and reason codes |
| catalog-service | `tre_catalog` | V1 infrastructure, V2 catalog, V3 UOMs |
| purchase-service | `tre_purchase` | V1 infrastructure, V2 reference copies and numbering, V3 purchase |
| inventory-service | `tre_inventory` | V1 infrastructure, V2 reference copies and numbering, V3 inventory |
| sales-service | `tre_sales` | V1 infrastructure, V2 reference copies and numbering, V3 sales, V4 payment methods |
| api-gateway | `tre_gateway` | Spring Session JDBC schema, created by Spring Session at scaffolding (not hand-written) |

## 2. Naming

- Tables and columns: `snake_case`, singular table names (`purchase_order`, not `purchase_orders`).
- Constraints are always named so errors are readable and tests can assert them: `pk_` (implicit), `fk_<table>_<target>`, `uk_<table>_<what>`, `ck_<table>_<rule>`, indexes `ix_<table>_<columns>`, full-text `ft_`.
- Enumerations are `VARCHAR` + `CHECK (col IN (...))`, not MySQL `ENUM`, so adding a value is an additive migration and the JPA mapping is a plain `@Enumerated(EnumType.STRING)`.

## 3. Data types

| Kind | Type | Why |
|---|---|---|
| Surrogate key | `BIGINT UNSIGNED AUTO_INCREMENT` | Compact, ordered inserts in InnoDB |
| Money | `DECIMAL(18,2)` | Exact; INR to the paisa |
| Unit cost / unit price on purchase | `DECIMAL(18,4)` | Weighted average and per-unit landed cost need more precision |
| Quantity | `DECIMAL(15,3)` | Meters to the millimetre; pieces with scale 0 checked by UOM |
| Rate (%) | `DECIMAL(5,2)` | 0.00 – 100.00 |
| Conversion factor | `DECIMAL(18,6)` | Exact product-specific conversions |
| Timestamps | `DATETIME(6)` stored in **UTC** | Microsecond ordering; no timezone conversion by MySQL |
| Business date | `DATE` in **Asia/Kolkata** | The day a bill belongs to (BR-ORG-02) |
| Flexible payloads | `JSON` | Event payloads, snapshots, setting values |
| Codes | `CHAR(n)` when fixed (GSTIN 15, PAN 10, state 2, FY 4) | Format checked by `REGEXP_LIKE` |

Character set `utf8mb4`, collation `utf8mb4_0900_ai_ci`, engine InnoDB everywhere.

## 4. Standard columns

| Column | On | Meaning |
|---|---|---|
| `created_at`, `created_by` | every business table | UTC time and user id (`sub` claim) or `system` |
| `updated_at`, `updated_by` | mutable tables | `updated_at` maintained by MySQL `ON UPDATE` |
| `version` | tables edited by people or by concurrent jobs | JPA `@Version` optimistic lock (DEC-T14) |
| `fy_code` | numbered documents | `2627` = FY 2026-27 |
| `status` | documents | Checked list matching the state machines in the workflow document |

Posted documents are never deleted. Insert-only tables (`stock_ledger`, `audit_log`) are protected by `BEFORE UPDATE/DELETE` triggers that raise an error, so not even a bug or a manual `DELETE` by the application user can change history.

## 5. Cross-service references

- A column like `variant_id` in purchase or sales holds catalog-service's id, but **has no foreign key**: the other schema belongs to another service and the database users cannot see it (verified: `tre_sales_app` gets `SELECT command denied` on `tre_inventory`).
- Where a service needs another service's data to enforce its own rules, it keeps a **local read-only copy** (`ref_location`, `ref_setting`, inventory's `ref_variant`), filled from events. Inside its own schema it can then use real foreign keys to the copy (inventory's ledger and balances reference `ref_variant`).
- Values that must be legally frozen on a document (HSN, GST rate, price, MRP, description, seller GSTIN) are **copied onto the document line** at posting time, not looked up later.

## 6. Integrity enforced by the database (not only by code)

| Rule | Mechanism |
|---|---|
| No oversell, no negative stock | `stock_balance` CHECK `on_hand >= 0 AND reserved <= on_hand`; `fabric_roll` CHECK `reserved_length <= remaining_length` |
| Available = on hand − reserved | `available_qty` is a **generated stored column** |
| No duplicate stock posting | `uk_stock_ledger_source (source_doc_type, source_line_id, movement_type, source_line_seq)` |
| A row is reversed at most once | `uk_stock_ledger_reversal` |
| Ledger and audit immutable | Triggers |
| One reservation per bill line | `uk_stock_reservation_source` |
| Same vendor bill not entered twice | `uk_purchase_invoice_vendor_bill (vendor_id, vendor_invoice_no, fy_code)` |
| Over-receipt needs approval | PO line CHECK `received <= ordered × (1 + tolerance) + approved extra` |
| Self-approval impossible | CHECK `approved_by <> created_by/requested_by` on PO, revisions, approvals, adjustments, counts, discrepancies, overrides, settings, vendor bank verification |
| Override token single-use | `uk_discount_override_grant` |
| One open shift per terminal | Unique on generated column `open_terminal_key` |
| Invoice number ≤ 16 chars, allowed characters | `VARCHAR(16)` + CHECK (BR-DOC-02) |
| Invoice and line arithmetic | CHECKs: `net = taxable + taxes + round-off`, `net = gross − discounts`, IGST vs CGST/SGST by supply type |
| Returns cannot exceed sold qty | CHECK `returned_qty <= quantity` |
| GSTIN format and state match | `REGEXP_LIKE` + `LEFT(gstin,2) = state_code` |

Rules that need several rows (price ≤ MRP across tables, non-overlapping effective dates, sum of tenders = invoice total, approval band selection) are enforced in the service layer inside the same transaction and covered by service tests in Phase 4/5.

## 7. Locking (DEC-T14)

- Stock postings lock `stock_balance` (and `fabric_roll`) rows with `SELECT … FOR UPDATE`, **always in ascending `(variant_id, location_id, zone)` order** to avoid deadlocks, then insert ledger rows and update the locked rows in one short transaction. Isolation: `READ COMMITTED`.
- Documents edited by people use optimistic locking (`version`); a stale save gets HTTP 409.
- Document numbers are allocated by locking the `document_series` row inside the posting transaction, so numbers are consecutive and a rolled-back posting does not burn a number.

## 8. Fabric roll barcodes

- `RG…` rolls are created at GRN by purchase-service (printed immediately at the warehouse).
- `RC…` rolls are child rolls created by inventory-service when a roll is split (partial-roll transfer). Prefixes are enforced by CHECK constraints so the two services can never collide.
