# Phase 1 — Business Analysis

Textile Retail ERP · Version 0.1 (for review) · 28 Nov 2026
Status: **Draft for approval. No application code has been written.**

Related documents:
- Workflow diagrams: [02-workflow-diagrams.md](02-workflow-diagrams.md)
- Business rules and assumptions: [../decisions/business-rules-and-assumptions.md](../decisions/business-rules-and-assumptions.md)
- Decision log: [../decisions/decision-log.md](../decisions/decision-log.md)
- Architecture: [../architecture/01-architecture-overview.md](../architecture/01-architecture-overview.md)

---

## 1. The business in plain words

This is a **multi-branch textile retailer** in India. Most of its money is made by **buying finished goods from vendors and selling them in its own showrooms**. A small **in-house tailoring unit** also makes its own shirts, trousers and churidars, and those finished garments are sold through the same showrooms.

The physical network is:

- **Head Office (HO)**: owns masters (products, prices, vendors), approvals, purchasing, finance and reports. Holds no stock.
- **Central Warehouse (CW)**: receives almost all vendor goods, stores them, and supplies branches.
- **Central Manufacturing Unit (CMU)**: holds raw material (fabric, buttons, zips, thread, labels), work in progress and freshly made garments. Sends finished garments to CW.
- **Branches / showrooms**: each has its own stock location, sells via POS, receives transfers, handles customer returns.
- **Vendors**: supply finished goods (and, for the CMU, raw material).
- **Customers**: mostly walk-in retail (B2C), some identified customers, occasional B2B or bulk orders.

What makes textiles different from generic retail, and therefore drives the design:

1. **Mixed units.** Fabrics are bought, stored and sold **by the meter, at roll level**, with partial cuts. Garments and sarees are sold **by the piece**. Some items are bought in one unit and sold in another (for example bought by the bundle or dozen, sold by the piece).
2. **Variants.** Garments explode into **size × color** variants; each variant needs its own barcode and stock.
3. **High SKU churn, seasonality.** Festive seasons (Deepavali, Pongal/Sankranti, Onam, wedding season) create huge peaks. Unsold seasonal stock becomes slow-moving or dead stock fast, so ageing reports matter.
4. **Value-dependent GST.** For many garments the GST rate depends on the **sale value per piece**, so the tax rate can change after a discount. Tax cannot be a fixed rate on the product.
5. **MRP-led pricing.** Pre-packaged goods carry a printed MRP inclusive of all taxes. Selling above MRP is not allowed; selling below MRP (discounts) is common.
6. **Shrinkage and measurement loss.** Fabric rolls are rarely exactly the labelled length, and cutting creates small remnants.

## 2. Confirmed requirements

These are stated directly in the brief. They are requirements, not assumptions.

### 2.1 Organization
- One organization with HO, one CW, one separate CMU, multiple branches, each branch with its own stock location.
- Multiple vendors. Customers buy through POS and, where required, through sales orders.

### 2.2 Products and units
- Categories: readymade garments, sarees, plain fabrics, other textile products.
- Plain fabric: bought, stored and sold by meter, with roll-level inventory and partial cuts (100 m roll, sell 2.5 m, roll retains 97.5 m).
- Other products: normally by piece.
- Product-specific units and explicitly configured conversions. Original purchase, stock and sales units preserved in history.
- Vendor-bought and internally made finished goods share one inventory and are equally transferable and sellable.

### 2.3 Purchase
- Indent → quotation → comparison/selection → PO → GRN → QC (when applicable) → purchase invoice → vendor payment → purchase return / debit note.
- Partial receipts; over-receipt only with configurable authorization; cancellation and amendment rules; vendor-specific product codes; prices, taxes, discounts, freight and landed costs; vendor returns; direct vendor delivery to a branch (if enabled); approval workflow based on configurable limits.

### 2.4 Warehouse and transfers
- Branch stock request → approval → CW picking → dispatch → in transit → branch receipt → shortage/damage → reconciliation.
- Transfers between permitted locations, partial dispatch/receipt, in-transit inventory, discrepancy approval, cancellation only where rules permit, full audit of who requested, approved, dispatched and received.
- Dispatched stock is not available at the receiving branch until receipt is recorded.

