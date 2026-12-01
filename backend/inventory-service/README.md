# inventory-service

Stock ledger, balances, reservations, fabric rolls, moving average cost, transfers and adjustments.
Port 8104 (dev), database `tre_inventory`, gateway prefix `/api/inventory`.

## Build and run (Windows or Linux)

```
mvn -o package                      # or mvnw package; builds target/inventory-service.war and runs unit tests
java -jar target/inventory-service.war --spring.profiles.active=dev
```

Secrets are never in this repository. Put them in `%TRE_CONFIG_DIR%\inventory-service.yml` (see
`deployment/configuration-templates/inventory-service.example.yml`) or environment variables:
`TRE_INVENTORY_DB_APP_PASSWORD`, `TRE_INVENTORY_DB_MIGRATOR_PASSWORD`. Requires MySQL, Kafka, discovery and identity.

## Rules the code enforces

- `stock_ledger` is insert-only (database triggers). `StockEngine` is the only writer of ledger and balances.
- Negative stock is impossible: every movement checks free stock under a row lock (BR-INV-02); the database CHECK is the backstop.
- Lock order everywhere: balance rows by (variant, location, zone), then rolls by id, then cost rows by variant, then reservations.
- Moving weighted average cost per variant, organization-wide (BR-INV-05). Receipts change it; issues and moves carry it.
- Rolls: remaining length is proven by the ledger; rolls travel whole; a cut below `fabric.remnant-threshold-meters` turns the rest into a REMNANT.

## API (all under `/v1`)

| Area | Endpoints |
|---|---|
| Stock | `GET balances`, `POST availability`, `GET rolls`, `GET rolls/{barcode}`, `GET ledger`, `GET reports/stock-valuation` |
| Reservations | `POST reservations` (idempotent by refType + refId; repeat to change quantity), `GET reservations/{id}`, `POST reservations/{id}/extend`, `POST reservations/{id}/release` |
| Transfers | `transfer-requests` (+ `/approve`, `/reject`, `/cancel`), `transfer-orders` (+ `/cancel`, `/short-close`, `/dispatch`, `/overdue`), `GET transfer-dispatches/{id}`, `POST transfer-dispatches/{id}/receive`, `GET transfer-discrepancies`, `POST transfer-discrepancies/{id}/resolve` |
| Adjustments | `adjustments` (+ `/approve` which posts, `/reject`) |

Dispatch and receive require an `Idempotency-Key` header.

## Event contracts

Consumed (payload fields; quantities are decimal strings):

| Topic | Payload |
|---|---|
| `tre.purchase.grn-posted.v1` | `grnId, grnNumber, locationId, receivedDate, lines[grnLineId, variantId, quantity, unitCost, zone, rolls[rollBarcode, length]]` |
| `tre.purchase.qc-completed.v1` | `qcInspectionId, grnId, locationId, lines[grnLineId, variantId, acceptedQty, rejectedQty, rolls[rollBarcode, accepted]]` |
| `tre.sales.invoice-posted.v1` | `invoiceId, invoiceNumber, locationId, businessDate, lines[lineId, variantId, stockQty, txnUom?, txnQty?, reservationId?, rollBarcode?]` |
| `tre.sales.bill-abandoned.v1` | `billId, reservationIds[]` |
| `tre.sales.return-posted.v1` | `returnId, returnNumber, locationId, businessDate, originalInvoiceId?, lines[returnLineId, originalInvoiceLineId?, variantId, quantity, targetZone (RETURNS, DAMAGED or REJECTED)]` → SALE_RETURN at the original issue cost; answer `inventory.stock-received` sourceType SALE_RETURN |
| `tre.sales.invoice-voided.v1` | `invoiceId, invoiceNumber, locationId, businessDate` → every SALE_ISSUE of the invoice reversed (SALE_VOID_RETURN, cut length back on its roll); answer `inventory.stock-received` sourceType SALE_VOID |
| `tre.catalog.variant-changed.v1`, `tre.organization.*` | reference copies |

Published:

| Topic | Payload |
|---|---|
| `inventory.stock-received.v1` / `stock-receipt-rejected.v1` | `sourceType: GRN, sourceId, ledgerIds, rollIds` / `reasonCode, reason` |
| `inventory.stock-issued.v1` | `sourceType: SALE, sourceId, sourceNumber, locationId, businessDate, lines[lineId, variantId, rollId, quantity, unitCost, value, ledgerId, lateIssue]` |
| `inventory.sale-issue-failed.v1` | `invoiceId, invoiceNumber, locationId, reasonCode, lines[lineId, variantId, quantity, available, reasonCode]` |
| `inventory.transfer-dispatched.v1`, `transfer-received.v1` | transfer, dispatch and receipt ids and numbers, lines |
| `inventory.stock-adjusted.v1` | `sourceType (STOCK_ADJUSTMENT or TRANSFER_DISCREPANCY), sourceId, locationId, netValue/value, lines` |

## Not in R1 yet

Stock counts (tables exist), customer-return and vendor-return consumers (arrive with sales returns and purchase
returns), roll splitting into child rolls, nightly ledger-vs-balance job (the check query is in `tools/e2e/t_inventory.py`).
