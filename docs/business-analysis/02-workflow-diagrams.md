# End-to-End Workflow Diagrams

All diagrams are Mermaid. They render in GitHub, GitLab, VS Code (Markdown Preview Mermaid Support extension) and IntelliJ (Mermaid plugin). Labels in brackets name the owning service (see architecture).

## 1. Vendor purchase

```mermaid
flowchart TD
    A["Purchase indent<br/>branch or HO, R2"] --> B["Vendor quotations, R2"]
    B --> C["Quotation comparison and selection, R2"]
    C --> D["Purchase order DRAFT"]
    A -. "R1: PO created directly" .-> D
    D --> E{"PO value within<br/>creator's limit?"}
    E -- yes --> F["PO APPROVED"]
    E -- no --> G["Approval by value band<br/>approver is not the creator"]
    G -- approved --> F
    G -- rejected --> D
    F --> H["Sent to vendor"]
    H --> I["Goods arrive at CW<br/>or branch if direct delivery enabled"]
    I --> J["GRN: count, measure rolls,<br/>capture vendor and measured length"]
    J --> K{"Received qty<br/>vs open PO qty"}
    K -- "within tolerance" --> L["GRN POSTED"]
    K -- "over tolerance" --> M["Over-receipt approval"]
    M -- approved --> L
    M -- rejected --> N["Excess returned at gate<br/>or held as unordered"]
    L --> O{"QC required<br/>for category?"}
    O -- no --> P["Stock into SALEABLE<br/>inventory ledger"]
    O -- yes --> Q["Stock into QC_HOLD"]
    Q --> R["QC inspection"]
    R -- accepted --> P
    R -- rejected --> S["Stock into REJECTED zone"]
    S --> T["Purchase return and debit note"]
    P --> U["Purchase invoice<br/>3-way match PO, GRN, invoice"]
    U --> V{"Price or qty<br/>variance?"}
    V -- none --> W["Invoice POSTED, payable created"]
    V -- "within tolerance" --> W
    V -- "beyond tolerance" --> X["Purchase manager review"] --> W
    W --> Y["Vendor payment, R2 finance"]
    F --> Z{"Remaining qty<br/>not needed?"}
    Z -- yes --> ZA["Short-close PO line"]
```

## 2. Goods receipt with roll capture (sequence)

```mermaid
sequenceDiagram
    autonumber
    actor WH as Warehouse staff
    participant UI as purchase-app
    participant GW as API Gateway
    participant PUR as purchase-service
    participant K as Kafka
    participant INV as inventory-service

    WH->>UI: Open PO, enter received qty, rolls and lengths
    UI->>GW: POST /api/purchase/v1/grns (Idempotency-Key)
    GW->>PUR: forward with user JWT
    PUR->>PUR: validate tolerance, approvals, open qty
    PUR->>PUR: one DB transaction: save GRN POSTED + outbox row
    PUR-->>UI: 201 GRN number
    PUR->>K: relay publishes purchase.grn-posted.v1
    K->>INV: consume
    INV->>INV: check processed_event, create rolls,<br/>ledger rows, balances in one transaction
    INV->>K: inventory.stock-received.v1
    K->>PUR: consume, mark GRN STOCK_POSTED
    Note over PUR,INV: If inventory rejects the event, it publishes<br/>inventory.stock-receipt-rejected.v1 and the GRN shows<br/>POSTING_FAILED for correction. Nothing is faked.
```

## 3. Branch stock request and transfer

