# Backend

Java 25, Spring Boot 4.2.0, Spring Cloud 2026.0.0 (DEC-T33). Ten Maven modules, built together by the aggregator
`pom.xml` (it is not a parent: each service keeps `spring-boot-starter-parent` as its own parent).

## Build and test

```
./mvnw -B verify          # Windows: mvnw.cmd -B verify   (compiles, runs the unit tests, packages)
./mvnw -B package -DskipTests
./mvnw -B verify -pl sales-service -am     # one service and the libraries it needs
```

The wrapper downloads Maven 3.9.11 on first use; only a JDK 25 is needed. Last verified: BUILD SUCCESS, 101 unit
tests (tre-tax-core 38, tre-service-commons 14, discovery 1, gateway 6, identity 9, purchase 11, inventory 4,
sales 18), on Linux.

Do not rebuild while the stack is running from `target/`: the build replaces the archives under the running
services.

## Modules

| Module | Packaging | Port | Schema | Gateway prefix | Responsibility |
|---|---|---|---|---|---|
| `libraries/tre-tax-core` | jar | — | — | — | Pure GST calculation: inclusive/exclusive, intra/inter-state heads, slab selection, rounding (BR-TAX-*) |
| `libraries/tre-service-commons` | jar | — | — | — | Problem-details errors, correlation ids, idempotency keys, transactional outbox, audit, reference-data consumer |
| `service-discovery` | jar | 8761 | — | — | Eureka server (basic auth) |
| `api-gateway` | jar | 8080 | `tre_gateway` (sessions) | — | OAuth2 BFF: sign-in, session cookie, CSRF, token relay, routing, CSP, rate limits; serves the web tree from `TRE_WEB_ORIGIN` |
| `identity-service` | war | 9000 | `tre_identity` | `/api/identity` | OIDC authorization server, users, roles and location scopes, password policy, supervisor overrides |
| `organization-service` | war | 8101 | `tre_organization` | `/api/organization` | Organization, GSTIN, locations, transfer routes, fiscal periods, settings, approval rules, reason codes |
| `catalog-service` | war | 8102 | `tre_catalog` | `/api/catalog` | Categories, brands, sizes, colours, UOMs, HSN, provisional GST rule sets, products, variants, barcodes, prices |
| `purchase-service` | war | 8103 | `tre_purchase` | `/api/purchase` | Vendors (encrypted bank accounts), purchase orders with approval bands, goods receipts with fabric rolls, QC |
| `inventory-service` | war | 8104 | `tre_inventory` | `/api/inventory` | Ledger, balances by zone, moving average cost, rolls and remnants, reservations, transfers, adjustments |
| `sales-service` | war | 8105 | `tre_sales` | `/api/sales` | Terminals, shifts, POS bills, discounts and overrides, GST invoices, tenders, returns, credit notes, voids |

The gateway strips `/api/<service>` and calls the service at its root, for example
`/api/sales/v1/bills/...` → `sales-service /v1/bills/...`. With the `dev` profile every business service serves
its OpenAPI document at `/v3/api-docs` and Swagger UI at `/swagger-ui.html`.

`inventory-service/README.md` and `sales-service/README.md` describe those two services' flows in detail. The
architecture documents describe every service: [service catalog](../docs/architecture/02-service-catalog.md),
[events and sagas](../docs/architecture/03-events-and-sagas.md).

## Configuration

Each service reads, in this order of precedence: environment variables, then
`${TRE_CONFIG_DIR}/<service>.yml`, then `${TRE_CONFIG_DIR}/application-common.yml`, then its built-in
`application.yml` (safe defaults, no secrets). `TRE_CONFIG_DIR` defaults to `C:/tre/config`. Templates:
[deployment/configuration-templates](../deployment/configuration-templates/README.md).

Profiles: `dev` (readable logs, Swagger, identity may generate a temporary signing key) and `prod` (secure cookies,
so HTTPS in front of the gateway and identity; JSON logs in `TRE_LOG_DIR`). The gateway also has `ng-serve` for
frontend development with `ng serve` (see `frontend/README.md`).

Common environment variables: `TRE_DB_HOST`, `TRE_DB_PORT`, `TRE_DB_SSL_MODE`, `TRE_ISSUER_URI`,
`TRE_PUBLIC_URL` (identity), `TRE_WEB_ORIGIN` (gateway), `TRE_JWT_KEYSTORE`, `TRE_JWT_KEYSTORE_PASSWORD`.

## Run locally

Start MySQL and Kafka, create the schemas (`scripts/windows/init-local-db.ps1`), fill in the configuration, then
start in this order and wait for each `/actuator/health` to report UP:

```
java -jar service-discovery/target/service-discovery-0.1.0-SNAPSHOT.jar
java -jar identity-service/target/identity-service.war --spring.profiles.active=dev
java -jar organization-service/target/organization-service.war --spring.profiles.active=dev
java -jar api-gateway/target/api-gateway.jar --spring.profiles.active=dev
java -jar catalog-service/target/catalog-service.war --spring.profiles.active=dev
java -jar purchase-service/target/purchase-service.war --spring.profiles.active=dev
java -jar inventory-service/target/inventory-service.war --spring.profiles.active=dev
java -jar sales-service/target/sales-service.war --spring.profiles.active=dev
```

On Windows, `scripts\windows\start-all.ps1` does this. Each service applies its Flyway migrations at startup.
