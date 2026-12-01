# Migrations and Verification

## 1. Migration files (Flyway, forward-only)

| Service | File | Contents |
|---|---|---|
| all six | `V1__infrastructure.sql` | `outbox_event`, `processed_event`, `idempotency_record`, `audit_log` + insert-only triggers |
| purchase, inventory, sales | `V2__reference_copies_and_numbering.sql` | `ref_location`, `ref_setting`, `document_series` |
| identity | `V2__identity.sql` | users, roles, permissions, role-permission, user role scopes, password history, login attempts, override grants |
| identity | `V3__authorization_server.sql` | OAuth2 authorization-server tables (**re-check against the Spring Security version pinned in Phase 4**) |
| identity | `V4__reference_roles_permissions.sql` | 13 default roles, 40 permissions, role matrix |
| organization | `V2__organization.sql` | organization, GST registration, locations, FY, periods, settings, approval rules, reason codes, transfer routes |
| organization | `V3__reference_settings_reason_codes.sql` | 17 setting definitions with BR ids and defaults, 33 reason codes |
| catalog | `V2__catalog.sql` | UOM, HSN, tax rules, categories, brands, sizes, colors, products, variants, barcodes, conversions, price lists |
| catalog | `V3__reference_uom.sql` | PCS, MTR, SET, DOZ, BDL, PRS |
| purchase | `V3__purchase.sql` | vendors, vendor items, PO, revisions, approvals, GRN, rolls, QC, purchase invoice, charges, returns, debit notes |
| inventory | `V3__inventory.sql` | ref_variant, fabric rolls, **stock ledger**, balances, reservations, item cost, transfers (request, order, dispatch, receipt, discrepancy), adjustments, counts |
| sales | `V3__sales.sql` | customers, payment methods, terminals, shifts, cash, bills, overrides, invoices, returns, credit notes, tenders, redemptions |
| sales | `V4__reference_payment_methods.sql` | CASH, CARD, UPI, CREDIT_NOTE |

Totals: 6 schemas, 123 tables, 14 triggers.

Rules for future migrations: never edit a released migration; add `V5__…`. Changes must be **expand then contract** (add new column, deploy code that writes both, backfill, then remove the old one in a later release) so an application rollback never needs a database rollback.

## 2. How to run locally (Windows)

```powershell
# 1. Create schemas and users (edit the CHANGE_ME passwords in a local copy first)
mysql -u root -p < database\development\create-schemas-and-users.sql

# 2. Migrations: in Phase 4 each service runs Flyway automatically at startup.
#    To apply them by hand now (example for inventory):
Get-ChildItem docs\database-design\migrations\inventory-service\V*.sql | Sort-Object { [int]($_.BaseName -replace '^V(\d+)__.*','$1') } |
  ForEach-Object { Get-Content $_.FullName -Raw | mysql -u tre_inventory_migrator -p tre_inventory }

# 3. Optional demo data (dev only)
mysql -u root -p < database\reference-data\dev-sample-data.sql

# 4. Database constraint tests (dev only; creates schema tre_dbtest)
mysql -u root -p < docs\database-design\tests\constraint-tests.sql
```

The `mysql` client must run with the default `--delimiter` handling so the `DELIMITER $$` blocks in the trigger definitions work (they do with `mysql < file`). Flyway handles them natively.

## 3. What was verified (28 Nov 2026, in my Linux environment)

| Check | Result |
|---|---|
| All 6 schemas migrate from empty, **as the restricted `*_migrator` users** | Pass: 123 tables, 14 triggers |
| Reference data migrations | Pass: 13 roles with permissions, 17 settings, 33 reason codes, 6 UOMs, 4 payment methods |
| Demo sample data loads across schemas | Pass |
| `constraint-tests.sql` | **63 of 63 pass**, and each failure test fails on the intended constraint (messages checked, not just "an error happened") |
| Concurrency: 20 parallel clients each reserving 1 unit of a 10-unit balance using the `FOR UPDATE` pattern | Exactly **10 RESERVED, 10 INSUFFICIENT**; final on hand 10, reserved 10, available 0 |
| Service user isolation | `tre_sales_app` reading `tre_inventory` → `SELECT command denied`; `tre_inventory_app` `DROP TABLE` → denied; `DELETE FROM stock_ledger` → blocked by trigger |

## 3a. Re-verified on MySQL 8.4.2 LTS (1 Dec 2026)

Run against a MySQL **8.4.2** server, from empty schemas, using the services' **current** Flyway migrations (`backend/*/src/main/resources/db/migration`, which add catalog V4, organization V4, identity V5 and sales V5 to the Phase 3 set):

| Check | Result on 8.4.2 |
|---|---|
| All migrations apply from empty | Pass: 125 tables, 24 triggers (the Phase 4 migrations added 2 tables and 10 posted-document guard triggers) |
| `dev-sample-data.sql` loads on top | Pass (after making its `RETAIL` price list insert `INSERT IGNORE`, since catalog V4 now seeds it) |
| `constraint-tests.sql` | **63 passed, 0 failed, 63 total** |
| Concurrency: 20 parallel clients reserving 1 unit of 10 | **10 RESERVED, 10 INSUFFICIENT**; on hand 10, reserved 10, available 0 |
| Service user isolation | `tre_sales_app` reading `tre_inventory` → error 1142; `tre_inventory_app` `DROP TABLE` → error 1142; `DELETE FROM stock_ledger` → error 1644 (trigger) |
| Whole application stack on 8.4.2 (Flyway at startup, fresh Kafka) | End-to-end suites: organization 46/46, catalog 38/38, purchase 79/79, inventory 78/78, sales 90/90 |

The 8.4 server here is the conda-forge Linux build of MySQL Server 8.4.2 (the Oracle download is blocked by this environment's network policy), not the Windows MSI. SQL behaviour is the same across platforms; the Windows install steps themselves are covered in the deployment guide but were not executed here.

**Limitations, stated plainly**

- The 28 Nov run was on MySQL 8.0.46; section 3a repeats it on 8.4.2.
- The authorization-server tables (identity V3) were created successfully, but whether they exactly match Spring Security 7's JDBC repositories can only be proven when identity-service starts in Phase 4.
- These are **database** guarantees. Multi-row rules (tender sum = invoice total, price ≤ MRP across tables, no overlapping effective dates, approval band selection, slab selection) are service-layer rules and will be tested in Phase 4/5.

## 4. Finding during verification: binary logging and triggers

With binary logging on (MySQL's default), a non-SUPER user cannot create triggers: Flyway fails with `ERROR 1419 You do not have the SUPER privilege and binary logging is enabled`. I reproduced it here. The fix is `SET PERSIST log_bin_trust_function_creators = 1`, now included in `create-schemas-and-users.sql` (decision DEC-T29). The alternative is to give the migrator accounts SUPER, which is worse.
