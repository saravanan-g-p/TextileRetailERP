# Running Status

Last updated: 1 Dec 2026 (IST). Release 1 built; verified in a Linux test environment; not yet run on Windows.

## Release 1: what is built

| Area | Backend | Frontend |
|---|---|---|
| Identity and access | OIDC authorization server, users, role scopes per location, password policy, supervisor overrides | Users and roles (admin-app), sign-in through the gateway |
| Organization | Organization and GSTIN, locations, transfer routes, fiscal periods, dated settings, approval rules, reason codes | Locations, settings (admin-app) |
| Catalog | Categories, HSN, provisional GST rule sets, products and variants, barcodes, prices with slab-gap warning | Products and variant generator, prices, HSN and tax rules (masters-app) |
| Purchase | Vendors with encrypted bank accounts, POs with approval bands, GRN with fabric rolls, QC | Orders, approvals inbox, goods receipts with rolls, QC (purchase-app); vendors (masters-app) |
| Inventory | Ledger, balances by zone, moving average cost, rolls and remnants, reservations, transfers with discrepancies, adjustments with maker-checker | Stock, rolls, ledger, transfers end to end, adjustments (inventory-app) |
| Sales | Terminals, shifts and cash, POS bills with reservations, discounts and overrides, GST invoices, tenders, returns, credit notes, same-day void | Billing, payment and receipt, invoices, returns, shift (pos-app) |

## Verification (actually run)

All on Linux with JDK 25, MySQL 8.4.2 (conda-forge build), Kafka 4.4.0 KRaft, Chromium via Playwright 1.63.0.

| Check | Result | Date |
|---|---|---|
| Backend `mvnw -B verify`, 10 modules | BUILD SUCCESS, 101 unit tests pass | 1 Dec 2026 |
| Frontend: all 6 apps build; `npm test` | builds OK; 10/10 | 1 Dec 2026 |
| Database: migrations from empty, constraint tests, 20-client reservation race, user isolation | 125 tables, 24 triggers; 63/63; 10 reserved / 10 refused; denied as designed | 1 Dec 2026 |
| Whole stack from empty schemas and empty Kafka: t_org, t_catalog, t_purchase, t_inventory, t_sales | 46/46, 38/38, 79/79, 78/78, 90/90 | 1 Dec 2026 |
| Browser test through the gateway (`dev`, HTTP) | 25/25 incl. a real POS cash sale | 1 Dec 2026 |
| Same browser test with the web tree and catalog-service in external Tomcat 11.0.27 | 25/25 | 1 Dec 2026 |
| Same browser test over HTTPS, gateway and identity on the `prod` profile | 25/25; cookies `Secure`, `HttpOnly`, `SameSite=Lax`; JSON logs | 1 Dec 2026 |
| Identity with a real PKCS12 signing keystore | JWKS key equals the keystore certificate's key | 1 Dec 2026 |
| Kafka topic script (partitions, compaction) | creates all 20 topics as the services define them | 1 Dec 2026 |
| `mysqldump` with the least-privilege backup account; restore into a scratch schema | all 7 schemas dumped; rows and 12/12 triggers restored | 1 Dec 2026 |

## Bugs the final verification found and fixed (1 Dec 2026)

1. Gateway `dev` profile routed the pages to `ng serve` ports, so the built web tree was never used. Live reload moved
   to a separate `ng-serve` profile (DEC-T73).
2. The gateway's CSP blocked Native Federation's module shim (`blob:` scripts): blank page. Fixed (DEC-T75).
3. The shell and remotes called `inject()` after an `await` in the app initializer (Angular NG0203): nothing rendered
   after sign-in. Fixed in all six apps.
4. POS compared the shift's cashier (username) with the numeric user id, so a cashier's own shift showed as "another
   cashier's shift" and billing was locked. Fixed.
5. Tomcat rewrite rules for the SPA fallback used Apache-style partial matches; Tomcat matches the whole path, so
   every file was answered with `index.html`. Fixed and verified on Tomcat 11.0.27.
6. The e2e scripts used the UTC date while the services use the India date, so they failed between midnight IST and
   midnight UTC. Fixed.

## Pending (needs you)

- **CA review** before statutory use: GST slab gap for inclusive prices (BR-TAX-09), place of supply (DEC-T58), GST
  on returns (DEC-T68), tax invoice / receipt / delivery challan formats, e-way bill thresholds. All are configurable
  and shown as provisional; no compliance claim is made.
- **A Windows test server**: run the deployment guide end to end (the PowerShell scripts have not been executed),
  then the e2e suites against it.
- Choice of Option A (one process per service, recommended) or Option B (one external Tomcat per service).
- A TLS certificate and DNS names for the gateway and the identity sign-in page.

## Not built yet / known gaps

- Component-level frontend unit tests (only the platform library has unit tests; the browser test covers the apps).
- Inventory: stock counts, roll splitting, nightly balance-drift job.
- Several services in one Tomcat as context paths (DEC-T76).
- Windows service registration is described in the guide but not scripted.
- Release 2/3 scope (manufacturing, finance, reporting) as planned in architecture/07.

## Decisions

See [decisions/decision-log.md](decisions/decision-log.md) (DEC-T01..T76) and
[decisions/business-rules-and-assumptions.md](decisions/business-rules-and-assumptions.md).

## History

- 1 Dec 2026: full verification on MySQL 8.4.2, browser test, Tomcat 11, HTTPS/prod profile; deployment guide,
  scripts, READMEs.
- 30 Nov 2026: sales returns, credit notes and void; all Angular screens.
- 29 Nov 2026: libraries, discovery, gateway, identity, organization, catalog, purchase, inventory, sales (first
  e2e chain on MySQL 8.0.46).
- 28 Nov 2026: Phase 3 data design; Phases 1 and 2 approved; Q1–Q3 answered (one GSTIN, 20 branches, 60 counters,
  about 2,00,000 SKUs, 15,000 bills per day at peak, online-only POS).
