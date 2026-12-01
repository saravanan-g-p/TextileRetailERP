# Cross-Cutting Concerns

## 1. Correlation and tracing
- Gateway accepts a valid incoming `X-Correlation-Id` only from trusted internal callers; otherwise generates one. It is added to every downstream request, Feign call (request interceptor) and Kafka record header, and returned in every response and Problem Details body.
- Micrometer Tracing (W3C `traceparent`) propagates trace/span IDs; logs include `traceId`, `spanId`, `correlationId`, `userId`, `locationId`.
- A servlet filter puts these into the logging MDC; a Kafka record interceptor restores them for consumers.

## 2. Structured logging
- Spring Boot structured logging (ECS JSON) to rolling files under `C:\tre\logs\<service>\`, console in dev as readable text.
- Never log request bodies by default. Never log secrets, tokens, passwords, bank numbers, full mobile numbers.
- Business events logged at INFO with stable `event.action` names (`grn.posted`, `stock.reserved`, `invoice.posted`).
- Centralized search: in R1, logs are JSON files you can search with PowerShell (`Select-String`) by correlation ID. A log platform (ELK/OpenSearch, Grafana Loki) is a recommended later step; nothing in code changes.

## 3. Interceptors, filters and AOP (where they earn their place)
| Mechanism | Used for | Not used for |
|---|---|---|
| Servlet filter | Correlation ID, MDC, request timing, idempotency key capture | Business rules |
| Feign `RequestInterceptor` | Token propagation, correlation ID | Retries (Resilience4j does that) |
| Angular HTTP interceptors | Correlation ID, Problem-Details mapping, 401 handling | Auth tokens (BFF) |
| AOP `@Audited` | Audit rows in the same transaction | Transactions (Spring's own) |
| AOP `@LocationScoped` | Location-scope checks on service methods | Replacing query filters |
| AOP `@Idempotent` | Store and replay responses for command endpoints | — |

## 4. Rate limiting
| Where | Limit (default) | Why |
|---|---|---|
| Gateway `/login`, `/oauth2/token` path to identity | 10 / min / IP | Credential stuffing |
| identity `/v1/overrides` | 5 / min / terminal | Supervisor PIN guessing |
| Gateway per user, all APIs | 600 / min | Runaway clients |
| Report endpoints | 10 / min / user | Heavy queries |
Responses: `429` with `Retry-After`. Implementation library confirmed at scaffolding (Bucket4j-based filter for Gateway Server WebMVC).

## 5. Caching (only two places, DEC-T16)
| Cache | Where | Invalidation | TTL |
|---|---|---|---|
| Variant/price/tax by barcode | sales-service, Caffeine, max 200k entries | `catalog.price-changed`, `variant-changed`, `tax-rule-changed` events evict keys | 5 min |
| JWK set | every resource server | Key rotation: unknown `kid` triggers refetch | Spring default |
| Organization settings and locations | every service, as **local tables** (not a cache) | `organization.*` events | — |
No caching of stock balances, ever.

## 6. Health, readiness, liveness
- `/actuator/health/liveness`: process only.
- `/actuator/health/readiness`: DB reachable, Flyway done, Kafka producer metadata available (for event producers), outbox lag below threshold.
- Actuator exposed on the service port but only `health`, `info`, `prometheus` without auth; everything else requires an `OPS` role or is disabled.

## 7. Monitoring and alerting (recommendations)
- Metrics: Micrometer Prometheus endpoint per service. A Prometheus + Grafana install on Windows or Linux is optional and not required to run.
- Alert on: any service readiness DOWN > 1 min; outbox oldest pending > 2 min; any DLT record; reservation expiry spikes; ledger/balance drift ≠ 0; POS finalize p95 > 2 s; MySQL connections > 80 %; disk free < 15 %; failed logins spike.
- Daily business exception report (discount overrides, voids, returns without bill, negative-stock attempts, posting exceptions).

## 8. Resilience defaults (Feign + Resilience4j)
| Client | Connect / read timeout | Retry | Circuit breaker | Bulkhead |
|---|---|---|---|---|
| sales → inventory | 500 ms / 2 s | 2, with idempotency key | 50 % of 20 calls, open 15 s | 25 concurrent |
| sales → catalog | 500 ms / 1.5 s | 1 (GET) | 50 % of 20, open 15 s | 25 |
| purchase → catalog | 500 ms / 2 s | 1 (GET) | 50 % of 20, open 30 s | 10 |
| purchase → inventory | 500 ms / 2 s | 2, with key | 50 % of 20, open 30 s | 10 |
Fallbacks raise a typed `DependencyUnavailableException` → 503 Problem with `code`. They never return default data for a write.

## 9. API standards
- OpenAPI 3 via springdoc (version pinned at scaffolding), Swagger UI enabled in dev only; specs exported to `docs/api-documentation/<service>.openapi.json` during build.
- URI versioning `/v1`; additive changes only; deprecations announced with `Deprecation` and `Sunset` headers.
- Request/response DTOs only (Java records), Bean Validation on every request DTO, MapStruct mappers (version pinned at scaffolding), no entities in APIs.
- Pagination: `page`, `size`, `sort`; response `{content, page, size, totalElements, totalPages}`.
- Money: `BigDecimal` serialized as string; quantities `BigDecimal` with explicit scale.

## 10. Testing strategy (every service)
| Level | Tooling | Examples |
|---|---|---|
| Unit | JUnit 5, Mockito, AssertJ | Tax slabs and rounding; weighted average cost; discount limits; return value apportionment; UOM conversions |
| Repository / integration | Spring Boot test slices against a **local MySQL test schema** (`tre_<service>_test`), Flyway applied fresh | Unique constraints, ledger duplicate rejection, lock behavior |
| API | MockMvc / `@WebMvcTest` | Validation errors, Problem Details shape, pagination |
| Security | spring-security-test with test-signed JWTs | 401/403, location scope, separation of duties |
| Idempotency | Integration | Same key twice → one document, same response |
| Concurrency | Integration with parallel threads | 20 parallel reservations for 10 units → exactly 10 succeed; two cuts on one roll never exceed length |
| Messaging / saga | spring-kafka-test embedded broker | Duplicate event ignored; poison event → DLT; GRN → stock-received round trip; sale issue failure path |
| Contract | JSON Schema validation of produced/consumed events; OpenAPI diff between versions | — |
| E2E | Playwright against a running local stack | The R1 vertical slice |
Commands per service: `mvnw.cmd -B test` (unit), `mvnw.cmd -B verify -Pintegration` (integration, needs local MySQL), `mvnw.cmd -B verify -Ptestcontainers` (optional, needs a container runtime). Results are recorded in `docs/testing/` with date, command and outcome, and only after actually running them.
