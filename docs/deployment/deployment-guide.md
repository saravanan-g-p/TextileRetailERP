# Deployment Guide (Windows, no containers)

How to install, configure, build, start, verify, back up and upgrade the Textile Retail ERP on Windows Server, with
Tomcat hosting and no Docker. Architecture background: [06-deployment-tomcat.md](../architecture/06-deployment-tomcat.md).

## 0. What has been verified, and where

Be clear about this before you plan a go-live. Everything below was run in a **Linux** test environment on
1 Dec 2026 (IST). Nothing has been run on Windows yet.

| Area | Verified (Linux) | Not verified |
|---|---|---|
| Backend build `mvnw verify` (10 modules, 101 unit tests) | yes | on Windows (`mvnw.cmd`) |
| Frontend build, platform unit tests 10/10, web tree assembly | yes | on Windows |
| Database: schemas, users, migrations, 63/63 constraint tests, concurrency | yes, MySQL 8.4.2 | the Windows MSI build of MySQL 8.4 |
| Whole stack end to end: API suites 46 + 38 + 79 + 78 + 90 checks, browser test 25/25 | yes | — |
| Browser test through an HTTPS gateway on the `prod` profile (secure cookies, JSON logs) | yes, self-signed certificate | a real certificate and DNS name |
| Identity signing tokens from a real PKCS12 keystore | yes | — |
| Option B: a service WAR and the web tree inside external **Tomcat 11.0.27** | yes, catalog-service and the web tree | the other WARs in Tomcat, Tomcat as a Windows service |
| Kafka topic script; MySQL dump with the least-privilege backup account, and restore | yes | the PowerShell backup script itself |
| PowerShell scripts in `scripts\windows` | written for PowerShell 5.1 and 7 | **not executed** (no Windows host was available) |

Run sections 3 to 7 on a Windows test server first and fix anything that differs before production.

## 1. Servers and prerequisites

| Component | Version | Where |
|---|---|---|
| JDK | 25 (LTS), 64-bit, any OpenJDK build such as Eclipse Temurin | application server |
| Node.js | 22.22.3 or later 22.x, or 24.15+ (required by Angular 22.2) | build machine; application server only if Node serves the web tree |
| MySQL | 8.4 LTS | its own server recommended (SSD, 8 to 16 GB RAM) |
| Apache Kafka | 4.4.0, KRaft mode | a small Linux VM (Kafka does not support Windows as a production platform) |
| Apache Tomcat | 11.0.x (Option B and/or for the web tree) | application server |
| Maven | not needed: the wrapper downloads Maven 3.9.11 | build machine |

Application server sizing for Release 1: 4 cores, 16 GB RAM. Heaps used by `start-all.ps1`: discovery 256 MB,
gateway 512 MB, identity 384 MB, every other service 512 MB.

Ports (all on the application server unless noted): discovery 8761, gateway 8080 (or 443 with TLS), identity 9000,
organization 8101, catalog 8102, purchase 8103, inventory 8104, sales 8105, web 8090, MySQL 3306 (DB server),
Kafka 9092 (Kafka VM). Only the gateway and identity need to be reachable from users' browsers (section 6).

## 2. Folder layout on the server

```
C:\tre\
  app\        service-discovery.jar, api-gateway.jar, <service>.war        (build-all.ps1 copies them here)
  web\        built web tree: shell, remotes\<app>\, WEB-INF\, META-INF\     (served on :8090)
  config\     application-common.yml, <service>.yml, keys\jwt-signing.p12  (secrets: restrict with icacls)
  logs\       one folder or file per service
  run\        PID files written by start-all.ps1
  backups\    backup-db.ps1 output
```

`TRE_HOME`, `TRE_CONFIG_DIR` and `TRE_LOG_DIR` move these folders if you need another drive.

## 3. Database

