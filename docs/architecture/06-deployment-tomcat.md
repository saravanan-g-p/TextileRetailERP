# Deployment Architecture (Windows, Tomcat, no containers)

## 1. Packaging decision (DEC-T11)

| App | Packaging | Why |
|---|---|---|
| service-discovery | Executable JAR | Infrastructure; must start first and independently; no benefit from a shared Tomcat |
| api-gateway | Executable JAR | Holds TLS, sessions and all traffic; must be isolated from service restarts |
| identity, organization, catalog, purchase, inventory, sales (and R2 services) | **Executable WAR** (`<packaging>war</packaging>`, `SpringBootServletInitializer`, `spring-boot-starter-tomcat` as `provided`) | The **same file** can be dropped into an external **Tomcat 11** `webapps` folder **or** run with `java -jar` on its embedded Tomcat 11. You choose per server without rebuilding |

**Brutally honest point:** putting every WAR into one Tomcat gives you one JVM. One memory leak, one `OutOfMemoryError`, one bad redeploy or one Tomcat restart takes down POS, purchase and identity together. It also defeats independent scaling. So:

- **Recommended (Option A):** run each service as its own process (`java -jar sales-service.war`) registered as a Windows service. Each has its own JVM, port, logs and restart. This is still Tomcat (embedded Tomcat 11), just one per service.
- **Supported (Option B):** external Tomcat 11 with **one instance per service** (one `CATALINA_HOME`, one `CATALINA_BASE` per service, each WAR deployed as `ROOT.war`). Verified with catalog-service on Tomcat 11.0.27. Grouping several services as context paths in one instance is **not** supported yet (see below).

Both options use identical artifacts and external config.

## 2. Ports (defaults, all configurable)

| App | Dev port | Option A prod port | Option B Tomcat instance / context path |
|---|---|---|---|
| service-discovery | 8761 | 8761 | JAR |
| api-gateway | 8080 | 443 (TLS) / 8080 internal | JAR |
| identity-service | 9000 | 9000 | `tomcat-identity` :9000, `ROOT` |
| organization-service | 8101 | 8101 | `tomcat-organization` :8101, `ROOT` |
| catalog-service | 8102 | 8102 | `tomcat-catalog` :8102, `ROOT` |
| purchase-service | 8103 | 8103 | `tomcat-purchase` :8103, `ROOT` |
| inventory-service | 8104 | 8104 (+ 8114 second instance) | `tomcat-inventory` :8104, `ROOT` |
| sales-service | 8105 | 8105 (+ 8115 second instance) | `tomcat-sales` :8105, `ROOT` |
| static frontends | 4200–4205 (`ng-serve` profile) or 8090 | Node `serve-web.mjs` or `tomcat-web` :8090 | `tomcat-web` :8090 |
| MySQL | 3306 | 3306 | — |
| Kafka | 9092 | 9092 (Linux VM recommended) | — |