```mermaid
flowchart TD
    A["Branch stock request<br/>branch manager"] --> B{"CW manager review"}
    B -- rejected --> A1["Request REJECTED with reason"]
    B -- "approved, full or partial" --> C["Transfer order APPROVED<br/>stock RESERVED at CW"]
    C --> D["Picking list printed"]
    D --> E["Pick and pack<br/>scan items, rolls"]
    E --> F["Dispatch: delivery challan<br/>CW SALEABLE to IN_TRANSIT"]
    F --> G["Status IN_TRANSIT<br/>not available anywhere"]
    G --> H["Branch receipt: scan received items"]
    H --> I{"Received equals<br/>dispatched?"}
    I -- yes --> J["IN_TRANSIT to branch SALEABLE<br/>status RECEIVED"]
    I -- "short or damaged" --> K["Good qty to branch SALEABLE<br/>short qty to DISCREPANCY<br/>damaged qty to branch DAMAGED"]
    K --> L["Discrepancy review<br/>CW confirms, HO approves above limit"]
    L -- "found at CW" --> M["DISCREPANCY back to CW"]
    L -- "write off" --> N["Write-off movement<br/>valued at cost"]
    L -- "carrier claim" --> O["Claim recorded, write-off on settlement"]
    M --> P["Transfer RECONCILED"]
    N --> P
    O --> P
    J --> P
    C --> Q{"Cancel before dispatch?"}
    Q -- yes --> R["Reservation released<br/>status CANCELLED"]
    F --> S["After dispatch: no cancel.<br/>Use a return transfer"]
```

## 4. POS sale

```mermaid
sequenceDiagram
    autonumber
    actor C as Cashier
    actor S as Supervisor
    participant POS as pos-app
    participant SAL as sales-service
    participant CAT as catalog-service
    participant INV as inventory-service
    participant K as Kafka

    C->>POS: Scan barcode or roll label, enter meters for fabric
    POS->>SAL: POST /bills/{draftId}/lines
    SAL->>CAT: price, MRP, HSN, tax rules (cached, event-invalidated)
    SAL->>INV: POST /reservations (Idempotency-Key = draftId+line)
    INV-->>SAL: reserved or 409 insufficient stock
    SAL-->>POS: line with net price and tax
    C->>POS: Apply discount
    alt Discount above cashier limit
        POS->>S: Override prompt
        S->>POS: Supervisor signs in for this action
        POS->>SAL: discount + override token
    end
    C->>POS: Tenders, e.g. cash 1000 + UPI 2450 with UPI ref
    POS->>SAL: POST /bills/{draftId}/finalize (Idempotency-Key)
    SAL->>SAL: revalidate prices, tax, tenders equal total<br/>one DB transaction: invoice POSTED + number + outbox
    SAL-->>POS: invoice, print receipt
    SAL->>K: sales.invoice-posted.v1
    K->>INV: consume: convert reservations to stock issue, ledger rows
    Note over SAL,INV: If finalize fails or is abandoned, reservations are released<br/>explicitly, or expire after the configured TTL (default 20 min).
```

## 5. Customer return and exchange

```mermaid
flowchart TD
    A["Customer brings item"] --> B{"Original bill available?"}
    B -- yes --> C["Scan invoice number"]
    C --> D{"Within return window<br/>and item returnable?"}
    D -- no --> X["Refuse, or manager exception<br/>with reason"]
    D -- yes --> E["Select lines and qty<br/>refund value = apportioned net paid"]
    B -- no --> F["Manager approval<br/>value = lowest price in last 90 days<br/>credit note only"]
    E --> G["Inspect condition"]
    F --> G
    G --> H{"Condition"}
    H -- resaleable --> I["Stock to branch RETURNS then SALEABLE"]
    H -- damaged --> J["Stock to DAMAGED"]
    H -- "vendor defect" --> K["Stock to REJECTED for purchase return"]
    I --> L{"Exchange?"}
    J --> L
    K --> L
    L -- yes --> M["New sale lines in same transaction<br/>difference collected or credit note issued"]
    L -- no --> N{"Refund mode"}
    N -- "cash, within limit" --> O["Cash refund from drawer"]
    N -- "card or UPI" --> P["Refund to same tender<br/>reference recorded"]
    N -- "credit note" --> Q["Credit note, 180 days, any branch"]
    M --> R["Return document POSTED<br/>GST reversed on returned lines"]
    O --> R
    P --> R
    Q --> R
```

