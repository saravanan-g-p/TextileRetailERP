# Key Relationships, Worked Examples and Sample Records

Sample data: `database/reference-data/dev-sample-data.sql` (demo only; fake GSTIN/PAN; GST rates marked `DEMO - VERIFY`).

## 1. Product, variant, barcode, unit

- **Product** = the style (`SHRT-1001 Cotton Formal Shirt`). It owns the HSN, the **stock UOM**, and the tracking type.
- **Variant** = what you actually stock and sell (`SHRT-1001-M-BLU`). Unique per product × size × color, enforced through a generated `variant_key` so "no size" and "no color" also count as unique.
- **Barcode** belongs to a variant. Many barcodes per variant (own EAN-13 plus vendor barcodes), exactly one primary.
- **Fabric** is a product with `tracking_type = ROLL`, stock UOM `MTR`, and mandatory `min_cut_length` / `cut_increment`. Its variant is usually just the color. Each physical roll is a `fabric_roll` in inventory with its own `RG…` barcode.
- **Units**: balances are always in the product's stock UOM. A product-specific `uom_conversion` says, for example, `1 BDL = 10 PCS` for SHRT-1001 only. Every purchase and sales line stores the **transaction UOM, transaction quantity, factor used and stock quantity**, so history shows exactly what was bought and how it was converted.

Sample:

| variant.id | sku_code | size | color | mrp | primary barcode |
|---|---|---|---|---|---|
| 1 | SHRT-1001-M-BLU | M | Blue | 1499.00 | 8900000000017 (+ vendor code VA-88231-M-BL) |
| 4 | FAB-2001-WHT | — | White | — (no MRP for cut fabric) | 8900000000048 |
| 5 | SAR-3001-MRN | — | Maroon | 18500.00 | 8900000000055 |

## 2. Worked example: 100 m roll, transfer, 2.5 m sale

This exact sequence is executed by `tests/constraint-tests.sql` (tests INV-01 to INV-21).

**Ledger rows (`stock_ledger`)**

| id | movement_type | qty (MTR) | from (loc / zone) | to (loc / zone) | source doc | value |
|---|---|---|---|---|---|---|
| 1 | GRN_RECEIPT | 100.000 | — | CW01 / SALEABLE | GRN CW01/2627/000001 line 1 roll 1 | 12,000.00 |
| 2 | TRANSFER_DISPATCH | 100.000 | CW01 / SALEABLE | TRN (in transit) / SALEABLE | Dispatch CW01/2627/T00001 | 12,000.00 |
| 3 | TRANSFER_RECEIPT | 100.000 | TRN / SALEABLE | B01 / SALEABLE | Receipt B01/2627/R00001 | 12,000.00 |
| 4 | SALE_ISSUE | 2.500 | B01 / SALEABLE | — | Invoice B01/2627/000001 line 1 | 300.00 |

**Projections after row 4**

| table | key | values |
|---|---|---|
| `stock_balance` | FAB-2001-WHT, CW01, SALEABLE | on hand 0.000 |
| `stock_balance` | FAB-2001-WHT, TRN, SALEABLE | on hand 0.000 |
| `stock_balance` | FAB-2001-WHT, B01, SALEABLE | on hand 97.500, reserved 0.000, **available 97.500** |
| `fabric_roll` | RG000000001 | original 100.000, **remaining 97.500**, location B01 |
| `stock_reservation` | POS bill line `line-uuid-1` | 2.500, status CONSUMED, consumed_ledger_id 4 |

What the constraints guarantee here (all verified): posting ledger row 1 twice fails on `uk_stock_ledger_source`; while the roll is in transit B01 has nothing available; reserving more than on hand or cutting more than the remaining length fails on CHECKs; ledger rows cannot be updated or deleted; a reversal can be posted only once.

## 3. Worked example: GST on a POS line (demo rates)

Rules come from `tax_rule` by HSN and invoice date. POS prices are tax-inclusive (BR-TAX-05). Intra-state, so tax splits 50:50 into CGST and SGST.

**Shirt, price ₹1,299 incl. GST, 10 % bill discount, HSN 6205**