### 2.5 Retail sales
- POS with barcode/product selection, price and discount validation, stock check, payment, invoice, stock issue, receipt.
- Cash, card, UPI and configurable methods; split payments; role/limit-based discount authorization; returns, exchanges, refunds, credit notes; receipt printing; customer details; optional loyalty.
- **Offline POS is not in scope** unless separately designed and approved.

### 2.6 Manufacturing (garments only)
- Design → sample approval → BOM → production order → material issue → tailor allocation → production entry → QC → rework/rejection → FG receipt → transfer to CW.
- Designs with versions, sizes, colors, BOM, material issue/return, tailor allocation, produced/rejected/reworked quantities, costing, FG inventory, traceability FG → production order → material issue.
- No weaving, knitting or dyeing.

### 2.7 Returns
- Vendor returns and customer returns handled separately. Customer returns reference the original sale when available. Configurable rules for resaleable, damaged and rejected goods. Auditable stock and financial effects.

### 2.8 Finance and reporting
- Vendor payments, customer receipts/refunds, expenses, sales/purchase summaries, stock valuation, stock movement, branch-wise stock and sales, margin, slow-moving/dead stock, manufacturing cost, GST reports, audit/approval reports.
- No claim of statutory compliance without validated rules. Tax and accounting rules configurable and reviewable.

### 2.9 Inventory integrity
- Stock ledger is the auditable source of truth; balances are a controlled projection.
- On-hand, reserved, available (= on-hand − reserved), in-transit, damaged/quarantined, roll remaining length.
- No overselling, no duplicate movements, no negative stock unless an approved rule exists.
- Posted stock and financial transactions are never deleted; reversal/cancellation/adjustment documents only.

### 2.10 Technology and operations (summary)
Angular 22 + Module Federation, Java 25, Spring Boot, Maven, JPA/Hibernate, Spring Security with OAuth2/OIDC and JWT, OpenFeign, Resilience4j, Eureka, Kafka, sagas, Actuator, OpenAPI, MySQL with a database per service, Flyway/Liquibase, Windows development, Tomcat hosting, no Docker/Kubernetes/cloud requirement, manual Git. Version findings: [../decisions/version-verification.md](../decisions/version-verification.md).

## 3. Common Indian business rules applied as defaults

Every rule here is a **starting default**, recorded with an ID in [business-rules-and-assumptions.md](../decisions/business-rules-and-assumptions.md). None is a claim of statutory compliance; a practising Chartered Accountant / GST practitioner must review the tax and invoicing rules before go-live.