1. Install MySQL 8.4 LTS and keep binary logging on (the default) for point-in-time recovery. The server time zone
   does not matter: every service pins its session to UTC. The next step sets `log_bin_trust_function_creators=1`
   with `SET PERSIST`, which the migrations need because they create triggers (DEC-T29).
2. Create the schemas and users, typing one password per service user when asked:
   ```powershell
   powershell -ExecutionPolicy Bypass -File scripts\windows\init-local-db.ps1 -MySqlHost dbserver -Port 3306
   ```
   It pipes `database\development\create-schemas-and-users.sql` into `mysql.exe` with your passwords filled in, so
   they are never written to disk. Tables are created later by each service (Flyway) at its first start.
3. Optional, test servers only: `database\reference-data\dev-sample-data.sql` loads sample masters.

Each service has two users: `tre_<service>_app` (data only) and `tre_<service>_migrator` (DDL, used by Flyway at
startup). A service can read only its own schema.

## 4. Kafka (Linux VM)

1. Install Kafka 4.4.0 in KRaft mode (`bin/kafka-storage.sh format`, then `bin/kafka-server-start.sh`), as a
   systemd service. Set `auto.create.topics.enable=false` and `advertised.listeners` to the VM's name.
2. Create the topics with their partition counts and clean-up policies (DEC-T70):
   ```bash
   KAFKA_HOME=/opt/kafka ./scripts/linux/kafka-create-topics.sh kafka-vm:9092 1
   ```
   Use replication factor 3 on a three-broker cluster. The services also create their topics at startup, so this
   step makes the topics exist before the first start; it never changes an existing topic.
3. Put `kafka-vm:9092` in `C:\tre\config\application-common.yml` (`spring.kafka.bootstrap-servers`).

## 5. Configuration and secrets

```powershell
powershell -File scripts\windows\new-config.ps1            # copies the templates to C:\tre\config, never overwrites
powershell -File scripts\windows\new-secret.ps1 -Bytes 32  # run once per secret you need
powershell -File scripts\windows\create-signing-key.ps1    # RSA 3072 PKCS12 for identity, alias tre-jwt
```

Then edit every file in `C:\tre\config` and replace each `<...>` placeholder; the table in
[deployment/configuration-templates/README.md](../../deployment/configuration-templates/README.md) lists them.
Restrict the folder to the service account:

```powershell
icacls C:\tre\config /inheritance:r /grant:r "<svc-account>:(OI)(CI)R" "Administrators:(OI)(CI)F"
```

Rules: no secret ever goes into the repository; any value can instead be an environment variable (it wins over the
file); remove `bootstrap-admin.password` from `identity-service.yml` after the first sign-in.

## 6. Public addresses and TLS (required for the `prod` profile)

The `prod` profile marks the session cookies `Secure`, so browsers only send them over HTTPS. Two components are
opened by users' browsers and need HTTPS and a DNS name:

| Component | Example address | Setting |
|---|---|---|
| api-gateway (the application) | `https://erp.example.in` | `TRE_PUBLIC_URL` on identity (the sign-in redirect goes back here) |
| identity-service (the sign-in page) | `https://login.example.in` | `TRE_ISSUER_URI` on identity **and** on the gateway |

Use Spring Boot's own TLS on both, in `api-gateway.yml` and `identity-service.yml` (this is exactly what was tested):

```yaml
server:
  port: 443                       # 9443 or 443 on identity
  ssl:
    enabled: true
    key-store: C:/tre/config/keys/tls.p12
    key-store-type: PKCS12
    key-store-password: "<TLS_KEYSTORE_PASSWORD>"
    key-alias: tls
```

Keep `server.ssl` settings out of `application-common.yml`: a service with half an SSL configuration fails to start
("no trust material is configured"). All other services, the web host and discovery stay on plain HTTP on the
private network or on 127.0.0.1. A reverse proxy (IIS ARR, nginx) in front instead is fine; then enable
`server.forward-headers-strategy=framework` (already on in the gateway) and pass `X-Forwarded-Proto`.

