# Frontend

Angular 22.2 (zoneless, signals, standalone components, OnPush) with Native Federation 22.2. One workspace, seven
projects:

| Project | Kind | What it holds | Dev port |
|---|---|---|---|
| `platform` | library `@tre/platform` | session and permissions, HTTP and error handling, reference data (locations, catalog lookup, reason codes), UI building blocks (data table, item picker, status badge, toasts, error banner, page header), money/date utilities, design tokens | — |
| `shell` | host | sign-in state, layout and navigation, location switcher, forbidden and not-found pages; loads the remotes | 4200 |
| `pos-app` | remote | billing, payment, receipt, returns, invoices, shift open/close | 4205 |
| `admin-app` | remote | users and role scopes, locations, settings | 4201 |
| `masters-app` | remote | products and variants, prices, HSN and GST rule sets, vendors | 4202 |
| `purchase-app` | remote | purchase orders, approvals, goods receipts with rolls, QC | 4203 |
| `inventory-app` | remote | stock, rolls, ledger, transfers (requests, orders, dispatch, receipt, discrepancies), adjustments | 4204 |

Each remote exposes `./routes`; the shell mounts it under its prefix (`/pos`, `/admin`, `/masters`, `/purchase`,
`/inventory`) and checks permissions per route. Every component has its own `.ts`, `.html` and `.css` file.
Light theme, brand colour `#0014D1` (tokens in `projects/platform/styles/tre.css`).

## Commands

Node 22.22.3+ (22.x) or 24.15+, as required by Angular 22.2.

```
npm ci
npm test                 # platform unit tests (10 tests)
npm run build:all        # production builds of the shell and all remotes into dist/
npm run build:web        # build:all, then assemble the deployable tree in web/
npm run serve:web        # serve web/ on 127.0.0.1:8090 (what the gateway expects by default)
```

`web/` layout: the shell at the root, each remote in `remotes/<app>/`, and generated Tomcat files
(`WEB-INF/web.xml`, `WEB-INF/rewrite.config`, `META-INF/context.xml`) so the folder can be Tomcat's `ROOT`
application. See the [deployment guide](../docs/deployment/deployment-guide.md).

## Running with the backend

The browser always talks to the gateway (`http://localhost:8080`): it serves the pages, holds the session cookie and
forwards `/api/**`. Two ways to run the pages behind it:

1. **Built tree** (closest to production): `npm run build:web && npm run serve:web`, gateway on the `dev` profile.
2. **Live reload**: start the gateway with `--spring.profiles.active=dev,ng-serve`, then run
   `npm start` and `npm run start:<app>` for the remotes you work on (all five must be running for the shell's
   navigation to load them). Still open `http://localhost:8080`, not 4200: sign-in, cookies and CSRF only work on the
   gateway's origin.

A remote can also run on its own (`npm run start:pos`, port 4205) for layout work; it bootstraps with the same
platform providers but API calls need the gateway.

## Tests

- Unit: `npm test` runs the platform library tests (money rounding, dates in IST, API error mapping): 10 tests,
  passing. There are no component-level unit tests yet.
- Browser: `tools/e2e/ui_smoke.mjs` drives real Chromium through the gateway: sign-in, every remote, a POS cash
  sale, and no script errors or CSP violations. Last run: 25/25, both over HTTP (`dev`) and over HTTPS with the
  `prod` profile, and with the web tree served by Tomcat 11. See `tools/e2e/README.md`.

## Conventions

- Business date is the date in India (`Asia/Kolkata`), whatever the browser's time zone (`utils/dates.ts`).
- Money from the API is summed in integer paise (`utils/money.ts`) so on-screen totals never show floating-point
  errors, and formatted with the `inr` pipe. The backend computes every amount that is posted.
- API errors arrive as problem details with a stable `code` (for example `SAL-403-DISCOUNT-LIMIT`) and are shown
  with `tre-error-banner`, including the correlation reference for support.
- Posting actions (goods receipts, QC, dispatches, transfer receipts, sale completion, returns) send an
  `Idempotency-Key` generated in the browser, so a retried click never posts twice.