| Area | Default |
|---|---|
| Currency / timezone | INR, 2 decimal places for money. Asia/Kolkata for business dates; all timestamps stored in UTC. |
| Financial year | 1 April to 31 March. Documents carry the FY they belong to. FY closing locks posting into a closed FY. |
| Document numbering | Per document type, per location, per FY. GST tax invoice numbers kept **within 16 characters**, consecutive and unique per FY, using only letters, digits, `-` and `/`. Example: `B01/2627/000123` (15 characters). |
| GST structure | CGST + SGST for intra-state supply, IGST for inter-state supply, decided by **place of supply vs. the supplying location's state**. Rates come from a tax-rule table keyed by HSN, effective date and (where applicable) **value slab per unit**. No rate is hard-coded. |
| Retail pricing | POS prices are **GST-inclusive** (MRP and selling price include tax); the system back-calculates taxable value. Purchase prices are **GST-exclusive** by default. Selling price can never exceed MRP for items that carry an MRP. |
| Discounts | Discount reduces taxable value on the invoice. Line discount and bill discount allowed; bill discount is apportioned to lines by value before tax is computed. |
| Rounding | Line tax computed per line to 2 decimals; invoice total rounded to the nearest rupee with a separate round-off line (configurable). |
| B2C vs B2B | Walk-in sales are B2C. If a customer gives a GSTIN, the invoice is B2B and must capture GSTIN, legal name and place of supply. |
| Vendor credit period | Per vendor, default 30 days from invoice date. |
| TDS / TCS | Not calculated in Release 1. Recorded as a known gap (see §10). |
| Stock valuation | **Moving weighted average cost**, per variant, organization-wide. Inter-location transfers move stock at cost and do not change it. |
| Negative stock | **Not allowed** anywhere by default. |
| Customer returns | Allowed within **7 days** with the original bill (configurable). Without a bill, only exchange for credit note, at the lowest selling price of the last 90 days, with manager approval. |
| Refund mode | Cash sales refunded in cash up to a limit (default ₹2,000), above that by credit note or bank transfer. Card/UPI sales refunded to the same tender (recorded as a manual reversal reference), or as credit note. |
| Credit notes (customer) | Valid 180 days, usable at any branch, single use with partial redemption allowed and balance carried. |
| Cut fabric returns | **Cut fabric is non-returnable** by default except for manufacturing defects approved by a manager. |
| Approval limits (PO) | ≤ ₹50,000 purchase executive; ≤ ₹5,00,000 purchase manager; above that, owner/director. Configurable per organization. |
| Discount limits (POS) | Cashier up to 5 %, floor supervisor up to 15 %, branch manager up to 30 %, above that HO approval. Configurable per role and per category. |
| Over-receipt tolerance | Piece goods: 0 %. Meter goods: ±2 % per roll (roll lengths vary), above that purchase manager approval. |
| Fabric cutting | Minimum cut and cut increment configurable per product (default: minimum 0.5 m, increment 0.05 m). A roll remainder below 1.0 m becomes a **remnant / cut piece** that can be sold at a remnant price. |
| Inter-state stock transfer | Blocked by default. In Release 1 all locations are assumed to be in **one state under one GSTIN**. See essential question Q1. |

## 4. Missing decisions and proposed defaults

These are gaps in the brief. Each has a default so work is not blocked. "Essential" means I genuinely need your answer before scaffolding; everything else proceeds with the default.

| # | Missing decision | Proposed default | Essential? |
|---|---|---|---|
| M1 | Are all locations in one state with one GSTIN? | **Confirmed 28 Nov 2026:** single state, single GSTIN. Branch transfers move on a **delivery challan**, not a tax invoice. | Answered (Q1) |
| M2 | Scale: number of branches, POS terminals, SKUs, bills per day at peak. | **Confirmed 28 Nov 2026:** 20 branches, 60 POS counters, about 2,00,000 active SKUs, about 15,000 bills/day at festive peak. | Answered (Q2) |
| M3 | Is branch internet reliable enough for online-only POS? | **Confirmed 28 Nov 2026:** POS is online-only; offline sales are not required. | Answered (Q3) |
| M4 | Where does accounting live long term: in this ERP, or exported to existing accounting software (for example Tally)? | Release 1 produces auditable documents and accounting events only. Full general ledger decision deferred to Release 2. | No (decide before R2) |
| M5 | Stock valuation method. | Moving weighted average (Ind AS 2 permits weighted average and FIFO). Chosen once at go-live, not switchable mid-year. | No |
| M6 | Barcode format and label printing. | Internal EAN-13-compatible numbers with an organization prefix for variants; Code-128 roll labels for fabric rolls. Vendor barcodes accepted as alternate barcodes. Labels printed from browser to thermal label printers. | No |
| M7 | Receipt printers. | 80 mm thermal printers driven by the browser's print dialog using a print-optimized receipt page. No native printer driver integration in R1. | No |
| M8 | Card / UPI integration. | Standalone card machines and UPI QR. POS records tender type, amount and the terminal's reference number. No payment-gateway API integration in R1. | No |
| M9 | Pricing scope. | One price list per organization with optional branch-level price overrides. Price changes are effective-dated. | No |
| M10 | Customer master depth. | Mobile number as the lookup key, name optional, GSTIN optional. Consent flag for marketing. | No |
| M11 | Loyalty. | Out of scope for R1. | No |
| M12 | Sales orders (bulk / B2B / alteration). | Out of scope for R1. POS invoices only. | No |
| M13 | Who can approve transfer discrepancies? | Branch manager records, CW manager confirms, HO inventory controller approves write-off above ₹5,000 value. | No |
| M14 | QC on vendor receipts. | QC optional per product category (default on for garments and sarees, off for "other"). Goods await QC in a **QC-HOLD** status and are not sellable or transferable until accepted. | No |
| M15 | Direct vendor delivery to branch. | Disabled by default; enabled per vendor and per branch. GRN is then done at the branch. | No |
| M16 | Alterations / stitching service for customers. | Out of scope. | No |
| M17 | Gift vouchers. | Out of scope for R1 (configurable payment method later). | No |
| M18 | Physical stock count (cycle count / annual stock take). | Stock count documents with variance posting in R1 (needed to keep balances honest). | No |
| M19 | E-invoicing and e-way bill. | Not integrated in R1. Data captured so it can be added. Applicability depends on turnover and transaction type; must be confirmed by your CA. | No (but a go-live blocker if applicable) |
| M20 | Multiple organizations / franchise. | Single organization. Schema carries `organization_id` so a second entity can be added without redesign, but multi-entity accounting is not built. | No |

