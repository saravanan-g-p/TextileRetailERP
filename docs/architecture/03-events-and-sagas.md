# Events and Sagas

## 1. Event envelope (all events)

```json
{
  "eventId": "0d6c1f0e-4a0b-4a77-9a8e-0f1c9d2b7e11",
  "eventType": "sales.invoice-posted",
  "eventVersion": 1,
  "occurredAt": "2026-11-28T10:15:30.123Z",
  "producer": "sales-service",
  "organizationId": 1,
  "locationId": 12,
  "aggregateType": "SalesInvoice",
  "aggregateId": "48213",
  "correlationId": "c-7f3e…",
  "causationId": "previous eventId or request id",
  "actor": { "type": "USER", "id": "u-1042" },
  "payload": { }
}
```

- **Topic naming:** `tre.{domain}.{event-name}.v{major}`, e.g. `tre.sales.invoice-posted.v1`. One topic per event type keeps consumers simple and retention per type explicit.
- **Partition key:** the aggregate that needs ordering. Stock events are keyed by `locationId` for transfers and by `aggregateId` for documents; consumers never assume cross-key ordering.
- **Serialization:** JSON with a JSON Schema per event in `docs/api-documentation/events/`. No schema registry in R1 (one less server); schemas are validated in contract tests.
- **Versioning:** additive fields keep the same major version; consumers ignore unknown fields. A breaking change creates a new topic `…v2`; the producer publishes both for one release; then v1 is retired.
- **Money and quantity** are strings of decimal numbers (`"2450.00"`, `"2.500"`) to avoid float rounding.

## 2. Producing reliably: transactional outbox

1. The service writes its business rows **and** an `outbox_event` row in the same MySQL transaction.
2. A relay (scheduled every 500 ms, configurable) selects unsent rows with `SELECT … FOR UPDATE SKIP LOCKED LIMIT 100`, publishes to Kafka with `acks=all` and idempotent producer enabled, then marks them `SENT`.
3. If Kafka is down, rows stay `PENDING`; an alert fires when the oldest pending row is older than 2 minutes.
4. Sent rows are purged after 7 days (configurable).

This guarantees: an event is published **if and only if** the business transaction committed (at least once).

## 3. Consuming reliably: idempotent consumers

- Each consumer inserts `eventId` into `processed_event (consumer_name, event_id)` with a unique key, **in the same transaction** as its business effect. A duplicate delivery hits the unique key, the transaction rolls back, the consumer logs `DUPLICATE_IGNORED` and acknowledges.
- Additionally, business uniqueness keys (e.g. stock ledger unique on source line + movement type) protect even if `processed_event` was purged.
- **Retry:** Spring Kafka `DefaultErrorHandler` with exponential backoff (1 s, 2 s, 4 s, 8 s, 16 s; then stop) for transient errors (DB timeout, lock timeout, deadlock).
- **Non-retryable** errors (validation failure, unknown variant): no retry; the consumer publishes a business rejection event if one is defined (e.g. `inventory.stock-receipt-rejected.v1`), otherwise sends the record to the **dead-letter topic** `{topic}.dlt` with the exception class, message and stack trace hash in headers.
- **DLT handling:** an admin endpoint in each service lists DLT records and replays a record after the cause is fixed. DLT records are never auto-deleted (retention 30 days, alert on any DLT record).
- Consumer offsets are committed only after the transaction commits.

## 4. Event catalog (Release 1)