## 7. Build

On the build machine (or the server), from the repository root:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\windows\build-all.ps1
```

It runs `backend\mvnw.cmd -B verify` (compiles and runs the unit tests), `npm ci`, the frontend unit tests and
`npm run build:web`, then copies the artifacts to `C:\tre\app` and the web tree to `C:\tre\web`. `-SkipTests`
skips the tests for a rebuild you have already tested; `-SkipFrontend` builds the backend only.

The same steps by hand:

```
cd backend   && mvnw.cmd -B verify
cd frontend  && npm ci && npm test && npm run build:web     (output: frontend\web)
```

## 8. Run: Option A (recommended), one process per service

```powershell
powershell -File scripts\windows\start-all.ps1 -Profile prod     # or -Profile dev for an http-only trial
powershell -File scripts\windows\verify.ps1 -Gateway https://erp.example.in
powershell -File scripts\windows\stop-all.ps1
```

`start-all.ps1` starts discovery, identity, organization, the gateway, catalog, purchase, inventory and sales in
that order, waits for each health check, then serves the web tree with Node on 127.0.0.1:8090 (`-NoWeb` if Tomcat
serves it, section 9). `verify.ps1` checks every health URL, the web host, that the API answers 401 without a
session and that the application redirects to the sign-in page. Exit code 0 means all passed.

**Windows services.** For production, each `java -jar` must survive a reboot and restart on failure. Use Apache
Commons Daemon `prunsrv.exe` (it ships in the Windows zip of Tomcat) to register one service per JAR/WAR with the
same command line that `start-all.ps1` uses, `--Startup=auto`, and the environment variables `TRE_CONFIG_DIR` and
`TRE_LOG_DIR`. Set dependencies so discovery starts first. A simpler alternative is a scheduled task that runs
`start-all.ps1 -Profile prod` at startup under the service account. Neither has been tested yet.

## 9. Run: Option B, external Tomcat 11

The same WAR files deploy unchanged into Tomcat 11 (verified with catalog-service on Tomcat 11.0.27):

- **One Tomcat instance per service**, each its own `CATALINA_BASE` with unique HTTP and shutdown ports in
  `conf\server.xml` (8102 and 8015 for catalog, and so on), and the WAR copied as `webapps\ROOT.war`. The gateway
  routes by service name through discovery and expects each service at the root path, so do **not** deploy two
  services as context paths in one Tomcat: that layout needs path rewriting in the gateway that is not built.
- `bin\setenv.bat` of each instance:
  ```bat
  set "CATALINA_OPTS=-Xmx512m -Dspring.profiles.active=prod"
  set "TRE_CONFIG_DIR=C:\tre\config"
  set "TRE_LOG_DIR=C:\tre\logs"
  ```
- The port in `server.xml` must equal the port in that service's configuration (for example 8102 for catalog):
  the service registers that port with discovery.
- Register each instance as a Windows service with `bin\service.bat install tre-catalog` (sets up procrun).

**The web tree in Tomcat** (verified): copy `C:\tre\web` to `webapps\ROOT` of a Tomcat instance listening on 8090.
The generated `META-INF\context.xml` and `WEB-INF\rewrite.config` answer client-side routes such as `/pos/bill`
with the shell (status 200), give a real 404 for missing files and for anything under `/remotes/`, and
`WEB-INF\web.xml` caches the content-hashed `.js`/`.css` files for a year while `index.html` and the federation
JSON files are always revalidated. Start the services with `start-all.ps1 -NoWeb` when Tomcat serves the web tree.

## 10. First sign-in

1. Open the gateway address. You are sent to the identity sign-in page.
2. Sign in as `admin` with the `bootstrap-admin.password` from `identity-service.yml`; you must choose a new
   password at once.
3. Remove `bootstrap-admin.password` from `identity-service.yml`.
4. In Admin, set up the organization, locations, users and settings; then masters (categories, HSN codes, GST rule
   sets, products, prices, vendors). GST rules start as **provisional** and are shown as such until your CA
   confirms them (BR-TAX-09, DEC-T58).

## 11. Backups and restore

```powershell
$env:TRE_BACKUP_PASSWORD = '...'   # for a scheduled task; otherwise the script asks
powershell -File scripts\windows\backup-db.ps1 -User tre_backup -Keep 14
```

One consistent `mysqldump --single-transaction` per schema with triggers, into `C:\tre\backups\<date_time>\`,
with a `SHA256SUMS` file; the oldest runs beyond `-Keep` are deleted. The dump options and a restore were verified
on MySQL 8.4.2 with exactly the account below (all rows and all 12 triggers of the sales schema came back).
Create the backup account once:

```sql
CREATE USER 'tre_backup'@'localhost' IDENTIFIED BY '<password>';
GRANT SELECT, SHOW VIEW, TRIGGER, LOCK TABLES ON `tre\_%`.* TO 'tre_backup'@'localhost';
GRANT PROCESS ON *.* TO 'tre_backup'@'localhost';
```

Schedule it nightly, copy the folder off the server, keep binary logs for point-in-time recovery, and test a
restore every month. Restore one schema with the owning service stopped:
`mysql --defaults-extra-file=<option file> tre_sales < tre_sales.sql`. Restoring triggers needs a user allowed to
create them (root, or `log_bin_trust_function_creators=1`).

After a restore, consumers that keep copies of reference data (prices, tax rules, locations) rebuild them from the
compacted Kafka topics when their copy is empty; Kafka itself is not part of this backup.

## 12. Upgrades

1. Back up (section 11).
2. Build the new version (section 7) and copy the new files over `C:\tre\app` or the Tomcat `webapps\ROOT.war`.
3. Restart the changed services. Flyway applies new migrations at startup; migrations are forward-only and always
   compatible with the previous application version, so rolling the application back never needs a database
   rollback.
4. Run `verify.ps1`. A service that restarts is listed in discovery again after about 30 seconds; until then the
   gateway answers 503 for its API.
5. Frontend only: replace `C:\tre\web` (or a single `remotes\<app>` folder). Browsers pick up the new
   `remoteEntry.json` at once because the JSON files are never cached.

## 13. Logs and troubleshooting

| Symptom | Look at |
|---|---|
| A service does not reach UP | `C:\tre\logs\<service>.out` (Option A) or Tomcat `logs\catalina.*.log`, then the service log |
| 503 "service is not available" from the gateway | discovery dashboard `http://localhost:8761`; the service may still be registering (30 s) |
| Sign-in loops or "invalid redirect" | `TRE_PUBLIC_URL` on identity must equal the gateway's public address |
| Blank page, console mentions Content Security Policy | `tre.gateway.content-security-policy`; `blob:` must stay in `script-src` (Native Federation module shims) |
| Document stuck in "stock pending" | Kafka reachable from every service; topic list (section 4); the document's Resend action |

With the `prod` profile, logs are JSON (Elastic Common Schema) in `TRE_LOG_DIR`, one line per event, with the
correlation id of each request.

## 14. Security checklist before go-live

- HTTPS on the gateway and identity with a trusted certificate; `prod` profile everywhere.
- `C:\tre\config` restricted to the service account; no secret in any file under the repository.
- A different password for every MySQL user; `bootstrap-admin.password` removed after first sign-in.
- Only 443 (gateway) and the identity HTTPS port open to users; MySQL, Kafka, discovery and the services reachable
  only from the application server.
- Backups scheduled, copied off the server, and a restore tested.
- CA sign-off on GST rules (BR-TAX-09, DEC-T58, DEC-T68) and on the invoice, receipt, challan and e-way bill
  formats before any statutory use. Until then the system makes no compliance claim.