## 5. Risks and edge cases

### 5.1 Business and statutory risks

| ID | Risk | Why it matters | Mitigation |
|---|---|---|---|
| R-B01 | **Value-slab GST** on garments: the rate depends on the per-piece sale value, so a discount can move an item to a different rate. | Wrong tax on thousands of bills; liability falls on the business. | Tax engine applies slabs to the **post-discount per-unit taxable value**. Rules effective-dated. Test cases at each slab boundary. Rates and thresholds must be re-confirmed against the current GST notifications by your CA. |
| R-B02 | Inter-state branches or warehouse. | An inter-state stock transfer between distinct GST registrations is a taxable supply requiring a tax invoice and possibly an e-way bill. | Blocked until configured (Q1). |
| R-B03 | E-invoice / B2C dynamic QR / e-way bill applicability. | Non-compliance penalties. | Out of R1, captured as a go-live checklist item. |
| R-B04 | Building a full accounting system. | Double-entry GL, GST returns and bank reconciliation are a large product on their own; doing it badly costs more than not doing it. | Decide in R2 whether to build or export (M4). My recommendation is to integrate with your existing accounting software unless you plan to sell this ERP. |
| R-B05 | Online-only POS. | A network outage stops billing on peak days. | Dual ISP / 4G backup per branch; a documented manual-bill-book fallback with later entry (as a separate, controlled "late entry" invoice type, not offline sync). |
| R-B06 | Fraud via discounts, returns and voids. | The most common retail leakage. | Role limits, separation of duties, mandatory reasons, override audit, return-to-original-tender, daily exception report. |
| R-B07 | Landed cost after sale. | Freight invoices often arrive after goods are sold, so cost has to be adjusted on stock that is partly gone. | R1: landed cost entered on the GRN / purchase invoice before or at receipt. R2: post-receipt landed cost adjustment that revalues remaining stock and expenses the sold portion. |

### 5.2 Inventory edge cases

