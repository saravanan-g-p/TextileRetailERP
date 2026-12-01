# Frontend Architecture — Angular 22 Shell and Federated Remotes

## 1. Federation approach

- **Native Federation** (`@angular-architects/native-federation`, 22.x line) instead of webpack Module Federation (DEC-T02). It delegates to Angular's esbuild application builder and dev server, uses browser-native ES modules and import maps, and keeps the same host/remote model: the shell loads each remote's `remoteEntry.json` at runtime.
- The shell is a **dynamic host**: remote URLs come from `federation.manifest.json` fetched at startup, so the same build runs in dev and production with only that JSON changed (no rebuild per environment).
- Known risk (R-T05): the 22.x README announces a "v4" rework. The exact builder name and init API will be pinned at scaffolding against the real package; all federation code lives in `shell/src/app/federation/` and `federation.config.*` files so a future migration touches only those.

## 2. Applications

| App | Folder | Responsibility | Exposed entry (remote) | Main routes (under shell) | Roles | Release |
|---|---|---|---|---|---|---|
| **shell** | `frontend/shell` | Layout, top bar, side navigation, location switcher, session, login/logout redirect, route guards, error pages, remote loading, global error toast, idle timeout | — (host) | `/`, `/login-required`, `/forbidden`, `/not-found` | all | R1 |
| **admin-app** | `frontend/admin-app` | Organization, locations, FY/periods, settings, approval matrices, reason codes, users/roles/location scopes | `./routes` → `ADMIN_ROUTES` | `/admin/organization`, `/admin/locations`, `/admin/settings`, `/admin/users`, `/admin/roles` | ADMIN | R1 |
| **masters-app** | `frontend/masters-app` | Categories, products, variants, UOM, barcodes and label print, HSN/tax rules, price lists, vendors, vendor items | `./routes` → `MASTERS_ROUTES` | `/masters/products`, `/masters/pricing`, `/masters/tax`, `/masters/vendors` | CATALOG_*, VENDOR_* | R1 |
| **purchase-app** | `frontend/purchase-app` | PO, approvals inbox, GRN (with roll entry), QC, purchase invoice, purchase return, purchase reports | `./routes` → `PURCHASE_ROUTES` | `/purchase/orders`, `/purchase/approvals`, `/purchase/receipts`, `/purchase/qc`, `/purchase/invoices`, `/purchase/returns` | PURCHASE_* | R1 |
| **inventory-app** | `frontend/inventory-app` | Stock enquiry, ledger, rolls, adjustments, stock counts, **transfers** (request, approve, pick, dispatch, receive, discrepancies) | `./routes` → `INVENTORY_ROUTES` | `/inventory/stock`, `/inventory/ledger`, `/inventory/rolls`, `/inventory/transfers/...`, `/inventory/counts` | INVENTORY_*, TRANSFER_* | R1 |
| **pos-app** | `frontend/pos-app` | Billing screen, fabric cut entry, discount override, split tender, receipt print view, returns/exchanges, credit notes, shift open/close, POS reports | `./routes` → `POS_ROUTES` | `/pos/bill`, `/pos/returns`, `/pos/shift`, `/pos/reports` | POS_* | R1 |
| manufacturing-app | `frontend/manufacturing-app` | Designs, BOM, production orders, issues, job cards, QC, FG receipt, costing | `./routes` | `/manufacturing/...` | MFG_* | R2 |
| finance-app | `frontend/finance-app` | Payables, payments, expenses, GST summaries, cross-service reports | `./routes` | `/finance/...`, `/reports/...` | FINANCE_*, REPORT_* | R2 |

**Why transfers are inside inventory-app (DEC-T28):** same backend service, same users (CW and branch store staff), shared stock widgets. It can be split later with no backend change.

Each remote also runs **standalone** (`ng serve` on its own port) with a dev-only bootstrap that uses the same shared auth via the gateway, so a developer can work on one remote without starting the others.

## 3. Shared code: one platform package

`frontend/shared/` is an Angular library workspace producing **one versioned package `@tre/platform`** with secondary entry points (DEC-T18):

