# Security Architecture

## 1. Is a dedicated identity provider needed?

Yes. With a gateway, several services and several frontends, you need **one** place that authenticates people and issues tokens that every service can verify independently. Options:

| Option | Pros | Cons | Verdict |
|---|---|---|---|
| identity-service on Spring Security 7's authorization server | Same stack and hosting as everything else; no extra product; full control of login UI and supervisor overrides | You own password reset, lockout, MFA, key rotation code | **Selected for R1** (DEC-T05) |
| Keycloak (standalone server) | Mature: MFA, admin console, password policies, federation | Another runtime to install, patch and back up; heavier | Good alternative; swap is cheap because services only trust the issuer |
| Hand-rolled JWT login in the gateway | — | Not OAuth2/OIDC, easy to get wrong | Rejected |

## 2. Flows

| Who | Flow | Token holder |
|---|---|---|
| Browser user | OIDC **Authorization Code + PKCE**, gateway is a confidential OAuth2 client (BFF) | Gateway session (server side). Browser has only an HttpOnly session cookie |
| Gateway → services | **Token relay**: gateway adds `Authorization: Bearer <access token>` | — |
| Service → service (user action, e.g. sales → inventory reserve) | Propagate the incoming user access token via a Feign request interceptor | — |
| Service → service (background job, Kafka consumer needing a sync call) | **Client Credentials** grant; each service has its own client id, secret from external config; scope like `inventory.reserve` | Service caches token until expiry |
| Kafka | Not token-based. Production: SASL/SCRAM + TLS, one Kafka user per service with ACLs on its topics | — |

## 3. Tokens

- Access token: JWT, signed with an asymmetric key (RS256 or ES256), **10-minute** lifetime. Claims: `iss`, `sub` (user id), `aud` (`tre-api`), `exp`, `iat`, `jti`, `roles`, `perms` (permission codes, compacted), `loc` (allowed location ids, or `*` for HO-wide roles), `org`.
- Refresh token: opaque, stored by the authorization server, rotated on use; 8 h back office, 12 h POS.
- ID token: used only by the gateway to build the session.
- Signing keys: generated outside source control, loaded from a keystore path given in external config; JWK set exposes current + previous key for rotation without downtime.
- Every resource server validates signature, `iss`, `aud`, `exp`, `nbf` using `spring-boot-starter-oauth2-resource-server` with `issuer-uri` / `jwk-set-uri`.

## 4. Roles, permissions and location scopes

Permissions are fine-grained codes; roles are bundles; users get roles **per location scope**.

| Role (default) | Typical permissions | Scope |
|---|---|---|
| ADMIN | Users, roles, settings, locations | Org |
| HO_PURCHASE_EXEC | Vendor CRUD, PO create/submit | Org |
| HO_PURCHASE_MANAGER | PO approve (band 2), over-receipt approve, invoice post | Org |
| DIRECTOR | PO approve (band 3), all reports | Org |
| CATALOG_MANAGER | Products, variants, barcodes | Org |
| PRICING_MANAGER | Price lists, tax rules | Org |
| CW_STORE_KEEPER | GRN, QC entry, pick, dispatch | CW |
| CW_MANAGER | Transfer approve, discrepancy confirm, adjustments ≤ limit | CW |
| INVENTORY_CONTROLLER | Adjustments/write-offs above limit, stock count approval | Org |
| BRANCH_MANAGER | Stock request, transfer receive, returns without bill, discounts ≤ 30 %, adjustments ≤ limit | Own branch |
| FLOOR_SUPERVISOR | Discount ≤ 15 %, void, return approvals | Own branch |
| CASHIER | POS bill, tender, returns with bill, discounts ≤ 5 % | Own branch |
| AUDITOR | Read-only everything, audit reports | Org |

**Enforcement in services:**
1. `@PreAuthorize("hasAuthority('PURCHASE_PO_APPROVE')")` on service methods (not only controllers).
2. **Location scope**: an `@LocationScoped` aspect checks that the document's location (or `X-Location-Id`) is in the token's `loc` claim; repository queries for lists always filter by allowed locations (no "fetch all then filter").
3. **Separation of duties** checks in the service layer (BR-APR-02): approver ≠ creator, etc. Tested explicitly.
4. **Amount limits** come from organization settings, not from roles hard-coded in code.

## 5. Supervisor override at POS

The supervisor types their own credentials into an override dialog; pos-app calls `POST /api/identity/v1/overrides` with the action (e.g. `DISCOUNT`, `VOID`), bill id and requested value. identity-service authenticates the supervisor, checks their permission and limit, and returns a **single-use signed override token** valid 2 minutes, bound to that action, bill and value. sales-service verifies the signature and records the supervisor as approver. The supervisor's session is never opened on the cashier's terminal.

## 6. Web security

- Cookies: `SESSION` HttpOnly, Secure (in production), SameSite=Lax; `XSRF-TOKEN` readable by JS for Angular's XSRF support.
- CSRF protection enabled at the gateway for all state-changing requests.
- CORS: not needed when frontends and gateway share an origin (recommended). If separated, allow-list exact origins only.
- Headers: CSP (script-src self + the remote origins), X-Content-Type-Options, Referrer-Policy, frame-ancestors none, HSTS in production.
- Gateway strips any incoming `Authorization`, `X-User-*` headers from the browser before adding its own.

## 7. Secrets and sensitive data

- **No secrets in Git.** Repository contains only `*.example.yml` templates. Real values in `C:\tre\config\<service>.yml` (or environment variables) with NTFS permissions limited to the service account.
- Passwords hashed with Spring Security's delegating encoder (bcrypt default; Argon2 considered at scaffolding).
- Vendor bank account numbers encrypted at rest (AES-GCM with a key from external config) and masked in APIs except for users with `VENDOR_BANK_VIEW`.
- Logs: never log tokens, passwords, full card numbers (not captured at all), full bank numbers, or customer mobile numbers in full (masked `98******21`).
- Card data: the ERP stores only tender type, amount and the terminal's reference/approval code. No PAN. This keeps the ERP out of PCI DSS card-data scope (to be confirmed by your acquirer).

## 8. Audit trail

- `audit_log` table per service: who, when (UTC), what action, entity type/id, before/after summary (changed fields only), reason code, correlation id, client IP (from gateway header).
- Written by an AOP `@Audited` aspect on service methods, in the same transaction as the change.
- Approval records are first-class rows on the document (not only audit log), so approval reports are simple queries.
- Audit rows are insert-only (DB user has no UPDATE/DELETE grant on `audit_log`).

## 9. Security tests (each service)

- Unauthenticated → 401; wrong permission → 403; right permission wrong location → 403.
- Self-approval rejected; cashier discount above limit without override rejected; expired/reused override token rejected.
- JWT with wrong issuer/audience/expired rejected (using test-issued tokens with a test key).
- Mass-assignment: DTOs cannot set server-owned fields (status, number, approver).