1. **Roll length mismatch.** Vendor says 100 m, measured 98.6 m. Record both; post the measured length; the 1.4 m difference becomes a vendor shortage claim (debit note candidate) if above tolerance.
2. **Cut beyond remaining length.** A 2.5 m cut requested from a roll with 2.3 m. Must be rejected, never silently split across rolls. Cashier picks another roll or sells 2.3 m.
3. **Two cashiers cutting the same roll.** Concurrent cuts on one roll. The roll row is locked during reservation; the second request sees the reduced remaining length.
4. **Remnants.** A cut that leaves 0.4 m. Remaining piece is flagged as remnant and repriced by rule.
5. **Sale of the last unit at two counters.** Reservation with a row lock on the balance; the second sale fails with "insufficient stock", not a negative balance.
6. **Partial dispatch / partial receipt / damaged in transit.** Each dispatched line has dispatched, received, short and damaged quantities; short and damaged quantities sit in a **discrepancy** state until approved, then are written off or claimed.
7. **Transfer cancellation after dispatch.** Not allowed as a cancel; must be handled as a **return transfer** so stock movements stay auditable.
8. **Customer returns an item bought at another branch.** Allowed (default); stock returns to the receiving branch; sales attribution stays with the original branch, the return is booked at the returning branch.
9. **Return of an item whose price was discounted at a bill level.** Refund equals the apportioned net paid for that line, not the MRP.
10. **Exchange with price difference.** Modelled as return + new sale in one transaction; difference collected or issued as credit note.
11. **Duplicate barcode scans / double-click on "Pay".** Idempotency key per POS bill attempt; duplicate submits return the original result.
12. **GRN posted twice through a retry.** Ledger uniqueness on (source document line, movement type) blocks the second posting.
13. **Price change during an open bill.** Bill uses the price at the time the line was added; final validation at payment rejects if the price changed beyond tolerance, prompting the cashier.
14. **Unit conversions with rounding.** Bought by "bundle of 10 pieces", sold by piece: conversion factors are exact integers or exact decimals; conversions that create fractional pieces are rejected.
15. **Manufacturing over-consumption.** Issued 50 m for 20 shirts, used 52 m. Extra issue requires a supplementary issue with a reason; variance shown in production cost report.
16. **Year-end.** A bill at 23:59 on 31 March and a return on 2 April cross FYs: return document belongs to the new FY and references the old invoice.

### 5.3 Technical risks (detailed in Phase 2)

| ID | Risk | Mitigation |
|---|---|---|
| R-T01 | Too many microservices for a small team to run on Windows without containers. | Smallest sensible set: 6 business services + gateway + discovery in R1 (see architecture). |
| R-T02 | POS depends on inventory-service being up. | Two inventory-service instances behind client-side load balancing; clear "cannot bill" error; no fake fallback. |
| R-T03 | Kafka on Windows in production. | Kafka does not treat Windows as a well-supported production platform. Recommend a small Linux VM for Kafka in production. |
| R-T04 | All WARs in one Tomcat share one JVM: one memory leak stops every service. | Separate Tomcat instances per service group, or run services as executable WARs (same artifact, own JVM). See deployment doc. |
| R-T05 | Native Federation major rework at Angular 22 ("v4"). | Pin exact versions; isolate federation setup in the shell and a single shared config so a future migration touches few files. |
| R-T06 | Integration tests without Docker. | Local MySQL test schema + embedded Kafka as default; Testcontainers as an optional profile. |

## 6. Master data and business documents

### 6.1 Master data (owner service in brackets; see architecture)

| Master | Key fields | Owner |
|---|---|---|
| Organization | Legal name, trade name, PAN, GSTIN(s), state code, address, FY settings | organization |
| Location | Code, type (HO, CW, CMU, BRANCH, IN_TRANSIT, VIRTUAL), state, GSTIN, address, active | organization |
| Stock zones (sub-locations) | SALEABLE, QC_HOLD, DAMAGED, QUARANTINE, RETURNS, REMNANT, WIP | inventory |
| Financial year & periods | Start/end, open/closed | organization |
| Document series | Doc type, location, FY, prefix, next number, padding | owning service (each service numbers its own documents) |
| Business rule settings | Key, value, scope (org/location/role), effective date | organization |
| Users, roles, permissions, location scopes | | identity |
| Product category tree | Garments > Men > Shirts, Sarees > Silk, Fabrics > Cotton | catalog |
| Product (style) | Code, name, category, brand, HSN, stock UOM, tracking type (PIECE / ROLL), QC required, manufactured/purchased | catalog |
| Variant (SKU) | Product, size, color, barcode(s), MRP | catalog |
| Size and color sets | Size scales (S–XXL, 28–44), color list | catalog |
| Units of measure | PCS, MTR, SET, DOZ, BDL; decimal precision | catalog |
| UOM conversions | Product-specific, from/to, exact factor | catalog |
| HSN and tax rules | HSN, rate, value slab from/to, effective from/to | catalog (tax rules table) |
| Price list | Variant, selling price, effective from, location override | catalog |
| Vendor | Name, GSTIN, state, PAN, bank (masked), credit days, contact, status | purchase |
| Vendor item codes | Vendor, variant, vendor code, last price | purchase |
| Customer | Mobile, name, GSTIN, state, consent | sales |
| Payment methods | CASH, CARD, UPI, CREDIT_NOTE, plus configurable | sales |
| Discount rules | Role, category, max %, approval role | sales |
| Tailors / work centres | (R2) | manufacturing |
| Designs, BOM | (R2) | manufacturing |

