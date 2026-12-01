# Business Rules and Assumptions

Each rule has an ID that code, tests and configuration will reference (for example a setting key `pos.discount.max-percent.CASHIER` will cite `BR-APR-05` in its description).

Legend for **Config**: `DB` = database-backed setting editable by an admin at runtime, effective-dated where noted. `APP` = application configuration (externalized YAML, needs restart). `FIXED` = coded rule, change requires a code change (only used for integrity rules that must never be switched off casually).

| ID | Rule | Selected default | Reason | Config | Service | Business impact if wrong | How to change |
|---|---|---|---|---|---|---|---|
| BR-ORG-01 | Currency and money precision | INR, 2 decimals | Indian retail | APP | all | Display/rounding errors | `tre.org.currency`; only before go-live |
| BR-ORG-02 | Business timezone | Asia/Kolkata for business dates; UTC timestamps stored | Avoids day-boundary bugs at midnight | APP | all | Bills on the wrong business day | `tre.org.timezone` |
| BR-ORG-03 | Single organization | One legal entity; `organization_id` carried for future | Brief describes one business | FIXED (data model ready) | all | Franchise/multi-entity needs R3 work | Architecture change |
| BR-ORG-04 | Financial year | 1 Apr – 31 Mar | Indian FY | DB | organization | Wrong numbering and period lock | Admin: financial year screen |
| BR-ORG-05 | Period lock | Postings into a closed FY or month rejected | Audit integrity | DB | all posting services | Back-dated changes | Admin closes/reopens with approval |
| BR-DOC-01 | Document numbering | Per doc type × location × FY, e.g. `B01/2627/000123` | Branch-wise numbering requested | DB | each owning service | Duplicate or confusing numbers | Admin: document series |
| BR-DOC-02 | Tax invoice number constraints | ≤ 16 chars, consecutive, unique per FY, letters/digits/`-`/`/` | Mirrors GST invoice rules as commonly understood; CA to confirm | FIXED validation + DB prefix | sales, purchase | Invalid tax invoices | Series config; validation is fixed |
| BR-TAX-01 | GST registration footprint | All locations in one state, one GSTIN | Simplest valid default; see Q1 | DB (per location GSTIN/state) | organization, inventory | Inter-state transfers mis-documented | Set state/GSTIN per location; enable inter-state transfers in R2 |
| BR-TAX-02 | CGST/SGST vs IGST | Decided by supplying location state vs place of supply | Standard GST logic | FIXED logic, DB data | catalog tax engine, sales, purchase | Wrong tax heads | Data only |
| BR-TAX-03 | GST rates | Table by HSN, effective dates, optional per-unit value slabs. **No rate in code.** | Rates and thresholds change by notification | DB, effective-dated | catalog | Wrong tax | Admin: tax rules, new effective-dated row |
| BR-TAX-04 | Slab basis | Slab chosen on the post-discount taxable value per unit | Value-based apparel rates | DB flag per rule | catalog, sales | Wrong rate after discount | Rule flag; CA to confirm basis |
| BR-TAX-05 | POS pricing | GST-inclusive; taxable value back-calculated | MRP is tax-inclusive | DB per price list | sales | Price display mismatch | Price list setting |
| BR-TAX-06 | Purchase pricing | GST-exclusive by default; inclusive allowed per vendor | Vendor bills usually exclusive | DB per vendor | purchase | Cost errors | Vendor setting |
| BR-TAX-07 | E-invoice, B2C dynamic QR, e-way bill | Not integrated in R1; data captured | Applicability depends on turnover; CA to confirm | — | sales, inventory | Penalties if applicable | R3 integration |
| BR-TAX-09 | Tax-inclusive price inside a value-slab gap | Apply the higher slab rate; warn on pricing screen and at POS when a price or discounted price lands in the gap | With inclusive prices some values fit no slab (see database-design/03, section 3) | DB flag per tax rule set | catalog, sales | Margin loss or tax under-collection | CA to confirm; change the gap policy flag |
| BR-TAX-08 | TDS/TCS | Not calculated | Out of R1 scope | — | purchase, finance | Under-deduction | R2 finance |
| BR-PRC-01 | Price lists | One org list + branch overrides, effective-dated | Common practice | DB | catalog | Wrong prices | Pricing screen |
| BR-PRC-02 | MRP ceiling | Selling price ≤ MRP for MRP items | Legal metrology practice for packaged goods | FIXED check, DB flag per product | catalog, sales | Overcharging | Product flag "MRP applicable" |
| BR-PRC-03 | Rounding | Line tax to 2 decimals; invoice rounded to ₹1 with round-off line | Common retail practice | DB | sales | Small differences | Setting |
| BR-INV-01 | Ledger is the source of truth | Immutable ledger; balances projected in same transaction | Requested; audit | FIXED | inventory | — | — |
| BR-INV-02 | Negative stock | Not allowed | Prevents oversell | FIXED in R1 (database CHECK on stock_balance; Phase 3) | inventory | Oversell, wrong valuation | Would need a migration and a separate design; not recommended |
| BR-INV-03 | Reservation TTL | 20 minutes for POS drafts, until dispatch for transfers | Abandoned bills must free stock | DB | inventory, sales | Stock locked by stale bills | Setting |
| BR-INV-04 | Zones | SALEABLE, QC_HOLD, DAMAGED, REJECTED, RETURNS, REMNANT, DISCREPANCY, WIP (R2) | Controls what is sellable | FIXED list | inventory | — | Code |
| BR-INV-05 | Valuation | Moving weighted average per variant, org-wide | Simple, permitted under Ind AS 2, stable for transfers | APP, set once at go-live | inventory | Margin/valuation distortion | Not changeable mid-FY |
| BR-INV-06 | Stock count variance approval | Branch manager ≤ ₹2,000; HO above | Control | DB | inventory | Shrinkage hidden | Setting |
| BR-FAB-01 | Roll tolerance on receipt | ±2 % of ordered/labelled length | Roll lengths vary | DB per category | purchase | Over/under payment | Setting |
| BR-FAB-02 | Minimum cut | 0.5 m | Shop practice | DB per product | catalog, sales | Unsellable small cuts | Product setting |
| BR-FAB-03 | Cut increment | 0.05 m | Measuring practice | DB per product | catalog, sales | Odd lengths | Product setting |
| BR-FAB-04 | Remnant threshold | < 1.0 m remaining = REMNANT | Dead fabric otherwise | DB per category | inventory | Stuck stock | Setting |
| BR-FAB-05 | Cross-roll cuts | Not allowed; one cut = one roll | Traceability, honest lengths | FIXED | inventory | — | — |
| BR-PUR-01 | Over-receipt tolerance (pieces) | 0 % | Prevents dumping | DB per category/vendor | purchase | Unwanted stock | Setting |
| BR-PUR-02 | PO amendment re-approval | Value +5 % or any price increase | Control | DB | purchase | Unapproved spend | Setting |
| BR-PUR-03 | PO cancellation | Only with zero receipts; otherwise short-close | Audit | FIXED | purchase | — | — |
| BR-PUR-04 | 3-way match tolerance | Price ±1 %, qty exact | Control | DB | purchase | Overpayment | Setting |
| BR-PUR-05 | Direct vendor-to-branch delivery | Off; enable per vendor × branch | Requested as optional | DB | purchase | GRN at wrong site | Setting |
| BR-PUR-06 | QC required | Garments and sarees on; others off | Quality risk profile | DB per category | catalog, purchase | Bad stock sold | Category setting |
| BR-PUR-07 | Vendor credit period | 30 days default per vendor | Common | DB per vendor | purchase, finance | Late payment | Vendor setting |
| BR-TRF-01 | Allowed transfer routes | CW→branch, branch→CW, CMU→CW, branch→branch only with HO approval | Control | DB route matrix | inventory | Uncontrolled movements | Route matrix |
| BR-TRF-02 | Cancel after dispatch | Not allowed; return transfer instead | Audit | FIXED | inventory | — | — |
| BR-TRF-03 | Discrepancy write-off approval | HO above ₹5,000 | Control | DB | inventory | Shrinkage | Setting |
| BR-POS-01 | Offline POS | Not supported | Not approved in brief | FIXED for R1 | sales, pos-app | Outage stops billing | Separate design + approval |
| BR-POS-02 | Price revalidation at finalize | Server always recomputes; client totals never trusted | Fraud and bug safety | FIXED | sales | — | — |
| BR-POS-03 | Split tender | Any combination; sum must equal invoice total exactly | Requested | FIXED check | sales | — | — |
| BR-POS-04 | Card/UPI capture | Standalone terminal; reference number mandatory for CARD and UPI | No gateway in R1 | DB payment-method setup | sales | Unreconcilable tenders | Payment method setup |
| BR-POS-05 | Bill void | Same day, before shift close, supervisor; afterwards only return | Fraud control | DB | sales | Leakage | Setting |
| BR-POS-06 | Cash drawer | Shift open with float, close with count; variance reported | Cash control | DB | sales | Cash leakage | Setting |
| BR-APR-01 | PO approval bands | ≤ ₹50k exec; ≤ ₹5L manager; above director | Common SME practice | DB | purchase | Unapproved spend | Approval matrix |
| BR-APR-02 | Self-approval | Never allowed | Separation of duties | FIXED | all | Fraud | — |
| BR-APR-03 | Override credentials | Supervisor authenticates for the specific action; no shared PIN | Accountability | FIXED | sales, identity | Untraceable overrides | — |
| BR-APR-04 | Mandatory reasons | Discount override, void, return without bill, adjustment, write-off | Audit | FIXED | all | — | Reason code list is DB |
| BR-APR-05 | POS discount limits | Cashier 5 %, supervisor 15 %, branch manager 30 %, above HO | Common | DB per role × category | sales | Margin loss | Discount matrix |
| BR-APR-06 | Transfer request approval | CW manager | Control | DB | inventory | — | Setting |
| BR-RET-01 | Customer return window | 7 days with bill | Common | DB per category | sales | Customer friction or abuse | Setting |
| BR-RET-02 | Refund mode | Cash ≤ ₹2,000; card/UPI to same tender; else credit note | Fraud control | DB | sales | Cash leakage | Setting |
| BR-RET-03 | Credit note validity | 180 days, any branch, partial use | Common | DB | sales | Liability ageing | Setting |
| BR-RET-04 | Cut fabric returns | Not returnable except approved defect | Industry practice | DB per category | sales | Customer disputes | Category setting |
| BR-RET-05 | Return value | Apportioned net paid per line (after bill discount) | Prevents refund above paid | FIXED | sales | Over-refund | — |
| BR-RET-06 | No-bill return | Credit note only, lowest price in 90 days, manager | Fraud control | DB | sales | Abuse | Setting |
| BR-FIN-01 | Accounting in R1 | Immutable documents + accounting events; no GL | Scope control | — | all | Manual accounting needed in R1 | R2 decision: build GL vs export |
| BR-SEC-01 | Password policy | Min 12 chars, breach-list check optional, lockout after 5 failures for 15 min | Security baseline | APP | identity | Account takeover | Config |
| BR-SEC-02 | Session | Idle timeout 30 min back office, 12 h POS shift (re-auth for overrides) | Usability vs risk | APP | gateway | Shared terminal risk | Config |

## Assumptions most likely to change

1. BR-TAX-01 (single GSTIN).
2. BR-POS-01 (online-only POS).
3. BR-FIN-01 (no GL in R1).
4. BR-TAX-03/04 (slab rates and basis, must be confirmed by a CA).
5. BR-APR-01/05 (approval and discount bands; owners always adjust these in the first month).