| Entry point | Contents | Must not contain |
|---|---|---|
| `@tre/platform/auth` | `SessionService` (calls `/api/session/me`), `hasPermission`, `permissionGuard`, `locationScopeGuard`, `*treIfPermission` directive, login/logout redirects, idle timer | Tokens. The browser never sees access tokens (BFF) |
| `@tre/platform/api` | `HttpClient` config: base URL, `withXsrfConfiguration`, correlation-ID interceptor, Problem-Details error interceptor → typed `ApiError`, idempotency-key helper, pagination types | Service-specific clients |
| `@tre/platform/layout` | Page header, content area, side panel, data-page template | Navigation data (shell owns it) |
| `@tre/platform/ui` | Design system components: buttons, inputs, selects, data table, money/quantity inputs, barcode input, dialog, toast, status badges, empty states | Business rules |
| `@tre/platform/models` | Cross-cutting types only: `Money`, `Quantity`, `Uom`, `LocationRef`, `Page<T>`, `ApiError` | Domain DTOs (generated per app) |
| `@tre/platform/utils` | Decimal math wrappers (no floating-point for money), date in Asia/Kolkata, INR formatting (en-IN lakh/crore grouping) | — |

**Distribution without a registry:** `npm run build && npm pack` in `frontend/shared` creates `tre-platform-<version>.tgz` under `frontend/shared/packages/`. Each app depends on `"@tre/platform": "file:../shared/packages/tre-platform-<version>.tgz"`. An app builds independently as long as that tarball exists. The tarball is a build output and is not committed; each app's `prebuild` script checks for it and tells you to run `scripts\windows\build-shared.ps1` if it is missing. A private npm registry (Verdaccio) is an optional later step.

**Federation sharing:** `@angular/*`, `rxjs` and `@tre/platform` are shared as **singletons with strict versions**. All apps must use the same Angular minor and the same `@tre/platform` version; a mismatch fails fast at load time with a clear console error, instead of running two copies of the session service.

**Domain API clients:** generated per app from the owning service's OpenAPI document into `src/app/api/generated/` (DEC-T19), wrapped by hand-written facade services. Never shared across apps.

## 4. Authentication and authorization behavior

- The shell calls `GET /api/session/me` at startup. `401` → full-page redirect to `/oauth2/authorization/tre` (gateway BFF). After login the gateway redirects back to the original URL.
- Session info contains user id, name, roles, permissions, allowed locations and current location. Stored in a signal-based `SessionService` (singleton via federation sharing). Remotes read it; they never implement login.
- Route-level access: each remote's route config declares `data: { permission: 'PURCHASE_PO_APPROVE' }`; the shell registers remote routes under a `canMatch: [permissionGuard]`, and remotes reuse the same guard for child routes. The UI hides what you cannot do, but **the backend is the real enforcement**.
- Location context: user picks a working location (branch/CW) in the top bar; it is sent as `X-Location-Id` and validated by the backend against the token's scopes on every request.
- HTTP: session cookie is sent automatically (same origin). Angular's built-in XSRF support reads the `XSRF-TOKEN` cookie and sends `X-XSRF-TOKEN`.
- `401` from any API → shell shows "Session expired" and re-login, preserving unsaved form state where practical. `403` → "You do not have permission" with the permission code for support.

## 5. Angular conventions used

- Standalone components only, no NgModules; `provideRouter`, `provideHttpClient(withInterceptors(...))`.
- Signals for component and service state; RxJS for HTTP and streams; `OnPush`-equivalent change detection (zoneless is evaluated at scaffolding, since Angular 22 defaults are confirmed there).
- Built-in control flow (`@if`, `@for` with `track`).
- Typed reactive forms for every document entry screen.
- **Strict TypeScript**: `strict`, `noImplicitOverride`, `noPropertyAccessFromIndexSignature`, `noImplicitReturns`, `noFallthroughCasesInSwitch`, Angular `strictTemplates`.
- File separation: every component has `.ts`, `.html`, `.css`, `.spec.ts`. No inline templates or styles.
- Feature folders per business area: `features/purchase-order/{pages,components,services,models}`.
- ESLint (angular-eslint) and Prettier.

## 6. Design system notes (light theme, brand #0014D1)