### 6.2 Business documents

| Document | Purpose | Stock effect | Financial effect | Release |
|---|---|---|---|---|
| Purchase indent | Internal request to buy | none | none | R2 |
| Vendor quotation + comparison | Price selection | none | none | R2 |
| Purchase order (PO) | Commitment to vendor | none | commitment only | R1 |
| PO amendment | Versioned change of open PO | none | none | R1 |
| Goods receipt note (GRN) | Physical receipt | + CW (or branch) into SALEABLE or QC_HOLD | inventory value | R1 |
| QC inspection | Accept / reject received goods | QC_HOLD → SALEABLE or → REJECTED | none | R1 |
| Purchase invoice | Vendor bill, 3-way match | price variance adjusts cost | payable | R1 |
| Purchase return / debit note | Goods back to vendor | − location | reduces payable | R1 |
| Vendor payment | Settle payable | none | cash/bank out | R2 |
| Branch stock request | Branch asks for stock | none (optional reservation at CW on approval) | none | R1 |
| Transfer order / dispatch (delivery challan) | Move stock | source → IN_TRANSIT | none (at cost) | R1 |
| Transfer receipt | Branch receives | IN_TRANSIT → destination; short/damaged → DISCREPANCY | none | R1 |
| Discrepancy resolution | Approve write-off or claim | DISCREPANCY → write-off or back | write-off expense | R1 |
| Stock adjustment | Approved correction | ± location | gain/loss | R1 |
| Stock count | Physical count + variance | ± variance after approval | gain/loss | R1 |
| POS sales invoice | Sale to customer | − branch SALEABLE | revenue, GST output, tender receipts | R1 |
| Customer return / credit note | Return | + RETURNS zone → SALEABLE or DAMAGED after inspection | revenue reversal, GST reversal, refund or credit note liability | R1 |
| Exchange | Return + sale in one transaction | both | net | R1 |
| Cash drawer / shift close (Z-report) | Cash control per counter | none | cash reconciliation | R1 |
| Production order, material issue/return, job card, production entry, QC, FG receipt | Manufacturing | raw → WIP → FG | production cost | R2 |
| Expense voucher | Branch / HO expenses | none | expense | R2 |

## 7. End-to-end workflow diagrams

All workflow diagrams (Mermaid) are in **[02-workflow-diagrams.md](02-workflow-diagrams.md)**:

1. Vendor purchase (indent to debit note)
2. Goods receipt with roll capture and QC
3. Branch stock request and transfer, including discrepancies
4. POS sale with split payment and discount approval
5. Customer return and exchange
6. Garment manufacturing
7. Document state machines (PO, transfer, POS invoice)

## 8. Stock, UOM, approval and accounting rules

### 8.1 Stock model

**The ledger is the truth.** Every movement is an immutable row in `stock_ledger` with: organization, variant, roll (if fabric), quantity (signed), UOM, from location/zone, to location/zone, movement type, reference document type/id/line id, business date, posted-at timestamp (UTC), actor (user or system), status (POSTED / REVERSED), unit cost, value. Corrections are new reversing rows that reference the original.

**Balances are a projection** in `stock_balance` keyed by (variant, location, zone) and, for fabric, `fabric_roll` holds the remaining length per roll. Both are updated **in the same database transaction** as the ledger rows, so they can never drift inside one service. A nightly job recomputes balances from the ledger and alerts on any difference (it should always be zero).