| Event | Producer | Key payload fields | Consumers |
|---|---|---|---|
| `purchase.grn-posted.v1` | purchase | grnId, grnNumber, locationId, vendorId, poId, lines[lineId, variantId, txnUom, txnQty, factor, stockQty, unitCostExclTax, landedCostPerUnit, zone (SALEABLE or QC_HOLD), rolls[rollNo, labelledLength, measuredLength]] | inventory |
| `purchase.qc-completed.v1` | purchase | qcId, grnId, lines[grnLineId, acceptedQty, rejectedQty, rollNos] | inventory |
| `purchase.return-posted.v1` | purchase | returnId, reservationIds, lines[variantId, qty, rollNo, fromZone] | inventory |
| `purchase.invoice-posted.v1` | purchase | invoiceId, vendor, totals, taxes per line, price variance per GRN line | finance (R2), inventory (cost adjustment) |
| `inventory.stock-received.v1` | inventory | sourceType=GRN, sourceId, ledgerIds, rollIds | purchase |
| `inventory.stock-receipt-rejected.v1` | inventory | sourceId, reasonCode, detail | purchase |
| `inventory.stock-issued.v1` | inventory | sourceType (SALE, VENDOR_RETURN, …), sourceId, lines[variantId, qty, unitCost, value] | purchase, reporting (R2), finance (R2) |
| `inventory.sale-issue-failed.v1` | inventory | invoiceId, reasonCode | sales |
| `inventory.transfer-dispatched.v1` / `transfer-received.v1` | inventory | transfer number, lines, quantities, discrepancies | reporting (R2) |
| `inventory.stock-adjusted.v1` | inventory | adjustmentId, lines, value | finance (R2) |
| `inventory.stock-valuation-changed.v1` | inventory | variantId, oldAvgCost, newAvgCost, cause | reporting (R2) |
| `sales.invoice-posted.v1` | sales | invoiceId, number, locationId, customer (id only), lines[lineId, variantId, rollId, txnQty, stockQty, reservationId, taxableValue, taxes], tenders[method, amount] | inventory, finance (R2), reporting (R2) |
| `sales.invoice-voided.v1` | sales | invoiceId, reason | inventory (reverse issue), finance |
| `sales.return-posted.v1` | sales | returnId, originalInvoiceId, lines[variantId, rollId, qty, condition → zone], refund/credit note | inventory, finance |
| `sales.bill-abandoned.v1` | sales | billId, reservationIds | inventory |
| `catalog.variant-changed.v1` | catalog | variantId, productId, uom, trackingType, active, barcodes | inventory, purchase, sales |
| `catalog.price-changed.v1` | catalog | variantIds, priceListId, effectiveFrom | sales |
| `catalog.tax-rule-changed.v1` | catalog | hsn, effectiveFrom | sales, purchase |
| `organization.location-changed.v1` | organization | location snapshot | all |
| `organization.setting-changed.v1` | organization | key, scope, value, effectiveFrom | all |
| `organization.period-status-changed.v1` | organization | period, status | all posting services |

## 5. Sagas

### Saga A — GRN to stock (choreography)

| Step | Service | Action | Success | Failure | Compensation |
|---|---|---|---|---|---|
| 1 | purchase | Post GRN + outbox | GRN `POSTED`, `stockStatus=PENDING` | Validation error → 4xx, nothing posted | — |
| 2 | inventory | Consume `grn-posted`: create rolls, ledger rows, balances, average cost | Publish `stock-received` | Transient → retry; permanent → publish `stock-receipt-rejected` | None needed in inventory (nothing posted) |
| 3 | purchase | Consume `stock-received` | `stockStatus=POSTED` | Consume `stock-receipt-rejected` → `stockStatus=FAILED`, alert purchase manager | User fixes master data and **re-posts via a GRN correction** (reversal GRN + new GRN), never editing a posted GRN |

**Timeout:** a GRN with `stockStatus=PENDING` older than 10 minutes appears on the "Posting exceptions" screen and raises an alert.
**Reconciliation (nightly):** purchase lists GRN line ids posted in the last 3 days; inventory confirms a ledger row exists for each; mismatches are listed for action.

### Saga B — POS sale (orchestrated by sales-service, reservation pattern)