- Tokens as CSS custom properties in `@tre/platform/ui/styles/tokens.css`: `--tre-color-primary: #0014D1`, primary hover/pressed shades, neutral scale, semantic success/warning/danger/info, spacing 4-pt scale, radius, elevation, type scale.
- Contrast: #0014D1 on white passes WCAG AA for text; white text on #0014D1 passes AA. Use it for primary actions, focus rings and selected states, not large background fills.
- POS is a separate density mode: larger hit targets (≥ 44 px), keyboard-first (F-keys for tender, Enter to add, Esc to cancel), barcode scanners as keyboard wedge into a permanently focused input, numeric keypad friendly.
- Back office: compact data tables with sticky headers, server-side pagination, column filters, CSV export.
- Status colors standardized across every document type (DRAFT grey, PENDING amber, APPROVED/POSTED blue, COMPLETED green, CANCELLED/REJECTED red) so a user learns them once.
- Receipt: 80 mm print stylesheet in pos-app (`receipt.print.css`), tested on Chrome/Edge print preview.

## 7. Environment configuration (as built)

| File | Purpose | Changed per environment? |
|---|---|---|
| `shell/public/federation.manifest.json` | Remote name → `/remotes/<app>/remoteEntry.json` (same origin) | No: the gateway keeps one origin in every environment |
| `shell/public/federation.manifest.dev.json` | Remote name → `http://localhost:4201..4205` for `ng serve` | Used only when the shell runs on port 4200; removed from the production web tree |

The planned `app-config.json` was not needed: every API call is relative (`/api/...`) and goes through the gateway, so the
build has no environment-specific URLs. Session and permissions come from `/api/session/me` at startup
(`provideAppInitializer`). No rebuild is needed to move between environments.

## 8. Build and deployment (as built)

One Angular workspace in `frontend/` with seven projects: the `platform` library (`@tre/platform`, shared to the remotes
as one Native Federation shared mapping, DEC-T71), the shell and five remotes.

| App | Dev command | Dev port | Output |
|---|---|---|---|
| shell | `npm start` | 4200 | `dist/shell/browser` |
| pos-app | `npm run start:pos` | 4205 | `dist/pos-app/browser` |
| admin-app | `npm run start:admin` | 4201 | `dist/admin-app/browser` |
| masters-app | `npm run start:masters` | 4202 | `dist/masters-app/browser` |
| purchase-app | `npm run start:purchase` | 4203 | `dist/purchase-app/browser` |
| inventory-app | `npm run start:inventory` | 4204 | `dist/inventory-app/browser` |

- `npm run build:web` builds all six and assembles `frontend/web/`: the shell at the root, each remote in
  `remotes/<app>/`, plus generated Tomcat files (`WEB-INF/web.xml`, `WEB-INF/rewrite.config`, `META-INF/context.xml`).
- Production: the gateway forwards `/` and `/remotes/**` to the web host (`TRE_WEB_ORIGIN`, default
  `http://localhost:8090`): Tomcat with that folder as `ROOT`, or `npm run serve:web`. Client-side routes get the
  shell's `index.html` with status 200; missing files and anything missing under `/remotes/` get a real 404.
  Hashed `.js`/`.css` files are cached for a year, `index.html` and the federation JSON files are always revalidated.
- Frontend development with live reload: start the gateway with `--spring.profiles.active=dev,ng-serve`, run the shell
  and the remotes with `ng serve`, and open `http://localhost:8080` (cookies, CSRF and the sign-in redirect stay
  same-origin). Details in `frontend/README.md`.
- The gateway's Content Security Policy allows `blob:` in `script-src`: es-module-shims (Native Federation's import
  map shim) loads rewritten modules from blob URLs. Found and fixed by the browser test.

## 9. Frontend tests

| Level | Tool | Scope |
|---|---|---|
| Unit | Angular's default unit-test runner for v22 (confirmed at scaffolding) | Components, services, guards, pipes, decimal/tax display logic |
| Route permission tests | same | Each remote's route table vs permission matrix |
| API error handling | `HttpTestingController` | Problem-Details mapping, 401/403/409/503 behavior |
| E2E | Playwright | Critical flows: login, create PO → GRN, transfer dispatch → receipt, POS sale with split tender, return |