Quantities per (variant, location):

| Quantity | Definition |
|---|---|
| On-hand | Sum of ledger quantities in SALEABLE zone |
| Reserved | Sum of active reservations (POS bills in progress, approved transfer picks, purchase returns in progress) |
| **Available** | On-hand − reserved. The only number used for "can I sell / dispatch this?" |
| In-transit | Stock in the IN_TRANSIT virtual location, tracked per transfer, never available to anyone |
| QC hold | Received, awaiting inspection; not available |
| Damaged / quarantine | Not available; can be returned to vendor, written off or sold as seconds by an explicit movement |
| Remnant | Fabric pieces below the remnant threshold; sellable at remnant price only |

**Hard rules**
- No movement may make SALEABLE on-hand or available negative (DB check + service check under a row lock).
- Stock dispatched on a transfer is in IN_TRANSIT and is **not** visible as available at the destination until receipt.
- Every posting carries an idempotency key; the same source line + movement type can be posted only once (unique constraint).
- Posted rows are never updated or deleted, only reversed.

### 8.2 Units of measure

- Each product has one **stock UOM** (PCS or MTR typically). All balances are held in the stock UOM.
- Purchase and sales lines store **transaction UOM, transaction quantity, conversion factor used, and stock-UOM quantity**. History shows exactly what was bought/sold and how it was converted.
- Conversions are **explicit per product** (e.g. 1 BDL = 10 PCS for product X). No global "1 dozen = 12" assumption is applied silently, though a default conversion table can be offered when creating a product.
- Precision: PCS = 0 decimals, MTR = 2 decimals for sales (cut increments) and 3 decimals stored. Money = 2 decimals; unit cost = 4 decimals.
- A conversion that produces a fractional quantity for a 0-decimal UOM is rejected.

### 8.3 Fabric rolls

- At GRN, each roll gets a **roll number and roll barcode**, the vendor's labelled length and the measured length.
- A cut is a sale (or transfer, or production issue) line that references a **specific roll** and a length.
- Remaining length = measured length − sum of cut lengths ± adjustments, maintained on the roll row and proven by the ledger.
- Rolls can be transferred whole. Partial-roll transfers create a **child roll** with its own barcode and a parent reference (traceable).
- A roll at or below zero remaining length is closed. A roll below the remnant threshold is flagged REMNANT.

### 8.4 Approval rules

Approvals are rule-driven (document type + amount/percent + role), configured in organization settings, and stored with each document: who requested, who approved, when, the rule version applied, and the reason.

| Action | Default rule |
|---|---|
| PO approval | By value bands (see §3) |
| PO amendment after approval | Re-approval if value increases more than 5 % or any price increases |
| Over-receipt | Purchase manager, within tolerance rules |
| Transfer request | Branch manager raises; CW manager approves |
| Transfer discrepancy write-off | HO inventory controller above ₹5,000 |
| Stock adjustment / count variance | Branch manager up to ₹2,000; HO inventory controller above |
| POS discount | By role percent limits; supervisor override entered on the POS with their own credentials (not shared PINs) |
| POS bill void (same day, before shift close) | Supervisor |
| Customer return without bill | Branch manager |
| Price change | HO pricing role; effective-dated |

**Separation of duties (defaults, enforced in code):** the creator of a PO cannot approve it; the person who records a transfer receipt shortage cannot approve its write-off; a cashier cannot approve their own discount override or return; a user cannot change their own roles.

### 8.5 Accounting rules (Release 1 posture)

- Release 1 is **document-accurate, not a general ledger.** Every posted financial document (GRN value, purchase invoice, purchase return, POS invoice with tax split, return/credit note, tender receipts, stock write-offs) is immutable, numbered, and emits an accounting event with all amounts needed for a future GL or an export to accounting software.
- Stock valuation: moving weighted average per variant. Receipt at landed cost recalculates average; issues (sale, return to vendor, write-off) go out at current average; transfers keep cost.
- Purchase price variance between GRN and invoice: adjusts average cost on remaining stock; the portion already sold is reported as variance (R1 report, R2 posting).
- GST output from POS and GST input from purchase invoices are recorded per line (taxable value, rate, CGST/SGST/IGST amounts, HSN) so GSTR-1-style and GSTR-3B-style summaries can be produced. **These are reports to help your accountant, not filings.**
- Period lock: once an FY or month is closed, postings into it are rejected; corrections go into the open period with a reference.