```mermaid
sequenceDiagram
    autonumber
    participant SAL as sales-service
    participant INV as inventory-service
    participant K as Kafka

    SAL->>INV: reserve(line, key) sync
    alt reserved
        INV-->>SAL: reservationId, expiresAt
    else insufficient or down
        INV-->>SAL: 409 or timeout
        SAL-->>SAL: line rejected, nothing to compensate
    end
    SAL->>SAL: finalize: invoice POSTED + outbox, one transaction
    SAL->>K: sales.invoice-posted.v1
    K->>INV: consume
    INV->>INV: convert reservations to SALE issue, ledger rows
    alt reservation missing or expired
        INV->>INV: try direct issue under lock
        alt stock available
            INV->>INV: issue posted, flag LATE_ISSUE
        else not available
            INV->>K: inventory.sale-issue-failed.v1
            K->>SAL: consume: exception queue, alert branch manager
        end
    end
```

| Situation | Behavior |
|---|---|
| Cashier removes a line | sales calls `release(reservationId)`; if that call fails, TTL expiry releases it |
| Bill abandoned | `sales.bill-abandoned.v1` releases all reservations; TTL as backstop |
| Finalize fails validation (price changed, tender mismatch) | Bill stays `DRAFT`, reservations stay, cashier corrects |
| sales crashes after finalize commit | Outbox delivers the event after restart |
| Reservation expired before finalize (cashier too slow) | Finalize first extends all reservations (`/extend`, sync). If any extension fails, finalize stops and the line must be re-added |
| `sale-issue-failed` (should be rare: reservation expired **and** stock gone) | Invoice stays valid (the customer has the goods and a legal invoice). Exception queue entry for a branch manager to resolve by a stock count/adjustment. **Never** silently creates negative stock |
| Duplicate finalize (double click, retry) | Same `Idempotency-Key` returns the original invoice |

**Retry policy:** reserve/release/extend retried up to 2 times with 200 ms then 600 ms backoff using the same idempotency key. Circuit breaker opens at 50 % failures over a 20-call window, half-open after 15 s.

### Saga C — Transfer (single service, no saga)

Transfers live in inventory-service, so dispatch (`CW SALEABLE → IN_TRANSIT`) and receipt (`IN_TRANSIT → branch SALEABLE / DISCREPANCY / DAMAGED`) are each one local transaction. This is the main reason for DEC-T04. Timeout handling: transfers `IN_TRANSIT` longer than the route's expected days (default 3) appear on an overdue list.

### Saga D — Customer return (choreography)

| Step | Service | Action | Failure / compensation |
|---|---|---|---|
| 1 | sales | Validate original invoice line, window, already-returned qty (row lock on invoice line), compute refund; post return + credit note / refund + outbox | Validation fails → nothing posted |
| 2 | inventory | Consume `return-posted`: ledger into RETURNS / DAMAGED / REJECTED zone per condition | Permanent failure (e.g. location closed) → DLT + alert. Financial return stands (the customer has been refunded); stock fixed by an adjustment with reason `RETURN_POSTING_FAILED` |

### Saga E — Purchase return (reservation pattern)

1. purchase reserves the rejected/returnable stock in inventory (sync, idempotent).
2. purchase posts return + debit note + outbox.
3. inventory consumes `return-posted`, converts the reservation to a `VENDOR_RETURN` issue, publishes `stock-issued`.
4. If step 2 fails, purchase releases the reservation (TTL backstop: 24 h for vendor returns).

### Saga F — Manufacturing material issue and FG receipt (R2)

Material issue uses the reservation pattern (like Saga E). FG receipt uses choreography (like Saga A). Rework/rejection are local to manufacturing until a stock-affecting event is published.

## 6. Reconciliation jobs

| Job | Schedule | Checks |
|---|---|---|
| Ledger vs balance | Nightly 02:00 IST | Recompute balances from ledger per variant × location × zone; any difference → alert (should be zero) |
| GRN posting | Nightly | Every GRN line has a ledger row |
| Sales issue | Nightly | Every invoice line has a `SALE` ledger row or an open exception |
| Reservations | Every minute | Expired reservations released |
| Outbox lag | Every minute | Oldest pending outbox row age |
| DLT | Every 5 minutes | Any new DLT record |
| In-transit ageing | Daily | Transfers past expected arrival |
