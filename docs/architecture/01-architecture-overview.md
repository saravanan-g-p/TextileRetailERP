# Phase 2 — Architecture Overview

Status: **Proposed, awaiting approval.** No scaffolding until approved.

Companion documents:
- [02-service-catalog.md](02-service-catalog.md): every service's responsibility, data, APIs, events, dependencies, failure behavior.
- [03-events-and-sagas.md](03-events-and-sagas.md): Kafka contracts, outbox, idempotency, sagas, reconciliation.
- [04-frontend-federation.md](04-frontend-federation.md): Angular shell, remotes, shared package, federation config.
- [05-security.md](05-security.md): OIDC, BFF, JWT, roles, location scopes, service-to-service auth.
- [06-deployment-tomcat.md](06-deployment-tomcat.md): local dev, Tomcat/JAR hosting, ports, startup order.
- [07-folder-structure-and-releases.md](07-folder-structure-and-releases.md): repository layout, Release 1 vs later.
- [08-cross-cutting.md](08-cross-cutting.md): logging, correlation, rate limits, caching, health, monitoring, testing strategy.

## 1. Guiding principles

1. **Split by consistency boundary, not by table.** Things that must change together in one database transaction live in one service.
2. **One owner per piece of data.** Other services get it through an API or an event, never by reading the table.
3. **The stock ledger is the truth**, owned only by inventory-service.
4. **No distributed transactions.** Cross-service processes use the outbox + Kafka + idempotent consumers, or a short synchronous reservation followed by an event.
5. **Fail honestly.** A fallback never pretends a business operation succeeded. "Cannot bill right now" is correct behavior when stock cannot be checked.
6. **Operable by a small team on Windows without containers.** That rules out a 14-service estate for Release 1.

## 2. Proposed services (Release 1 = bold)

| # | Service | Merges these candidates | R1? | Why this boundary exists |
|---|---|---|---|---|
| 1 | **api-gateway** | — | Yes | Single entry point, BFF login, routing, rate limits, correlation IDs |
| 2 | **service-discovery** (Eureka) | — | Yes | Instance registry for gateway and Feign load balancing |
| 3 | **identity-service** | Identity/Authentication | Yes | OIDC provider, users, roles, permissions, location scopes. Security-critical, changes rarely |
| 4 | **organization-service** | Organization & Branch | Yes | Org, locations, FY, business-rule settings. Read by everyone, owned by admins |
| 5 | **catalog-service** | Product & Variant Catalog, tax rules, pricing | Yes | Products, variants, UOM, barcodes, HSN and tax rules, prices. High read volume, HO-owned |
| 6 | **purchase-service** | Vendor Management + Purchase + vendor returns | Yes | Vendors exist to be purchased from; PO, GRN, QC, invoice and debit note must be consistent with each other |
| 7 | **inventory-service** | Inventory & Stock Ledger + Warehouse & Branch Transfer | Yes | Ledger, balances, reservations, rolls, transfers, adjustments, counts. Transfers are stock movements and must be atomic with the ledger |
| 8 | **sales-service** | Retail POS/Sales + customer Returns + customers | Yes | Invoice, tenders, returns, credit notes, shift/cash. Returns need the original invoice in the same transaction |
| 9 | manufacturing-service | Garment Design & Manufacturing | R2 | Designs, BOM, production orders, job cards, costing. Its own lifecycle and users |
| 10 | finance-service | Finance/Accounting | R2 | Payables, vendor payments, expenses, refunds ledger, GST summaries, GL or export |
| 11 | reporting-service | Reporting | R2 | Cross-service read models (margin, ageing, dead stock) fed by Kafka |
| 12 | notification-service | Notification | R3 | Email/SMS/WhatsApp alerts; nothing in R1 needs it |

**Release 1 runs 8 applications** (6 business + 2 infrastructure). I considered merging organization into identity to get to 7; I kept them separate (DEC-T25) because the authorization server should stay small and hardened.

## 3. Architecture diagram