## 9. Proposed Release 1 scope

Release 1 is exactly the vertical slice you recommended, plus the minimum controls that make it safe to use for real stock.

**In R1**

1. Organization setup: organization, locations, FY, document series, business-rule settings.
2. Identity: users, roles, permissions, location scopes, login (OIDC), separation-of-duty checks.
3. Product master: categories, products, variants (size/color), UOM and conversions, barcodes, HSN and value-slab tax rules, price list with effective dates.
4. Vendor master with vendor item codes.
5. Purchase order with approval, amendment, cancellation; GRN with partial and over-receipt rules, roll capture and optional QC; purchase invoice with 3-way match; purchase return / debit note.
6. Inventory: ledger, balances, reservations, fabric rolls and cuts, zones, stock adjustment, stock count, stock enquiry, stock ledger report.
7. Transfers: branch request, approval, pick, dispatch, in-transit, receipt, discrepancy resolution.
8. POS: barcode billing, fabric cuts, discounts with overrides, split tender, GST-inclusive invoice, print receipt, customer capture, shift open/close with cash count.
9. Customer returns and exchanges with credit notes and refunds.
10. Operational reports inside the owning services: stock on hand, stock ledger, in-transit, daily sales by branch/tender, GST sales summary, discount/void/return exception report.

**Not in R1** (planned later): indent and quotation comparison, vendor payments, expenses, general ledger/export, manufacturing, cross-service analytics (margin, ageing, dead stock), notifications, loyalty, sales orders, e-invoice/e-way bill integration, offline POS.

## 10. Assumptions that may need future modification

Each maps to a business rule ID in [business-rules-and-assumptions.md](../decisions/business-rules-and-assumptions.md).

1. Single state, single GSTIN for all locations (BR-TAX-01).
2. Online-only POS (BR-POS-01).
3. Moving weighted average valuation (BR-INV-05).
4. No TDS/TCS computation (BR-TAX-08).
5. No e-invoice, B2C dynamic QR or e-way bill integration (BR-TAX-07).
6. One price list with branch overrides (BR-PRC-01).
7. 7-day return window; cut fabric non-returnable (BR-RET-01, BR-RET-04).
8. Refund and credit-note rules (BR-RET-02, BR-RET-03).
9. Approval and discount bands (BR-APR-01..06).
10. Fabric tolerance ±2 %, minimum cut 0.5 m, increment 0.05 m, remnant below 1.0 m (BR-FAB-01..04).
11. Card/UPI through standalone terminals with manual reference capture (BR-POS-04).
12. Single organization, no franchise (BR-ORG-03).
13. Accounting via documents + events, GL decision deferred (BR-FIN-01).
14. Value-slab GST thresholds and rates exactly as configured by you and verified by your CA (BR-TAX-03).

## Essential questions (answered 28 Nov 2026)

All three were answered by the business owner: one GSTIN within one state; 20 branches, 60 POS counters, about 2,00,000 active SKUs, about 15,000 bills/day at peak; online-only POS. The original questions are kept below for reference.

- **Q1.** Are all branches, the warehouse and the manufacturing unit in **one state under one GSTIN**? If not, which ones are in other states? (Changes the transfer document from a delivery challan to a tax invoice, and adds e-way bill handling.)
- **Q2.** Roughly how many **branches, POS counters, active SKUs, and bills per day at festive peak**? (Sizes the server, MySQL and whether services need two instances from day one.)
- **Q3.** Is **online-only POS** acceptable, given that branches cannot bill through the ERP during an internet outage? (Offline POS is a separate, large design: local database, sync, conflict and stock rules.)


