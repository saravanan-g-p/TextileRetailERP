# sales-service

POS billing for the branches: terminals, cashier shifts and cash, customers, draft bills with stock reservations,
discounts with supervisor approval, and posted GST tax invoices. Port 8105 (dev), database `tre_sales`, gateway
prefix `/api/sales`.

## Build and run (Windows or Linux)

```
mvn -o package                      # or mvnw package; builds target/sales-service.war and runs unit tests
java -jar target/sales-service.war --spring.profiles.active=dev
```

Secrets are never in this repository. Put them in `%TRE_CONFIG_DIR%\sales-service.yml` (see
`deployment/configuration-templates/sales-service.example.yml`) or environment variables:
`TRE_SALES_DB_APP_PASSWORD`, `TRE_SALES_DB_MIGRATOR_PASSWORD`. Requires MySQL, Kafka, discovery, identity, catalog
and inventory.

## How a sale works

1. A terminal is registered for a branch (`ADMIN_LOCATION_MANAGE`). The cashier opens a shift on it with an opening
   float. One open shift per terminal and per cashier.
2. The POS generates a `billUuid`. The first scan (`POST /v1/bills/{billUuid}/lines` with `terminalId`) creates the
   bill. Each line has a POS-generated `lineUuid`, so a repeated request never adds or reserves twice.
3. Each scan looks the code up (roll barcodes `RG…`/`RC…` at inventory, item barcodes or SKUs at catalog), takes the
   effective branch price, checks the quantity rules and reserves the stock at inventory (refType `POS_BILL_LINE`,
   refId = line uuid). Fabric is sold only from its roll barcode; a roll in the REMNANT zone sells at the remnant
   price, and taking the whole rest of a roll is allowed below the minimum cut.
4. Discounts (line or bill) up to the cashier's limit apply at once. Above it the API answers 403
   `SAL-403-DISCOUNT-LIMIT` with `overrideAction`, `referenceType` and `referenceId`; the POS asks a supervisor to sign
   in on the terminal (`POST /api/identity/v1/overrides`) and repeats the call with the token.
5. `POST /v1/bills/{billUuid}/finalize` (header `Idempotency-Key`) posts the invoice in one transaction: GST per
   line with tre-tax-core, round-off, tenders, invoice number and the `sales.invoice-posted` event. Inventory issues
   the stock and answers; the invoice's `stockStatus` becomes `ISSUED` or `EXCEPTION`.
6. A bill can be abandoned (or is abandoned after `tre.sales.abandon-after` idle); inventory releases its stock.
7. Closing the shift records the counted cash; expected cash and variance are computed.

## Returns, credit notes and void

- `GET /v1/returns/returnable?invoiceNumber=` shows what can still come back. `POST /v1/returns/quote` computes the
  value without posting. `POST /v1/returns` (header `Idempotency-Key`, permission `POS_RETURN`) posts it on the
  cashier's open shift. Settlement `REFUND` (refund tenders = value), `CREDIT_NOTE` or `EXCHANGE` (both issue a credit
  note; an EXCHANGE return is linked to the first invoice the note pays for).
- A return outside `return.window-days` answers 403 `SAL-403-RETURN-WINDOW`; cash above `return.cash-refund-limit`
  answers 403 `SAL-403-CASH-REFUND-LIMIT`. Both carry `overrideAction`, `referenceType` (`SALES_INVOICE`) and
  `referenceId` (invoice number); the POS gets a branch manager's approval and repeats the call with
  `windowOverrideToken` / `cashRefundOverrideToken`.
- Paying with a credit note: tender `CREDIT_NOTE` with the note number as `referenceNo`. `GET /v1/credit-notes/by-number`.
- `POST /v1/invoices/{id}/void` (header `Idempotency-Key`) with `reasonCode` and an `INVOICE_VOID` approval
  (403 `SAL-403-VOID-APPROVAL` without it). Rules in DEC-T67.

## Rules the code enforces

- Prices are GST-inclusive and frozen on the line at scan time (`bill_line.catalog_snapshot`).
- Amounts: gross = qty × price; line discount; bill discount apportioned by largest remainder so shares add up
  exactly; GST back-calculated per line on the post-discount value (slab per unit, BR-TAX-04); invoice rounded to the
  rupee when `pos.rounding.invoice-to-rupee` is on.
- **BR-TAX-09 (provisional):** an inclusive price in a GST slab gap is taxed per the setting
  `tax.inclusive-slab-gap.policy` (`HIGHER_RATE`, `LOWER_RATE` or `REJECT`). There is no default in code; the
  invoice audit entry records the slab-gap warning.
- Place of supply: the customer's GSTIN state for B2B invoices, the branch state for counter (B2C) sales. Different
  state → IGST, same state → CGST + SGST.
- Discount limit = the highest `pos.discount.max-percent` of the person's roles (category, then role, then
  organization scope). An override token must match action, document, location and requesting cashier, approve at
  least the percent, come from a supervisor whose own limit covers it, and is single use (unique grant id).
- Tenders must add up exactly to the total; card and UPI need their approval / UTR reference (BR-POS-04).
- `expectedNetTotal` on finalize: when the total changed since the cashier showed it, the sale is refused.
- Posted invoices, invoice lines, tenders and overrides cannot be deleted or edited (database triggers, V5); only an
  invoice's status fields and a line's `returned_qty` can change.

## API (all under `/v1`)

| Area | Endpoints |
|---|---|
| Terminals | `GET terminals`, `POST terminals`, `PUT terminals/{id}` |
| Shifts | `POST shifts`, `GET shifts/current?terminalId`, `GET shifts`, `GET shifts/{id}` (live summary), `POST shifts/{id}/cash-movements`, `POST shifts/{id}/close` |
| Customers | `GET customers?mobile=` or `?gstin=`, `GET customers/{id}`, `POST customers`, `PUT customers/{id}` |
| Bills | `GET bills?terminalId` (open drafts), `GET bills/{uuid}`, `POST bills/{uuid}/lines`, `PATCH bills/{uuid}/lines/{lineUuid}`, `DELETE bills/{uuid}/lines/{lineUuid}`, `POST bills/{uuid}/discount`, `PUT bills/{uuid}/customer`, `POST bills/{uuid}/abandon`, `POST bills/{uuid}/finalize` |
| Invoices | `GET invoices`, `GET invoices/{id}`, `GET invoices/by-number?number=`, `POST invoices/{id}/void` |
| Returns | `GET returns/returnable?invoiceNumber=`, `POST returns/quote`, `POST returns`, `GET returns`, `GET returns/{id}` |
| Credit notes | `GET credit-notes/by-number?number=`, `GET credit-notes/{id}` |

## Event contracts

Published (outbox): `tre.sales.invoice-posted.v1`, `tre.sales.bill-abandoned.v1`, `tre.sales.return-posted.v1` and
`tre.sales.invoice-voided.v1`, payloads as in `inventory-service/README.md` (`lineId` is the `sales_invoice_line.id`).

Consumed: `tre.inventory.stock-issued.v1` (sourceType SALE → stock status ISSUED), `tre.inventory.sale-issue-failed.v1`
(→ EXCEPTION), `tre.inventory.stock-received.v1` (SALE_RETURN → the return's stock POSTED; SALE_VOID → the invoice's
stock REVERSED), `tre.organization.*` (reference copies).

## Not in R1 yet

Returns without a bill (DEC-T64), receipt printing layout, X/Z report export.
