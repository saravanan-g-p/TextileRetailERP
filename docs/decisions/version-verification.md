# Version Verification (checked 28 Nov 2026)

Status: **verified by web lookup, not yet verified by an actual build.** Exact patch versions will be pinned and re-checked at scaffolding (Phase 4) by running the real builds. No version below is invented; where a source only gave a minor line, only the minor line is stated.

## Summary

| Requested | Status | Recommendation |
|---|---|---|
| Angular 22 | Available. Released early June 2026. | Use **Angular 22.x** (latest 22 patch at scaffolding). |
| Angular Module Federation | Webpack-based Module Federation does not fit Angular's default esbuild "application" builder. | Use **Native Federation** (`@angular-architects/native-federation` 22.x). Same host/remote model, browser-native (import maps), works with the esbuild builder. See DEC-T02. |
| Node.js | Angular 22 requires Node.js **22.12.0 or later**. | Node.js 22.12+ (or the current Node LTS if Angular 22's compatibility table lists it; confirm with `ng version` at scaffolding). |
| TypeScript | Angular 22 pins its own supported TypeScript range (reported as TypeScript 6.x). | Use exactly the range `ng new` generates for Angular 22. Strict mode on. |
| Java 25 | Supported. Spring Boot 4.1 "requires at least Java 17 and is compatible with versions up to and including Java 27". | Use **Java 25 (LTS)** for all services. |
| Spring Boot | 4.1.x is GA (4.1.0 on 10 Jun 2026; docs show 4.1.3). 4.2.0 is listed as the latest stable on spring.io docs, but its matching Spring Cloud train could not be confirmed as GA (RC1 on 23 Oct 2026). | Use **Spring Boot 4.1.x** now. Upgrade to 4.2.x only after Spring Cloud 2026.0.x is confirmed GA. See DEC-T01. |
| Spring Cloud | **2025.1.2 (Oakwood)** is GA and "introduces compatibility for Spring Boot 4.1.0". Includes Gateway 5.0.2, Netflix (Eureka) 5.0.2, OpenFeign 5.0.2. 2026.0 (Paddington) targets Boot 4.2. | Use **Spring Cloud 2025.1.x** with Boot 4.1.x. |
| Spring Framework | Boot 4.1 requires Spring Framework 7.0.x. | Managed by the Boot BOM. Do not override. |
| Spring Security / Authorization Server | Spring Authorization Server has moved into **Spring Security 7.0**. | identity-service uses the authorization server inside Spring Security 7 (managed by Boot BOM). |
| Maven | Boot 4.1 requires Maven 3.6.3 or later. | Maven **3.9.x** (or newer 3.x). Each service also ships a Maven Wrapper. |
| Tomcat | Boot 4.1 embeds Tomcat 11.0.x (Servlet 6.1) and deploys to any Servlet 6.1+ container. Tomcat 11 needs Java 17+. | External Tomcat **11.0.x** only. Tomcat 10.1 / 9 are **not compatible** with Boot 4 (wrong Servlet level). |
| MySQL | Separately installed MySQL server. | **MySQL 8.4 LTS**. Older Flyway versions failed on 8.4; the Flyway version managed by Boot 4.1 plus the `flyway-mysql` module is required. Re-verify at scaffolding. |
| Flyway vs Liquibase | Both supported by Boot 4.1. | **Flyway** (plain SQL migrations, simpler to review). |
| Kafka | Apache Kafka 4.x is KRaft-only (no ZooKeeper). Kafka's own documentation does not treat Windows as a well-supported production platform. | Kafka 4.x. Development on Windows is workable; **production broker on a Linux VM is strongly recommended**. See DEC-T07 and risk R-T03. |

## Sources

- Spring Boot 4.1 system requirements: https://docs.spring.io/spring-boot/4.1/system-requirements.html
- Spring Boot 4.1 release (InfoQ, 15 Jun 2026): https://www.infoq.com/news/2026/06/spring-boot-4-1/
- Spring Cloud 2025.1.1 Oakwood: https://spring.io/blog/2026/01/29/spring-cloud-2025-1-1-aka-oakwood-has-been-released/
- Spring Cloud 2025.1.2 Oakwood (Boot 4.1 compatibility): https://spring.io/blog/2026/06/11/spring-cloud-2025-1-2-aka-oakwood-has-been-released/
- Spring Cloud 2026.0 reference: https://docs.spring.io/spring-cloud-release/reference/2026.0/index.html
- Spring news roundup Oct 19 2026 (Paddington RC1): https://infoq.com/news/2026/10/spring-news-roundup-oct19-2026
- Spring Authorization Server moving to Spring Security 7: https://spring.io/blog/2025/09/11/spring-authorization-server-moving-to-spring-security-7-0
- Angular v22 support / Node requirement (Netlify, 3 Jun 2026): https://www.netlify.com/changelog/2026-06-01-support-for-angular-v22/
- Angular version history: https://www.herodevs.com/blog-posts/angular-version-history-every-release-date-support-window-and-end-of-life-date-from-angularjs-to-angular-22
- Native Federation 22.0.3 README: https://cdn.jsdelivr.net/npm/@angular-architects/native-federation@22.0.3/README.md
- Tomcat 11 download / requirements: https://tomcat.apache.org/download-11.cgi , https://tomcat.apache.org/whichversion
- Kafka 4.1 release: https://kafka.apache.org/blog/2025/09/04/apache-kafka-4.1.0-release-announcement/
- Flyway and MySQL 8.4 issue history: https://github.com/flyway/flyway/issues/3885

## Still to verify at scaffolding (Phase 4)

1. Exact Angular 22 patch, TypeScript and Node versions, via `ng new` + `ng version`.
2. Native Federation 22.x: the v22 README says it is migrating to a "v4" rework. Confirm the stable API and builder name before generating the shell.
3. Exact Spring Boot 4.1.x patch and Spring Cloud 2025.1.x patch, via a real `mvnw verify`.
4. springdoc-openapi version compatible with Boot 4.1 (springdoc 3.x line is the Boot 4 line; confirm exact version).
5. Testcontainers MySQL/Kafka modules on Windows: these need a container runtime. Since Docker is not required, integration tests will default to a **local MySQL test schema** and an **embedded Kafka** (spring-kafka-test), with Testcontainers as an optional profile. See DEC-T10.
6. Rate limiting library for Spring Cloud Gateway Server WebMVC (Bucket4j-based filter) and its exact version.