```mermaid
flowchart LR
    subgraph Browser["Browser: HO, CW, CMU, branch staff"]
        SHELL["Angular shell host<br/>layout, nav, session, route guards"]
        R1["admin-app"]
        R2["masters-app<br/>product and vendor"]
        R3["purchase-app"]
        R4["inventory-app<br/>stock and transfers"]
        R5["pos-app"]
        R6["manufacturing-app R2"]
        R7["finance-app R2<br/>finance and reports"]
        SHELL -. "loads remoteEntry.json<br/>at runtime" .-> R1 & R2 & R3 & R4 & R5 & R6 & R7
    end

    STATIC["Static web hosting<br/>Tomcat ROOT or any web server<br/>one folder per app"]
    Browser -- "HTML, JS, CSS" --> STATIC

    subgraph Edge["Edge"]
        GW["api-gateway<br/>Spring Cloud Gateway Server WebMVC<br/>OAuth2 client BFF, token relay,<br/>rate limit, correlation ID"]
    end
    Browser -- "/api/** with session cookie + XSRF token" --> GW

    IDP["identity-service<br/>OIDC authorization server<br/>Spring Security 7"]
    GW -- "OIDC login, auth code + PKCE" --> IDP

    EUREKA["service-discovery<br/>Eureka server"]

    subgraph Services["Business services, each validates JWT"]
        ORG["organization-service"]
        CAT["catalog-service"]
        PUR["purchase-service"]
        INV["inventory-service"]
        SAL["sales-service"]
        MFG["manufacturing-service R2"]
        FIN["finance-service R2"]
        REP["reporting-service R2"]
    end
    GW -- "lb:// routing, JWT relayed" --> ORG & CAT & PUR & INV & SAL & MFG & FIN & REP
    Services -. "register, heartbeat" .-> EUREKA
    GW -. "fetch registry" .-> EUREKA
    Services -. "JWK set" .-> IDP

    SAL -- "Feign: reserve, release" --> INV
    SAL -- "Feign: price, tax lookup cached" --> CAT
    PUR -- "Feign: variant validation" --> CAT
    PUR -- "Feign: reserve for vendor return" --> INV
    MFG -- "Feign: reserve material R2" --> INV

    KAFKA[("Kafka 4.x KRaft<br/>topics per domain event")]
    PUR -- "outbox relay" --> KAFKA
    SAL -- "outbox relay" --> KAFKA
    INV -- "outbox relay" --> KAFKA
    CAT -- "outbox relay" --> KAFKA
    ORG -- "outbox relay" --> KAFKA
    KAFKA --> INV & PUR & SAL & FIN & REP

    subgraph MySQL["MySQL 8.4 server, one schema and one DB user per service"]
        DBI[("tre_identity")]
        DBO[("tre_organization")]
        DBC[("tre_catalog")]
        DBP[("tre_purchase")]
        DBV[("tre_inventory")]
        DBS[("tre_sales")]
        DBG[("tre_gateway<br/>sessions")]
        DBM[("tre_manufacturing R2")]
        DBF[("tre_finance R2")]
        DBR[("tre_reporting R2")]
    end
    IDP --- DBI
    ORG --- DBO
    CAT --- DBC
    PUR --- DBP
    INV --- DBV
    SAL --- DBS
    GW --- DBG
    MFG --- DBM
    FIN --- DBF
    REP --- DBR

    subgraph External["External, not integrated in R1"]
        EDC["Card terminal / UPI QR<br/>reference captured manually"]
        GSTN["GST e-invoice / e-way bill<br/>R3, if applicable"]
        ACC["Accounting software export<br/>R2 decision"]
        PRN["Thermal receipt and label printers<br/>browser print"]
    end
    R5 -.-> PRN
    SAL -. manual ref .- EDC
    FIN -.-> ACC
    SAL -.-> GSTN
```

## 4. What each infrastructure piece does, and does not do

| Component | Does | Does not |
|---|---|---|
| **API Gateway** (Spring Cloud Gateway Server WebMVC) | One public entry point. Routes `/api/{service}/**` to services. Acts as the **OAuth2 client (BFF)**: runs the OIDC login, keeps tokens server-side, relays the access token to services. Adds correlation ID, applies rate limits, enforces CORS/CSRF, strips spoofable headers. | Does not do business authorization (services do). Is not a service registry. Does not make a service highly available by itself. |
| **Eureka** (service-discovery) | A registry: each instance registers `name → host:port` and heartbeats. Clients fetch the list. | **No load balancing, no security, no fault tolerance by itself.** It only tells callers which instances exist and were recently alive. |
| **Client-side load balancing** (Spring Cloud LoadBalancer) | Inside the gateway and every Feign client: picks one instance from the Eureka list per call (round robin by default) when a URI is `lb://inventory-service`. | Does not retry or open circuits; that is Resilience4j. Does not know whether a business call succeeded. |
| **OAuth2 / OIDC authentication** | identity-service authenticates a person (password, later MFA) and issues an ID token (who logged in) and an access token (what the client may call). OIDC is the identity layer on top of OAuth 2.0. | Authentication alone does not decide whether this user may approve this PO at this branch. |
| **JWT authorization** | Each service is an OAuth2 **resource server**: validates the access token's signature (JWK set from identity-service), issuer, audience and expiry, then maps claims (roles, permissions, location scopes) to Spring Security authorities and checks them per endpoint and per record. | A valid JWT does not prove the user may see branch B05's stock; the service must also check the location scope in data queries. |
| **Synchronous Feign calls** | Used only when the caller **cannot continue without an immediate answer**: POS reserving stock, purchase validating a variant. Every client has timeouts, a Resilience4j circuit breaker, bounded retries only on idempotent calls, and an error mapped to a clear business failure. | Not for notifications, reporting or anything that can happen later. A fallback never returns "success". |
| **Asynchronous Kafka events** | Used when the producer's transaction is complete and others must react: GRN posted → stock in; invoice posted → stock issue; price changed → cache eviction. Published through the outbox so the event is never lost and never sent for a rolled-back transaction. | Not used to ask a question and wait. Not exactly-once: consumers must be idempotent. |
| **Resilience4j** | Circuit breaker, time limiter, retry and bulkhead around Feign calls; rate limiter inside services for expensive endpoints. | Cannot fix a business failure; only stops one slow dependency from exhausting threads. |

