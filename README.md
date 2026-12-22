# TableTap

QR ordering for restaurants. A diner scans the QR code on their table, verifies their email with a one-time code, and orders from their phone. Orders show up live on the kitchen screen, waiters get live updates and "call waiter" alerts, and the bill is split per person at the end. Payment happens at the counter.

It is a multi-tenant platform: every restaurant's data is isolated from every other restaurant's.

The project brief is in [CLAUDE.md](CLAUDE.md), and the phase log in [docs/PHASES.md](docs/PHASES.md).

**Status:** Phase 0 (skeleton) is complete. There are no business features yet.

## Versions

Verified compatible on 2026-12-22. Libraries managed by the Spring Boot BOM use the version Boot 4.2.1 selects, which keeps them compatible with each other. The remaining versions are pinned in the root `pom.xml`.

### In use now

| Item | Version | Notes |
|---|---|---|
| Java | 21 (LTS) | Built and tested locally with OpenJDK 21.0.13; Temurin 21 in CI |
| Maven | 3.10.3 | Via the Maven wrapper 3.3.4 (`./mvnw`), with a SHA-256-pinned distribution |
| Spring Boot | 4.2.1 | |
| Spring Framework | 7.1.1 | Boot BOM |
| Spring Security | 7.2.1 | Boot BOM |
| Spring Data | 2026.1.1 | Boot BOM |
| Hibernate ORM | 7.4.18.Final | Boot BOM |
| Hibernate Validator | 9.1.6.Final | Boot BOM |
| Jackson | 3.1.9 | Boot BOM (Jackson 3, package `tools.jackson`) |
| Tomcat (embedded) | 11.0.30 | Boot BOM |
| HikariCP | 7.1.0 | Boot BOM |
| Flyway | 12.11.0 | Boot BOM; run once per module schema |
| PostgreSQL JDBC | 42.7.15 | Boot BOM |
| PostgreSQL server | 18 | Tests use 18.7 (embedded) and `postgres:18-alpine` (CI) |
| Caffeine | 3.3.1 | Boot BOM |
| springdoc-openapi | 3.3.0 | Built against Boot 4.2.0 |
| JUnit | 6.1.3 | Boot BOM |
| Mockito | 5.24.0 | Boot BOM |
| AssertJ | 3.27.7 | Boot BOM |
| Awaitility | 4.3.0 | Boot BOM |
| Zonky embedded-postgres | 2.2.3 | PostgreSQL binaries 18.7.0 |
| Testcontainers | 2.0.5 | Boot BOM |
| ArchUnit | 1.5.1 | |
| GitHub Actions | checkout v7, setup-java v6, upload-artifact v7 | |

### Chosen now, added in a later phase

| Item | Version | Phase |
|---|---|---|
| Bucket4j | 8.23.0 | 1 |
| ZXing | 3.6.0 | 2 |
| Spring Cloud (Gateway) | 2026.0.1 | 6 (built against Boot 4.2.1) |
| Spring AMQP | 4.2.1 | 6 (Boot BOM) |
| Lettuce (Redis) | 7.8.0 | 6 (Boot BOM) |
| Resilience4j | 2.4.0 | 6 (`resilience4j-spring-boot4`) |
| Micrometer / Micrometer Tracing | 1.18.1 / 1.8.1 | 8 (Boot BOM) |
| OpenTelemetry | 1.68.0 | 8 (Boot BOM) |
| Node | 24 | 7 (the exact version is pinned in `.nvmrc` when the frontend is created) |

Each version is checked again when its phase begins.

## Project layout

```
common/                 Shared, no business logic: event envelope, ports (EventPublisher, CacheStore,
                        RealtimeBroadcaster), tenant types, error format, security baseline,
                        per-module Flyway migrations
modules/identity        Staff accounts, roles, diner OTP, JWT          (Phase 1)
modules/catalog         Restaurants, tables, QR tokens, menu, stock    (Phase 2)
modules/ordering        Sessions, orders, state machine, bills         (Phases 3 and 5)
modules/realtime        WebSocket push to screens                      (Phase 4)
modules/notification    Email sending                                  (Phase 1)
platform/inmemory       Combined-mode implementations of the ports
apps/combined           The combined-mode Spring Boot app (all modules, one process)
test-support            Embedded PostgreSQL for tests (no Docker)
architecture-tests      Fails the build when module boundaries are broken
```

Each business module exposes only its `api` package to the other modules, and its tables live only in a database schema named after it. Microservices mode (one app per module, RabbitMQ, Redis and a gateway) arrives in Phase 6.

## Build and test

Requires Java 21. Docker is not needed.

```bash
./mvnw verify
```

This runs every unit, integration and architecture test. The integration tests start the whole app over real HTTP against an embedded PostgreSQL server: real Postgres binaries, run as a child process.

Tests tagged `containers` need Docker (Testcontainers), so `./mvnw verify` skips them. GitHub Actions runs everything:

```bash
./mvnw verify -Pcontainers   # only if Docker is available
```

## Run locally (combined mode)

Combined mode needs only PostgreSQL: either a Neon development branch, or PostgreSQL 18 installed in WSL.

```bash
cp .env.example .env              # then fill in the values
set -a; . ./.env; set +a
./mvnw -DskipTests package
java -jar apps/combined/target/tabletap.jar
```

The app does not start unless a run-mode profile is active, and it says so in the error message.

| Environment variable | Required | Meaning |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | yes | `combined,local` for development; `combined,prod` when hosted |
| `DB_URL` | yes | JDBC URL, e.g. `jdbc:postgresql://localhost:5432/tabletap` |
| `DB_USERNAME`, `DB_PASSWORD` | yes | Database credentials |
| `FRONTEND_ORIGIN` | in `prod` | Origin allowed by CORS. Defaults to `http://localhost:5173` in `local` |
| `PORT` | no | HTTP port, default 8080 |
| `DB_POOL_SIZE` | no | Connection pool size, default 10 |

Available so far:

- `GET /actuator/health/liveness` and `GET /actuator/health/readiness`
- `GET /v3/api-docs/{module}` and `/swagger-ui.html`: OpenAPI documents, one per module. Enabled in the `local` profile only.
- Every other path returns `401` in the standard error format until authentication arrives in Phase 1:

```json
{ "error": "UNAUTHENTICATED", "message": "Authentication is required", "traceId": "4bf92f3577b34da6a3ce929d0e0e4736" }
```