| Step | Value |
|---|---|
| Gross (1 × 1,299.00) | 1,299.00 |
| Bill discount share (10 %) | 129.90 |
| Net paid for the line (tax-inclusive) | 1,169.10 |
| Find slab: try the rule set for HSN 6205; taxable at 5 % = 1,169.10 / 1.05 = 1,113.43, inside slab 0 – 2,500.00 → **5 %** | |
| Taxable value | 1,113.43 |
| CGST 2.5 % / SGST 2.5 % | 27.84 / 27.83 (paisa difference assigned so the line adds up exactly) |
| Check (enforced by `ck_sales_invoice_line_amounts`) | 1,113.43 + 27.84 + 27.83 = 1,169.10 |

**Important edge case found while designing this: the inclusive-price gap.** With tax-inclusive prices and a value slab, some prices fit no slab. With demo slabs "≤ ₹2,500 at 5 %, above at 18 %":

- ₹2,700 inclusive at 5 % gives taxable 2,571.43, which is above 2,500, so 5 % does not apply.
- ₹2,700 inclusive at 18 % gives taxable 2,288.14, which is below 2,500, so 18 % does not apply either.

Every inclusive price between about ₹2,625 (2,500 × 1.05) and ₹2,950 (2,500 × 1.18) sits in this gap. **Proposed default (new rule BR-TAX-09): apply the higher rate in the gap and warn on the pricing screen whenever a selling price, or a discounted price at POS, lands in it.** This avoids under-collecting tax but changes your margin, so it must be confirmed by your CA. It is one reason the tax engine is a separate, heavily tested library (`tre-tax-core`).

## 4. Worked example: transfer with shortage

Dispatch 50 shirts CW01 → B01. Branch counts 47 good, 2 damaged, 1 missing.

`transfer_receipt_line`: dispatched 50, received_good 47, received_damaged 2, short 1, excess 0. The CHECK `good + damaged + short − excess = dispatched` holds.

Ledger rows posted in one transaction:

| movement | qty | from | to |
|---|---|---|---|
| TRANSFER_RECEIPT | 47 | TRN / SALEABLE | B01 / SALEABLE |
| TRANSFER_DAMAGED | 2 | TRN / SALEABLE | B01 / DAMAGED |
| TRANSFER_SHORT | 1 | TRN / SALEABLE | DSC (discrepancy) / DISCREPANCY |

`transfer_discrepancy` rows: SHORT 1 and DAMAGED 2, status OPEN, recorded by the branch manager. Resolution (found at CW, written off, carrier claim) needs a different user (`ck_transfer_discrepancy_sod`), and HO above ₹5,000 (service rule from `transfer.write-off.ho-approval-above`).

## 5. Purchase in bundles, stock in pieces

PO line: 10 BDL × ₹6,200 per bundle, factor 10 → stock_qty 100 PCS. GRN line stores received txn qty in BDL and stock qty in PCS. Unit cost on the GRN line is per **stock unit**: ₹620.0000 per piece plus landed cost per piece. With 0 % tolerance, receiving 101 pieces fails `ck_purchase_order_line_over` until a purchase manager approves 1 extra piece (`over_receipt_approved_qty`), verified by tests PUR-06 and PUR-07.

## 6. Customer return of a discounted shirt

Original line net paid ₹1,169.10. Return value is capped at that amount (BR-RET-05), with the same 5 % rate and HSN from the original line. Condition RESALEABLE forces target zone RETURNS (CHECK), from where a store user moves it to SALEABLE after inspection. `returned_qty` on the original invoice line can never exceed the sold quantity.

## 7. Moving weighted average (inventory `item_cost`)

| Event | Qty | Unit cost | Valued qty | Valued amount | Average |
|---|---|---|---|---|---|
| Opening | — | — | 0 | 0.00 | 0.0000 |
| GRN 100 m @ 120 + 2 landed | +100 | 122.00 | 100 | 12,200.00 | 122.0000 |
| Sale 2.5 m | −2.5 | at 122.0000 | 97.5 | 11,895.00 | 122.0000 |
| GRN 50 m @ 130 + 2 landed | +50 | 132.00 | 147.5 | 18,495.00 | 125.3898 |
| Transfer CW → B01 | 0 net | at average | 147.5 | 18,495.00 | unchanged |

Average is organization-wide per variant, so transfers never change cost (BR-INV-05). Each change writes a `cost_history` row that references the ledger row that caused it.
