# Textile Retail ERP

Multi-branch textile retail ERP for one GSTIN in one state: head office, central warehouse, central manufacturing unit
and branches. Release 1 covers organization and users, product and vendor masters with provisional GST rules,
purchasing with goods receipt and QC, inventory with fabric rolls, transfers and adjustments, and branch POS with
returns, credit notes and voids.

Angular 22 (Native Federation) frontends, Java 25 / Spring Boot 4.2 microservices, MySQL 8.4, Kafka 4.4, hosted on
Windows with embedded or external Tomcat 11. No Docker.

## Status (1 Dec 2026)

Release 1 is built and verified end to end in a Linux test environment. It has **not** been run on Windows yet, and
the GST rules are provisional until a chartered accountant confirms them. Details: [docs/STATUS.md](docs/STATUS.md).

| Check | Result |
|---|---|
| Backend build, 10 modules, unit tests | 101/101 pass |
| Frontend: 6 apps build, platform unit tests | 10/10 pass |
| Database on MySQL 8.4.2: constraint tests, concurrent reservations | 63/63, 10 of 10 reserved with 20 clients |
| End-to-end API suites, whole stack from empty schemas | 46/46, 38/38, 79/79, 78/78, 90/90 |
| Browser test (sign-in, every app, a POS cash sale, no script/CSP errors) | 25/25 over HTTP, over HTTPS on the `prod` profile, and with Tomcat 11 hosting |

## Repository

| Folder | Contents |
|---|---|
| [backend/](backend/README.md) | Maven build of the libraries, discovery, gateway and 6 business services |
| [frontend/](frontend/README.md) | Angular workspace: platform library, shell, 5 remotes |
| [database/](database/) | Schema and user creation script, development sample data |
| [deployment/configuration-templates/](deployment/configuration-templates/README.md) | One `*.example.yml` per service; secrets are never in the repository |
| [scripts/](scripts/) | Windows PowerShell scripts (build, configure, start, stop, verify, back up) and the Kafka topic script |
| [tools/e2e/](tools/e2e/README.md) | End-to-end API suites and the browser test |
| [docs/](docs/) | Business analysis, architecture, database design, decisions, deployment guide |

## Prerequisites

JDK 25, Node.js 22.22.3+ (or 24.15+), MySQL 8.4 LTS, Apache Kafka 4.4 (Linux VM recommended), and Apache Tomcat 11
if you host the web tree or the services in an external Tomcat. Maven is downloaded by the wrapper.

## Install and run on Windows

Full guide, including TLS, Windows services, Tomcat (Option B), backups and upgrades:
[docs/deployment/deployment-guide.md](docs/deployment/deployment-guide.md). The short path for a trial server:

```powershell
cd <repository>
powershell -ExecutionPolicy Bypass -File scripts\windows\init-local-db.ps1      # schemas and users (asks for passwords)
powershell -File scripts\windows\new-config.ps1                                  # C:\tre\config from the templates
powershell -File scripts\windows\create-signing-key.ps1                          # token-signing keystore
#   now edit C:\tre\config\*.yml and replace every <...> placeholder
powershell -ExecutionPolicy Bypass -File scripts\windows\build-all.ps1          # build, test, copy to C:\tre
powershell -File scripts\windows\start-all.ps1 -Profile dev                      # start everything, wait for health
powershell -File scripts\windows\verify.ps1                                      # check every component
```

Open `http://localhost:8080` and sign in as `admin` with the first-administrator password from
`identity-service.yml`; you must change it at once. Kafka must be running and named in
`C:\tre\config\application-common.yml` (create the topics with `scripts/linux/kafka-create-topics.sh`).

## Develop

```
cd backend  && ./mvnw -B verify            # Windows: mvnw.cmd -B verify
cd frontend && npm ci && npm test && npm run build:web && npm run serve:web
```

Live-reload frontend development and the per-module details are in the backend and frontend READMEs. End-to-end
tests: [tools/e2e/README.md](tools/e2e/README.md).

## Decisions, rules and open items

- [docs/decisions/decision-log.md](docs/decisions/decision-log.md): architecture and technology decisions (DEC-*).
- [docs/decisions/business-rules-and-assumptions.md](docs/decisions/business-rules-and-assumptions.md): business rules
  (BR-*) with their configurable defaults.
- Waiting for your CA: GST slab handling for inclusive prices (BR-TAX-09), place of supply (DEC-T58), GST on returns
  (DEC-T68), the tax invoice, receipt and delivery challan formats, and e-way bill thresholds. All are configurable
  and marked provisional; the system makes no statutory compliance claim until they are confirmed.

## Documentation index

| Document | What it covers |
|---|---|
| [01-business-analysis](docs/business-analysis/01-business-analysis.md), [02-workflow-diagrams](docs/business-analysis/02-workflow-diagrams.md) | Requirements, Indian defaults, risks, workflows and state machines |
| [architecture/01](docs/architecture/01-architecture-overview.md) to [08](docs/architecture/08-cross-cutting.md) | Services, events and sagas, frontend federation, security, deployment, folder structure, cross-cutting concerns |
| [database-design/01](docs/database-design/01-conventions.md) to [04](docs/database-design/04-migrations-and-verification.md) | Conventions, ER diagrams, worked examples, migrations and verification results |
| [deployment-guide](docs/deployment/deployment-guide.md) | Install, configure, run, verify, back up, upgrade |
| [version-verification](docs/decisions/version-verification.md) | Verified versions and sources |

Diagrams are Mermaid; they render on GitHub and GitLab, and in VS Code or IntelliJ with a Mermaid plugin.