## 6. Garment manufacturing (Release 2)

```mermaid
flowchart TD
    A["Design created<br/>version 1"] --> B["Sample made"]
    B --> C{"Sample approved?"}
    C -- no --> A2["New design version"] --> B
    C -- yes --> D["BOM per size<br/>fabric meters, buttons, thread, labels"]
    D --> E["Production order<br/>design version, size and color quantities"]
    E --> F["Material requirement<br/>check CMU raw material available"]
    F --> G["Material issue<br/>CMU raw stock to WIP, specific rolls"]
    G --> H["Cutting and tailor allocation<br/>job cards per tailor"]
    H --> I["Production entry<br/>completed, in rework, rejected per job card"]
    I --> J["Quality inspection"]
    J -- pass --> K["Finished goods receipt<br/>WIP to CMU FG, new variant barcodes"]
    J -- rework --> H
    J -- reject --> L["Rejected garments<br/>seconds or scrap"]
    G --> M["Unused material return<br/>WIP to CMU raw"]
    K --> N["Production costing<br/>material at average cost + piece-rate labour + overhead"]
    K --> O["Transfer to CW<br/>standard transfer flow"]
```

## 7. Document state machines

### 7.1 Purchase order

```mermaid
stateDiagram-v2
    [*] --> DRAFT
    DRAFT --> PENDING_APPROVAL: submit
    PENDING_APPROVAL --> APPROVED: approve
    PENDING_APPROVAL --> DRAFT: reject
    APPROVED --> PARTIALLY_RECEIVED: GRN posted
    PARTIALLY_RECEIVED --> RECEIVED: all lines received
    APPROVED --> AMENDMENT_PENDING: amend
    PARTIALLY_RECEIVED --> AMENDMENT_PENDING: amend open qty
    AMENDMENT_PENDING --> APPROVED: re-approved
    APPROVED --> CANCELLED: cancel, no receipts
    PARTIALLY_RECEIVED --> SHORT_CLOSED: close balance
    RECEIVED --> CLOSED: invoiced
    SHORT_CLOSED --> CLOSED: invoiced
    CLOSED --> [*]
    CANCELLED --> [*]
```

### 7.2 Transfer order

```mermaid
stateDiagram-v2
    [*] --> REQUESTED
    REQUESTED --> APPROVED: CW approves
    REQUESTED --> REJECTED: CW rejects
    APPROVED --> PICKING: pick started
    APPROVED --> CANCELLED: cancel
    PICKING --> CANCELLED: cancel
    PICKING --> DISPATCHED: full dispatch
    PICKING --> PARTIALLY_DISPATCHED: partial dispatch
    PARTIALLY_DISPATCHED --> DISPATCHED: rest dispatched or short-closed
    DISPATCHED --> RECEIVED: received in full
    DISPATCHED --> RECEIVED_WITH_DISCREPANCY: short or damaged
    RECEIVED_WITH_DISCREPANCY --> RECONCILED: discrepancy resolved
    RECEIVED --> RECONCILED
    RECONCILED --> [*]
    REJECTED --> [*]
    CANCELLED --> [*]
```

### 7.3 POS bill

```mermaid
stateDiagram-v2
    [*] --> DRAFT
    DRAFT --> DRAFT: add or remove line, reserve or release
    DRAFT --> ABANDONED: cashier cancels or TTL expires
    DRAFT --> POSTED: finalize, tenders equal total
    POSTED --> VOIDED: same-day void before shift close, supervisor
    POSTED --> PARTIALLY_RETURNED: return some lines
    PARTIALLY_RETURNED --> FULLY_RETURNED: remaining lines returned
    POSTED --> FULLY_RETURNED
    ABANDONED --> [*]
    VOIDED --> [*]
```
