# End-to-end checks (development and test environments only)

Two kinds of checks run against a live stack through the gateway (`http://localhost:8080`):

| Suite | What it covers | Last verified run |
|---|---|---|
| `t_org.py` | organization, GSTIN checks, locations and transfer routes, fiscal periods, settings, approval bands | 46/46 |
| `t_catalog.py` | catalog manager, provisional GST rules, products and variants, barcode/SKU lookup, prices and gap quotes | 38/38 |
| `t_purchase.py` | vendors and bank accounts, purchase orders, approval bands, goods receipts, QC, stock posting through Kafka | 79/79 |
| `t_inventory.py` | balances, rolls, transfers with short/excess/damage, reservations, adjustments with maker-checker | 78/78 |
| `t_sales.py` | terminals, shifts, billing incl. fabric from rolls, discounts and approvals, payments, invoices, returns, voids | 90/90 |
| `ui_smoke.mjs` | real Chromium: sign-in, shell, every remote, a POS cash sale, no script errors or CSP violations | 25/25 |

The verified runs were on 1 Dec 2026 (IST), MySQL 8.4.2, Kafka 4.4.0 in KRaft mode, JDK 25, Linux. They have not
been run on Windows.

The Python suites log in exactly like a browser (OIDC code flow, session cookie, CSRF header) and call
`/api/<service>/...`. Each prints `PASS`/`FAIL` lines and `n/m checks passed`, and exits with 1 if any check failed.

## Order and starting state

The suites build on each other and expect **empty schemas and an empty Kafka** at the start: `t_org` creates the
organization and the branches, `t_catalog` the products, `t_purchase` the stock, and so on. Run them in this order:

```
t_org → t_catalog → t_purchase → t_inventory → t_sales → ui_smoke
```

`t_identity.py` is an older exploratory script that prints responses instead of checking them; it is not part of
the run.

## Passwords

No real password is stored in these files. The users the suites create get fixed temporary passwords (for example
`Temp-Catalog-2026`) that are replaced at their first sign-in. **Never run the suites against a production
database**: they create an organization, users, stock and invoices. Set these environment variables first (any
strong values of your choice):

| Variable | Used for |
|---|---|
| `TRE_E2E_ADMIN_PASSWORD` | the `admin` account after its first login |
| `TRE_E2E_ADMIN2_PASSWORD` | the second administrator that `t_org` creates |
| `TRE_E2E_CATMGR_PASSWORD` | the catalog manager that `t_catalog` creates |
| `TRE_E2E_PURCHASE_PASSWORD` | the purchase, store and cashier users (`pexec`, `cwstore`, `b01cash`, ...) |
| `TRE_E2E_KAFKA_HOME` | optional: Kafka folder, used to read topics in a few checks |

## Running

Python 3.9 or later with `requests`; Node 20 or later for the browser test.

```bash
pip install requests
cd tools/e2e
npm install                         # Playwright 1.63.0, for ui_smoke only
npx playwright install chromium
./run-all.sh '<bootstrap admin password from identity-service.yml>'
```

On Windows, run each suite by hand in the same order (`python t_org.py`, ... , `node ui_smoke.mjs`) from a
PowerShell window where the variables are set.

`ui_smoke.mjs` writes screenshots to `TRE_E2E_SHOTS` (default `./ui-smoke-shots`) and needs the built web tree
served on port 8090 (`npm run build:web` and `npm run serve:web` in `frontend/`).

## Notes

- The business date is the date in India (Asia/Kolkata). The suites use it too, so they also pass between
  midnight IST and midnight UTC.
- A service restarted during a run takes about 30 seconds to register with discovery again; calls through the
  gateway answer 503 until then.
- Do not rebuild the backend (`mvnw verify`) while the stack runs from `target/`: the build replaces the archives
  under the running services.