Each Tomcat instance needs unique HTTP and shutdown ports (`conf/server.xml`). Step-by-step setup: [deployment guide, section 9](../deployment/deployment-guide.md#9-run-option-b-external-tomcat-11).

**Eureka with external Tomcat:** the service registers the port from its own configuration (`server.port`), so the connector port in `server.xml` must equal it (verified: catalog in Tomcat on 8102 was found and routed by the gateway). Context paths are not supported yet: the gateway strips `/api/<service>` and calls the service at its root. Supporting several services per Tomcat would need the service to publish `eureka.instance.metadata-map.contextPath` and a gateway filter that prefixes it; that is not built (R2 option).

## 3. Production topology (Release 1, single site)

```mermaid
flowchart TB
    U["Users in HO, CW, CMU, branches<br/>browsers over VPN or internet"] -->|HTTPS 443| GW
    subgraph APP["Windows Server: application host, 16 GB RAM minimum"]
        GW["api-gateway JAR<br/>TLS, BFF, routing"]
        EU["service-discovery JAR"]
        WEB["tomcat-web<br/>static Angular apps"]
        ID["identity-service"]
        OR["organization-service"]
        CA["catalog-service"]
        PU["purchase-service"]
        IN1["inventory-service #1"]
        IN2["inventory-service #2"]
        SA1["sales-service #1"]
        SA2["sales-service #2"]
    end
    subgraph DB["MySQL 8.4 server<br/>separate machine recommended"]
        MY[("schemas per service")]
    end
    subgraph KF["Linux VM recommended"]
        KA[("Kafka 4.x KRaft")]
    end
    GW --> WEB
    GW --> ID & OR & CA & PU & IN1 & IN2 & SA1 & SA2
    ID & OR & CA & PU & IN1 & IN2 & SA1 & SA2 -.-> EU
    ID & OR & CA & PU & IN1 & IN2 & SA1 & SA2 --> MY
    OR & CA & PU & IN1 & IN2 & SA1 & SA2 --> KA
```

Two instances of inventory and sales on the same host protect against a single JVM failure or a rolling redeploy, **not** against the host failing. True host-level fault tolerance needs a second application server; documented as an R2 option.

Sizing guide (to be revised after Q2): heap 512 MB per business service, 768 MB for inventory and sales, 512 MB gateway, 256 MB discovery. About 7–8 GB for JVMs plus OS. MySQL on its own machine with 8–16 GB RAM, SSD.

## 4. External configuration

```
C:\tre\
  config\                 <- outside source control, NTFS restricted
    application-common.yml   (Eureka URL, Kafka bootstrap, logging)
    identity-service.yml
    organization-service.yml
    catalog-service.yml
    purchase-service.yml
    inventory-service.yml
    sales-service.yml
    api-gateway.yml
    keys\ jwt-signing.p12, tls.p12
  logs\<service>\         <- JSON rolling logs
  apps\<service>\         <- .war / .jar files (Option A)
  tomcat\                 <- CATALINA_BASE folders (Option B)
```

- Each service has `spring.config.import=optional:file:${TRE_CONFIG_DIR:C:/tre/config}/application-common.yml,optional:file:${TRE_CONFIG_DIR:C:/tre/config}/<service>.yml`.
- Option B: `TRE_CONFIG_DIR` and per-app properties are passed through each Tomcat instance's `bin\setenv.bat` (`CATALINA_OPTS`), and per-WAR config through `conf\Catalina\localhost\<context>.xml` environment entries.
- Secrets: in those files or as Windows environment variables for the service account. Templates in `deployment/configuration-templates/*.example.yml`.
- Profiles: `dev` and `prod`. No code change to switch; only `SPRING_PROFILES_ACTIVE` and the config folder.

## 5. Startup order and verification

| Order | App | Ready when |
|---|---|---|
| 1 | MySQL | `mysqladmin ping` |
| 2 | Kafka | broker reachable on 9092 |
| 3 | service-discovery | `GET :8761/actuator/health` = UP |
| 4 | identity-service | `/.well-known/openid-configuration` returns JSON |
| 5 | organization-service | `/actuator/health/readiness` = UP |
| 6 | catalog-service | readiness UP |
| 7 | inventory-service | readiness UP |
| 8 | purchase-service | readiness UP |
| 9 | sales-service | readiness UP |
| 10 | api-gateway | readiness UP, all services listed in Eureka dashboard |
| 11 | tomcat-web | shell `index.html` loads |

`scripts\windows\start-all.ps1` starts the services in a dependency-safe order (discovery, identity, organization, gateway, catalog, purchase, inventory, sales, web) and waits for each health check; `scripts\windows\verify.ps1` checks every health URL, the web host and the sign-in redirect and exits non-zero on any failure.

Readiness includes DB connectivity and Flyway completion. Liveness never includes external dependencies (so a MySQL blip does not trigger restarts).

## 6. Deployment steps (Option B, Tomcat)

1. Stop the target Tomcat instance: `C:\tre\tomcat\tomcat-sales\bin\shutdown.bat` (or stop the Windows service).
2. Back up the current WAR from `webapps\`.
3. Copy `sales-service-<version>.war` to `webapps\sales.war` (file name = context path).
4. Start the instance; Tomcat unpacks and starts the app; Flyway migrates the schema.
5. Verify: `GET http://localhost:8105/sales/actuator/health/readiness`; check `logs\catalina.<date>.log` and `C:\tre\logs\sales-service\`.
6. If it fails: read `catalina` log first (deploy errors), then the service JSON log (application errors). Roll back by restoring the previous WAR. **Flyway migrations are forward-only**: every migration must be backward compatible with the previous app version (expand/contract), so rollback of the app never needs a DB rollback.

Option A is identical except step 3 replaces the file in `C:\tre\apps\sales-service\` and restarts the Windows service.

## 7. Frontend hosting

```
tomcat-web\webapps\ROOT\        <- frontend\web from `npm run build:web` (scripts/assemble-web.mjs)
  index.html, federation.manifest.json, shared bundles (the shell)
  remotes\admin-app\  remotes\masters-app\  remotes\purchase-app\  remotes\inventory-app\  remotes\pos-app\
  META-INF\context.xml, WEB-INF\rewrite.config, WEB-INF\web.xml   (generated)
```

- SPA fallback for the shell uses Tomcat's `RewriteValve` (`META-INF/context.xml` + `WEB-INF/rewrite.config`: serve `index.html` with status 200 for any path that is not under `/remotes/` and has no file extension). Tomcat matches these patterns against the whole path, unlike Apache `mod_rewrite`. Verified on Tomcat 11.0.27.
- Caching: content-hashed `.js`/`.css` for a year, `index.html` and the federation JSON files always revalidated (`ExpiresFilter` in the generated `web.xml`).
- Without Tomcat, `node serve-web.mjs` serves the same tree with the same rules (used by `start-all.ps1`).
- `federation.manifest.json` points to `/remotes/<name>/remoteEntry.json` (same origin through the gateway).
- The gateway routes `/` and `/remotes/**` to `tomcat-web`, `/api/**` to services, so the browser sees one origin.
- Deploy a remote by replacing its folder only; no other app is rebuilt.

## 8. Backups

- MySQL: nightly `mysqldump --single-transaction` per schema plus binary logs for point-in-time recovery; restore tested monthly. Script: `scripts\windows\backup-db.ps1` (see the deployment guide).
- Config folder and keys: backed up separately, encrypted.

## 9. CI guidance (optional, not required to run)

Any CI (Jenkins, GitLab CI, GitHub Actions, Azure DevOps) runs per app: `mvnw -B verify` (unit + integration tests, JaCoCo coverage, SpotBugs/PMD or Sonar analysis, OWASP dependency check), `npm ci && npm run lint && npm test -- --watch=false && npm run build`, then archives the WAR/JAR/dist as versioned artifacts. Nothing in the project requires CI to build or run locally.