## 5. Communication matrix (Release 1)

| Caller → Callee | Style | Purpose | Timeout | Retry | If callee is down |
|---|---|---|---|---|---|
| sales → inventory | Feign | Reserve / release stock for POS lines | 2 s | 2 retries, same Idempotency-Key | POS shows "Stock service unavailable, cannot add item". No bill. |
| sales → catalog | Feign + cache | Barcode → variant, price, tax rule | 1.5 s | 1 retry (GET) | Served from cache if present (prices are revalidated at finalize; if catalog is down at finalize and cache entry is older than TTL, finalize fails) |
| purchase → catalog | Feign | Validate variant, UOM, HSN on PO/GRN | 2 s | 1 retry (GET) | Document save rejected with clear error |
| purchase → inventory | Feign | Reserve stock for vendor return | 2 s | 2 retries with key | Purchase return cannot be posted |
| purchase → Kafka | Event | `purchase.grn-posted.v1`, `purchase.return-posted.v1`, `purchase.qc-completed.v1` | — | Outbox relay retries forever, alerts | Events wait in outbox; GRN shows "stock posting pending" |
| sales → Kafka | Event | `sales.invoice-posted.v1`, `sales.return-posted.v1`, `sales.bill-abandoned.v1` | — | as above | Reservations hold stock (no oversell); issue posted when Kafka returns |
| inventory → Kafka | Event | `inventory.stock-received.v1`, `inventory.stock-receipt-rejected.v1`, `inventory.transfer-*.v1`, `inventory.stock-valuation-changed.v1` | — | as above | — |
| catalog → Kafka | Event | `catalog.variant-changed.v1`, `catalog.price-changed.v1`, `catalog.tax-rule-changed.v1` | — | as above | Sales caches expire by TTL |
| organization → Kafka | Event | `organization.location-changed.v1`, `organization.setting-changed.v1` | — | as above | Consumers keep last known copy |
| all services → organization | Feign at startup + event refresh | Load settings and location list into a local read-only copy | 3 s | yes | Service starts with last persisted copy; refuses to start only if it has never loaded settings |

## 6. Transaction boundaries

- **Inside a service:** one Spring `@Transactional` service method = one MySQL transaction (InnoDB, READ COMMITTED isolation for posting services, explicit row locks where stock is touched). Document + its lines + ledger rows + outbox row commit together.
- **Across services:** never one transaction. Either (a) a **reservation** (synchronous, idempotent, expires) followed by an event that confirms it, or (b) **choreography** through events with idempotent consumers and a compensating document when a later step is rejected. Details and every saga: [03-events-and-sagas.md](03-events-and-sagas.md).

## 7. Sequence: login and first API call

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant SH as Angular shell
    participant GW as api-gateway BFF
    participant IDP as identity-service
    participant SVC as catalog-service

    U->>SH: open https://erp.example.local/
    SH->>GW: GET /api/session/me
    GW-->>SH: 401 not logged in
    SH->>U: redirect to /oauth2/authorization/tre
    U->>GW: GET /oauth2/authorization/tre
    GW->>U: 302 to IDP authorize, code + PKCE + state + nonce
    U->>IDP: login form, password
    IDP->>U: 302 back to GW with code
    U->>GW: GET /login/oauth2/code/tre?code=...
    GW->>IDP: exchange code for tokens, client secret from external config
    IDP-->>GW: access token JWT, ID token, refresh token
    GW->>GW: store tokens in server session, JDBC
    GW-->>U: Set-Cookie SESSION HttpOnly Secure SameSite=Lax, XSRF-TOKEN cookie
    SH->>GW: GET /api/session/me
    GW-->>SH: user, roles, permissions, locations
    SH->>GW: GET /api/catalog/v1/variants?barcode=... with cookie + X-XSRF-TOKEN
    GW->>SVC: same request + Authorization Bearer JWT + X-Correlation-Id
    SVC->>SVC: validate JWT via cached JWK set, check permission and location
    SVC-->>GW: 200
    GW-->>SH: 200
```

## 8. Key trade-offs, stated plainly

- **8 apps for R1 is still a lot to run on Windows without containers.** It is the floor that respects your microservice and DB-ownership requirements. If you ever want to trade that for simplicity, a modular monolith with the same package boundaries would be cheaper to operate. I am not recommending that switch, because you asked for microservices explicitly; I am telling you the cost.
- **POS depends on two services being up (sales and inventory).** This is the price of "no oversell" with DB-per-service. Mitigation is running two instances of each on separate JVMs and clear failure messages, not a fake fallback.
- **Kafka is the hardest piece to run on Windows.** If running a Linux VM is not possible, the outbox pattern still gives correctness; the relay could deliver over HTTP instead of Kafka as a documented fallback design. I recommend Kafka on Linux.
- **identity-service built in-house** means you own password reset, lockout and MFA code. Keycloak would give these for free but is a separate product to install and patch. Because services only validate JWTs, swapping later is cheap.
