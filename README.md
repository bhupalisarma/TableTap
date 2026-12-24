# TableTap

QR ordering for restaurants. A diner scans the QR code on their table, verifies their email with a one-time code, and orders from their phone. Orders show up live on the kitchen screen, waiters get live updates and "call waiter" alerts, and the bill is split per person at the end. Payment happens at the counter.

It is a multi-tenant platform: every restaurant's data is isolated from every other restaurant's.

The project brief is in [CLAUDE.md](CLAUDE.md), and the phase log in [docs/PHASES.md](docs/PHASES.md).

**Status:** Phases 0–6 are complete and approved: identity, catalog, ordering, realtime updates and billing, in combined mode and in microservices mode. Phases 6.5 (CSV menu import and demo data), 6.6 (staff reactivation), 6.7 (four backend changes from the design review) and 6.8 (five backend changes the frontend needs) are approved, and Phase 7 (the frontend) is built and waiting for review. Observability and deployment come in later phases (see `docs/PHASES.md`).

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
| PostgreSQL server | 18 | Tests use 18.7 (embedded) and `postgres:18-alpine` (CI); 18.7 in WSL from the PostgreSQL apt repository |
| RabbitMQ server | 4.1 in CI; 3.9.27 in WSL | CI: `rabbitmq:4.1-alpine` (Testcontainers). WSL: Ubuntu 22.04 package, installed by `scripts/install-deps.sh` |
| Redis server | 8 in CI; 6.0.16 in WSL | CI: `redis:8-alpine`. WSL: Ubuntu 22.04 package |
| Caffeine | 3.3.1 | Boot BOM |
| springdoc-openapi | 3.3.0 | Built against Boot 4.2.0 |
| JUnit | 6.1.3 | Boot BOM |
| Mockito | 5.24.0 | Boot BOM |
| AssertJ | 3.27.7 | Boot BOM |
| Awaitility | 4.3.0 | Boot BOM |
| Zonky embedded-postgres | 2.2.3 | PostgreSQL binaries 18.7.0 |
| Testcontainers | 2.0.5 | Boot BOM |
| ArchUnit | 1.5.1 | |
| Bucket4j | 8.23.0 | Rate limiting: `bucket4j_jdk17-core` (combined), `bucket4j_jdk17-lettuce` (microservices) |
| Spring Cloud | 2026.0.1 | Built on Boot 4.2.1; Spring Cloud Gateway 5.1.1 (`spring-cloud-starter-gateway-server-webflux`) |
| Spring AMQP (Spring Rabbit) | 4.2.1 | Boot BOM via `spring-boot-starter-rabbitmq`; RabbitMQ Java client 5.37.1 |
| Spring Data Redis / Lettuce | 4.2.1 / 7.8.0 | Boot BOM |
| Resilience4j | 2.4.0 | Core modules (`circuitbreaker`, `retry`, `micrometer`) via `resilience4j-bom`, configured in code (DR-022) |
| Nimbus JOSE + JWT | 10.9.1 | Brought in by Spring Security's OAuth2 resource server |
| ZXing | 3.6.0 | QR codes (`core` only; PNG output uses the JDK) |
| GitHub Actions | checkout v7, setup-java v6, upload-artifact v7 | |
| Node | 24.24.0 | Major version pinned in `.nvmrc`; npm `engines` allows 24.x |
| React / React DOM | 19.3.1 | Frontend (`frontend/`, DR-042) |
| react-router | 8.5.5 | |
| TanStack Query | 5.108.9 | `@tanstack/react-query` |
| @stomp/stompjs | 7.5.0 | |
| Vite / @vitejs/plugin-react | 8.4.5 / 6.4.0 | |
| TypeScript | 7.1.2 | |
| Vitest | 5.1.2 | |
| Playwright | 1.66.1 | `@playwright/test`, Chromium only |
| Micrometer / Micrometer Tracing | 1.18.1 / 1.8.1 | Boot BOM: `micrometer-registry-prometheus`; tracing through `spring-boot-starter-opentelemetry` (OpenTelemetry bridge) |
| OpenTelemetry | 1.68.0 | Boot BOM; OTLP exporter over HTTP |
| Jaeger | 2.23.0 | Local tool, not a dependency: official release, checksum verified, installed under `~/.local` by `scripts/install-observability-tools.sh` (no root) |
| k6 | 2.4.0 | Local tool, installed the same way |

## Project layout

```
common/                 Shared, no business logic: event envelope, ports (EventPublisher, CacheStore,
                        RateLimiter, RealtimeBroadcaster), tenant types, error format, security
                        baseline (including the internal-API chain), per-module Flyway migrations
modules/identity        Staff accounts, roles, diner OTP, JWT          (Phase 1)
modules/catalog-api     Catalog's contract for other modules: interfaces and HTTP shapes  (Phase 6)
modules/catalog         Restaurants, tables, QR tokens, menu, stock    (Phase 2)
modules/catalog-client  Catalog's API over HTTP, with Resilience4j (microservices mode)   (Phase 6)
modules/ordering        Sessions, orders, state machine, bills         (Phases 3 and 5)
modules/realtime        WebSocket push to screens                      (Phase 4)
modules/notification    Email sending                                  (Phase 1)
platform/inmemory       Combined-mode implementations of the ports
platform/microservices  Microservices-mode implementations: RabbitMQ events, Redis cache, rate
                        limits and live-update fan-out, JWKS token verification   (Phase 6)
apps/combined           The combined-mode Spring Boot app (all modules, one process)
apps/*-service          Microservices mode: one app per module, each with its own database (Phase 6)
apps/gateway            Microservices mode: Spring Cloud Gateway, the one public entry point (Phase 6)
e2e                     The main flow through the gateway against a running stack (Phase 6)
test-support            Embedded PostgreSQL for tests (no Docker)
architecture-tests      Fails the build when module boundaries are broken
scripts/                Microservices mode in WSL: install-deps, start, stop
docker/, docker-compose.microservices.yml   Optional: microservices mode in Docker
```

Each business module exposes only its `api` package to the other modules, and its tables live only in a database schema named after it. The same module code runs in both modes; only configuration (Spring profiles) picks the implementations.

## Build and test

Requires Java 21. Docker is not needed.

```bash
./mvnw verify
```

This runs every unit, integration and architecture test. The integration tests start the whole app over real HTTP against an embedded PostgreSQL server: real Postgres binaries, run as a child process.

Two groups of tests are skipped by `./mvnw verify`:

| Tag | Needs | Run with |
|---|---|---|
| `containers` | Docker (Testcontainers: PostgreSQL, RabbitMQ, Redis). GitHub Actions runs them on every push | `./mvnw verify -Pcontainers` |
| `microservices-e2e` | The microservices stack running (see below) | `./mvnw -Pmicroservices-e2e -pl e2e -am verify` |

The RabbitMQ and Redis tests in `platform/microservices` can also run without Docker, against RabbitMQ and Redis installed in WSL:

```bash
TABLETAP_TEST_RABBITMQ_URI="amqp://<user>:<password>@localhost:5672/<vhost>" TABLETAP_TEST_REDIS_URI=redis://localhost:6379 \
  ./mvnw -pl platform/microservices -am verify -Dtests.excludedGroups= -Dtests.groups=containers -Dsurefire.failIfNoSpecifiedTests=false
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
| `SPRING_PROFILES_ACTIVE` | yes | `combined,local` for development; `combined,prod` when hosted. `prod` cannot be combined with `local` or `test` |
| `DB_URL` | yes | JDBC URL, e.g. `jdbc:postgresql://localhost:5432/tabletap` |
| `DB_USERNAME`, `DB_PASSWORD` | yes | Database credentials |
| `JWT_PRIVATE_KEY` | in `prod` | RSA key of at least 2048 bits, PKCS#8 PEM (`openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048`). Literal `\n` is accepted for single-line values. In `local`, a throwaway key is generated when unset |
| `OTP_HMAC_SECRET` | in `prod` | At least 32 characters; keys the hashes of diner sign-in codes. Generated in `local` when unset |
| `JWT_ISSUER` | no | `iss` claim, default `tabletap` |
| `FRONTEND_ORIGIN` | in `prod` | Origin allowed by CORS and for the WebSocket handshake; exact `https://` origin in `prod`. Defaults to `http://localhost:5173` in `local` |
| `FRONTEND_BASE_URL` | in `prod` | Web app URL, used in invitation links and table QR codes (`<url>/t/<token>`). Must be http(s). Defaults to `http://localhost:5173` in `local` |
| `EMAIL_FROM` | in `prod` | Sender address |
| `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD` | in `prod` | SMTP server of the email provider |
| `EMAIL_SENDER` | no | `local` only: `console` (default) prints emails, including sign-in codes, to the log. Refused outside `local`/`test` |
| `PORT` | no | HTTP port, default 8080 |
| `SERVER_ADDRESS` | no | Address to listen on (Spring's `server.address`). Unset means all interfaces; use `127.0.0.1` on a development machine |
| `DB_POOL_SIZE` | no | Connection pool size, default 10 |
| `METRICS_TOKEN` | no | Token for `/actuator/prometheus` (`Authorization: Bearer <token>`), at least 32 characters. Unset: nothing can read the metrics |
| `TRACING_EXPORT_ENABLED` | no | `true` sends traces over OTLP; default `false` (trace IDs are still in logs and responses) |
| `OTEL_EXPORTER_OTLP_TRACES_ENDPOINT` | no | Where traces go, default `http://localhost:4318/v1/traces` (Jaeger) |
| `TRACING_SAMPLING_PROBABILITY` | no | Share of traces kept, default `1.0` |
| `TABLETAP_PROCESSEDEVENTS_RETENTION` | no | How long consumers remember handled event IDs to ignore duplicates, default `7d`, at least `1d` (DR-049) |

## Deploying (combined mode)

The combined app runs on Render (Docker, built by Render from the root `Dockerfile`), with PostgreSQL on Neon and the frontend on Vercel. [docs/DEPLOY.md](docs/DEPLOY.md) has every environment variable, the order of the steps, what to check after each, and the free-tier limits to decide on first. With `SPRING_PROFILES_ACTIVE=combined,prod` the app refuses to start if a required variable is missing or unsafe. `GET /keepalive` answers `ok` for a cron ping (DR-054). While idle, the app leaves the database alone so Neon can scale to zero (DR-055). Visitors' addresses can be taken from Vercel's forwarded header once a shared secret is set, which is off until then (DR-056). Nothing has been deployed yet.

## Run locally (microservices mode)

Each module runs as its own Spring Boot service with its own PostgreSQL database. Events go through RabbitMQ; cache, rate limits and live-update fan-out use Redis; Spring Cloud Gateway is the one entry point. Everything is installed natively in WSL (Ubuntu); Docker is not needed.

| Service | Port | Database | Calls |
|---|---|---|---|
| gateway | 8080 | none | routes `/api/v1/**`, `/ws`, `/.well-known/jwks.json` |
| identity-service | 8081 | `tabletap_identity` | catalog (table lookups) |
| catalog-service | 8082 | `tabletap_catalog` | none |
| ordering-service | 8083 | `tabletap_ordering` | catalog (a table on joining, stock) |
| realtime-service | 8084 | `tabletap_realtime` | none |
| notification-service | 8085 | `tabletap_notification` | none |

Only the gateway is meant to be reachable by clients. The services trust `X-Forwarded-For` from local addresses (the gateway) for per-IP limits, and serve `/internal/**` to each other with a shared token.

**One-time setup** (PostgreSQL 18 from the PostgreSQL apt repository; RabbitMQ and Redis from Ubuntu's):

```bash
cp .env.microservices.example .env.microservices   # fill in every change-me
sudo bash scripts/install-deps.sh                   # packages, database role and databases, RabbitMQ user
```

**Optional, for traces and load tests** (no root; downloads the official releases and checks their checksums):

```bash
bash scripts/install-observability-tools.sh   # Jaeger and k6 into ~/.local/opt/tabletap, linked from ~/.local/bin
```

**Start and stop:**

```bash
scripts/start-microservices.sh     # builds once, starts Jaeger (if installed) and all six services in the background
scripts/stop-microservices.sh      # graceful stop, Jaeger included (PostgreSQL, RabbitMQ and Redis keep running)
```

Every service and Jaeger listen on 127.0.0.1 only (`SERVER_ADDRESS`, `scripts/observability/jaeger-local.yaml`). Traces: http://localhost:16686 (Jaeger keeps them in memory until it stops).

Logs are in `logs/<service>.log`. In the `local` profile, emails (including diner sign-in codes) are printed to `logs/notification-service.log`. The start script checks that PostgreSQL, RabbitMQ and Redis are running and prints the command to start any that is not. Each consumer has a queue `tabletap.<consumer>` and a dead-letter queue `tabletap.<consumer>.dlq`; list them with `sudo rabbitmqctl list_queues -p <vhost> name messages consumers`. The management plugin is enabled (http://localhost:15672), but the application's RabbitMQ user is deliberately not given UI access; to use the UI, create a separate user with the `management` tag.

**End-to-end check** (with the stack running): `./mvnw -Pmicroservices-e2e -pl e2e -am verify`

| Environment variable (`.env.microservices`) | Meaning |
|---|---|
| `DB_USERNAME`, `DB_PASSWORD`, `DB_HOST`, `DB_PORT` | One PostgreSQL role for the five service databases |
| `RABBITMQ_USERNAME`, `RABBITMQ_PASSWORD`, `RABBITMQ_VHOST`, `RABBITMQ_HOST`, `RABBITMQ_PORT` | RabbitMQ user and virtual host (created by `install-deps.sh`) |
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD` | Redis |
| `INTERNAL_API_TOKEN` | Shared token for service-to-service calls, at least 32 characters (`openssl rand -base64 48`) |
| `JWT_PRIVATE_KEY`, `OTP_HMAC_SECRET` | As in combined mode; generated per start in `local` (tokens then stop working when identity-service restarts) |
| `FRONTEND_ORIGIN`, `FRONTEND_BASE_URL`, `EMAIL_SENDER`, `EMAIL_FROM` | As in combined mode |
| `SERVICE_JAVA_OPTS` | JVM options per service (six run at once) |
| `METRICS_TOKEN`, `TRACING_EXPORT_ENABLED`, `OTEL_EXPORTER_OTLP_TRACES_ENDPOINT`, `TRACING_SAMPLING_PROBABILITY` | Observability, as in combined mode. Tracing export is on by default here (`TRACING_EXPORT_ENABLED=true`) |
| `SERVER_ADDRESS` | Address the services listen on, default `127.0.0.1` |
| `<SERVICE>_DB_URL`, `<SERVICE>_SERVICE_PORT`, `CATALOG_SERVICE_URL`, `IDENTITY_JWKS_URL`, `*_SERVICE_URL` (gateway) | Optional overrides; the defaults match the table above |

**Optional, with Docker:** `docker compose -f docker-compose.microservices.yml --env-file .env.microservices up --build` runs the same stack in containers (gateway on http://localhost:8080). It is not needed for anything above, and is checked in CI only with `docker compose config`.

## Observability

- **Logs:** one JSON object per line (Elastic Common Schema), with the request's trace ID.
- **Traces:** W3C trace context through the gateway and the services, and on into the handlers of the events a request causes (DR-050), so one order placement is one trace. The trace ID is returned in `X-Trace-Id` and in every error's `traceId`. Traces are exported to Jaeger in microservices mode.
- **Metrics:** Prometheus text format at `/actuator/prometheus` on every service, with `Authorization: Bearer $METRICS_TOKEN`. No Prometheus or Grafana is part of the project; how to scrape and graph them is in `docs/DESIGN.md`, section 8.

## Load tests (k6)

Against a local combined app only. `load/prepare.sh` refuses any host but localhost.

```bash
load/prepare.sh                     # new restaurant, dishes, tables and 8 signed-in diners -> logs/k6-fixture.json
k6 run --address 127.0.0.1:6565 load/tabletap.js       # MENU_RATE, ORDER_RATE, DURATION as -e options
```

The thresholds in the script are targets. Measured results, with the machine they were measured on, are in `docs/DESIGN.md`, section 9.

## Demo data (local only)

`scripts/demo-data.sh` creates a demo restaurant, **Café Aroma**, with the sample menu in `scripts/demo/cafe-aroma-menu.csv` (17 dishes in 5 sections) and 8 tables, using the public API like an owner would. Run it while the combined app or the microservices stack is running:

```bash
scripts/demo-data.sh                                   # http://localhost:8080 by default
TABLETAP_URL=http://localhost:8080 scripts/demo-data.sh
```

- It prints each table's QR link and the owner's email, `owner@cafe-aroma.test`. The owner's password is generated on the first run and kept in `logs/demo-owner-password` (not committed), or set `DEMO_OWNER_PASSWORD`. The file is created readable only by you on a Linux filesystem; under `/mnt/c` (a Windows drive) Linux file modes are not enforced, so keep the project in the WSL filesystem if that matters.
- It refuses any URL whose host is not `localhost`, `127.0.0.1` or `::1`, so it cannot load demo data into a hosted deployment. It is not part of the application or its Docker image.
- Running it again is safe: it signs in instead of signing up, the menu import changes nothing, and existing tables are kept.
- Needs `curl` and `python3` (both are in Ubuntu by default).

## Frontend

The web app is in `frontend/`: React, TypeScript and Vite (DR-042). One app serves the diner screens (`/t/<table token>`), the kitchen display (`/kitchen`), the waiter screens (`/waiter`) and the owner dashboard (`/owner`); staff sign in at `/login`, and new owners sign up at `/signup`.

```bash
nvm use                           # Node 24, from .nvmrc
cd frontend && npm ci
npm run dev                       # http://localhost:5173; /api and /ws go to the combined app on :8080
npm test                          # Vitest unit tests
npm run build                     # type-check and production build into frontend/dist
```

`TABLETAP_BACKEND` points the dev server at another backend (default `http://localhost:8080`).

**Deployed (Vercel).** The app always calls the API on its own origin. Vercel forwards `/api/*` to Render (`frontend/vercel.json`), which keeps the refresh-token cookie first-party. The WebSocket goes to Render directly, at `VITE_WS_URL`. `npm run build:vercel` checks those two agree before building (DR-052). See [docs/DEPLOY.md](docs/DEPLOY.md).

**End-to-end flows (Playwright).** They run against the combined app with the Café Aroma demo data and the dev server, and read diner codes and invite links from the app's log, as a person would from their email. There is no test-only route in the app.

```bash
java -jar apps/combined/target/tabletap.jar > logs/combined.log 2>&1 &   # combined,local; emails go to the log
scripts/demo-data.sh
cd frontend && npx playwright install chromium   # once
npm run dev &
npm run e2e
```

| Environment variable | Default | Meaning |
|---|---|---|
| `TABLETAP_E2E_URL` | `http://localhost:5173` | The web app |
| `TABLETAP_E2E_APP_LOG` | `../logs/combined.log` | The app's log, where the local profile prints emails |
| `TABLETAP_E2E_OWNER_PASSWORD_FILE` | `../logs/demo-owner-password` | The demo owner's password (or set `DEMO_OWNER_PASSWORD`) |

Each run adds a table, a kitchen and a waiter account to Café Aroma, and signs up one new restaurant, all with names unique to the run.

## API so far

The full reference is the OpenAPI document per module, at `/v3/api-docs/{module}` and `/swagger-ui.html` (`local` profile only). Errors always look like this:

```json
{ "error": "INVALID_CREDENTIALS", "message": "Email or password is incorrect", "traceId": "4bf92f3577b34da6a3ce929d0e0e4736" }
```

A few errors add a machine-readable `details` field; it is omitted otherwise: `409 SPLIT_CHANGED` (the current bill split), `409 INSUFFICIENT_STOCK` and `409 ITEMS_UNAVAILABLE` (`itemIds`), and `410 INVITATION_EXPIRED` and `409 EMAIL_TAKEN` on an invitation (`restaurantName`, the inviting restaurant's).

| Endpoint | Who | Purpose |
|---|---|---|
| `POST /api/v1/auth/signup` | public | Owner sign-up; creates the restaurant's tenant ID |
| `POST /api/v1/auth/login` | public | Email and password; returns an access token (15 min) and sets the refresh token as an HttpOnly cookie, `tabletap_refresh`, Path `/api/v1/auth` (DR-051). Sign-up and invitation accept do the same |
| `POST /api/v1/auth/refresh` | public, cookie + `X-Requested-With` | Rotates the refresh-token cookie and returns a new access token; reusing an old one revokes the whole login |
| `POST /api/v1/auth/logout` | public, cookie + `X-Requested-With` | Revokes the refresh token and clears the cookie |
| `POST /api/v1/auth/invitations/preview`, `/accept` | public (token) | Staff invitation link. The preview gives the email, role, expiry and the inviting restaurant's `restaurantName`; `410 INVITATION_EXPIRED` and `409 EMAIL_TAKEN` carry it in `details` too |
| `GET /api/v1/staff/me` | staff | Own profile |
| `GET /api/v1/staff` | owner | Staff list (paginated), active and deactivated members, each with an `active` flag |
| `POST /api/v1/staff/{id}/deactivate`, `POST /api/v1/staff/{id}/reactivate` | owner | Deactivate (signs them out), or reactivate: same account, role and password; they sign in again. `409 STAFF_ALREADY_ACTIVE` if already active. Inviting a deactivated member's email is refused with `409 STAFF_DEACTIVATED` |
| `POST`, `GET /api/v1/staff/invitations`, `DELETE /api/v1/staff/invitations/{id}` | owner | Invite KITCHEN or WAITER, list, revoke |
| `POST /api/v1/diner/otp`, `/verify` | public | Diner email code for a table; returns a diner token (3 h) |
| `GET /api/v1/restaurant` | staff | The caller's restaurant. Answers `409 RESTAURANT_NOT_READY` for a moment after sign-up; retry |
| `PUT /api/v1/restaurant` | owner | Rename |
| `POST /api/v1/tables`, `PUT`, `DELETE /api/v1/tables/{id}` | owner | Add, relabel, remove tables. A table with an open session cannot be removed: `409 TABLE_HAS_OPEN_SESSION` (settle the bill, or close the session, first) |
| `GET /api/v1/tables`, `/{id}` | staff | Tables (paginated); QR tokens are shown to owners only |
| `POST /api/v1/tables/{id}/rotate-token` | owner | New QR token; old printed codes stop working, and diners who signed in with them lose access, including their live connection. Allowed with an open session |
| `GET /api/v1/tables/{id}/qr.png?size=512` | owner | Printable QR code (128–1024 px) |
| `GET /api/v1/public/tables/{token}` | public | Restaurant name and table label for the QR landing page (rate-limited per IP) |
| `GET /api/v1/menu` | staff, diner | The menu as diners see it, cached; items marked orderable or not, no stock counts |
| `POST`, `GET /api/v1/menu/categories`, `PUT`, `DELETE /api/v1/menu/categories/{id}` | owner | Menu sections (only empty ones can be removed) |
| `POST`, `GET /api/v1/menu/items`, `GET`, `PUT`, `DELETE /api/v1/menu/items/{id}` | owner | Items (price in paise), with stock. On `PUT`, `veg` true or false sets the dish type, absent or null leaves it, and `"clearVeg": true` sets it back to not stated (not together with `veg`) |
| `PUT /api/v1/menu/items/{id}/availability` | owner, kitchen | Switch an item on or off (the only menu change the kitchen can make) |
| `PUT`, `DELETE /api/v1/menu/items/{id}/stock`, `POST /api/v1/menu/items/{id}/stock/adjust` | owner | Set the stock, stop tracking it, or add/remove portions relative to the current level |
| `POST /api/v1/menu/import/preview` | owner | Check a CSV menu file (the request body): every error with its row number, and what importing would create or update. `rows` lists every data row in file order with its values, its `action` (`CREATE`, `UPDATE`, `UNCHANGED`, or null if it has errors) and its own errors. Saves nothing |
| `POST /api/v1/menu/import` | owner | Import a CSV menu file: all of it in one transaction, or nothing (see "Menu import" below) |
| `POST /api/v1/diner/session` | diner | Join the table's open session (opens one if needed); repeatable |
| `GET /api/v1/diner/session` | diner | The diner's session and all of its orders |
| `POST /api/v1/diner/orders` | diner | Place the cart. Requires `Idempotency-Key` (8–100 of `A-Z a-z 0-9 - _`); a retry returns the original order, or the same error. `409 INSUFFICIENT_STOCK` and `409 ITEMS_UNAVAILABLE` name the items in `details.itemIds` |
| `POST /api/v1/diner/orders/{id}/cancel` | diner | Cancel your own order before preparation starts |
| `GET /api/v1/orders?status=…&sessionId=…&from=…&to=…`, `GET /api/v1/orders/{id}` | staff | Orders (oldest first, paginated), optionally placed in a time range (ISO-8601 instants; `from` inclusive, `to` exclusive); detail with status history. Every order has a `number`: 1, 2, 3… per restaurant, in placement order |
| `GET /api/v1/orders/counts?from=…&to=…` | staff | How many orders of each status were placed in the range: `{from, to, total, byStatus}`, every status listed |
| `POST /api/v1/orders/{id}/status` | staff | Next state: kitchen ACCEPTED/PREPARING/READY/REJECTED, waiter SERVED/CANCELLED, owner any |
| `GET /api/v1/table-sessions?status=…`, `/{id}` | staff | Table sessions with their orders |
| `POST /api/v1/table-sessions/{id}/close` | waiter, owner | Close a session with nothing to pay for |

| `POST /api/v1/diner/waiter-calls` | diner | Call a waiter (optional `note`); while a call is open it is returned (200) instead of alerting again; rate-limited per table |
| `GET /api/v1/diner/waiter-calls/open` | diner | The table's open call (204 if none) |
| `GET /api/v1/waiter-calls?status=OPEN`, `POST /api/v1/waiter-calls/{id}/acknowledge` | waiter, owner | See and acknowledge calls |

| `GET /api/v1/diner/bill` | diner | The table's bill: lines, total, orders in progress, split and shares (your share has `me: true`) |
| `POST /api/v1/diner/bill/request` | diner | Ask for the bill (the waiters are alerted once) |
| `PUT /api/v1/diner/bill/split` | diner | `{"mode":"NONE","version":0}`, `{"mode":"EQUAL","ways":3,"version":0}` or `{"mode":"BY_ITEMS","version":0,"sharedBy":[{"orderItemId":12,"dinerIds":["…","…"]}]}`. `version` is the bill's `splitVersion` as last seen; if someone changed the split meanwhile: `409 SPLIT_CHANGED` with the current split in `details`. A change is pushed to the table topic as `BILL_SPLIT_CHANGED` |
| `GET /api/v1/bills?status=OPEN&requested=true` | waiter, owner | Bills, oldest first |
| `GET /api/v1/table-sessions/{id}/bill`, `PUT …/bill/split` | waiter, owner | See a table's bill; set its split |
| `POST /api/v1/table-sessions/{id}/bill/paid` | waiter, owner | Record payment at the counter (no payment integration). Orders still with the kitchen block it; READY orders too, unless the body is `{"serveReadyOrders": true}`, which marks them served in the same action. Closes the session; safe to repeat |

Diner ordering calls answer `403 TABLE_ACCESS_REVOKED` once the table's QR code has been rotated (or the table removed), and `409 TABLE_SESSION_CLOSED` once the diner's session has closed; in both cases the diner scans the table's code and signs in again.
| `GET /.well-known/jwks.json` | public | Public keys for verifying access tokens |
| `GET /actuator/health/liveness`, `/readiness` | public | Health probes |

Send access tokens as `Authorization: Bearer <token>`. The restaurant (tenant) always comes from the token, never from the request.

### Menu import (CSV)

Owners can load a whole menu from a spreadsheet saved as CSV (UTF-8). Send the file as the request body (`Content-Type: text/csv`), first to `/preview`, then to `/import`. `scripts/demo/cafe-aroma-menu.csv` is an example.

| Column | Required | Format |
|---|---|---|
| `section` | yes | Menu section; created if the menu does not have it (matched ignoring case) |
| `name` | yes | Dish name, one line, at most 80 characters. Unique across the whole menu |
| `description` | column yes, value no | At most 500 characters; may span lines (quote it) |
| `price` | yes | Rupees, at most two decimals, e.g. `250` or `249.50`; no ₹ sign or thousands separators. Stored in paise. ₹0.01 to ₹1,00,000 |
| `veg` | yes | `yes` or `no` |
| `available` | yes | `yes` or `no` |
| `stock` | no | Whole number of portions, or empty for "not tracked". Without this column, existing dishes keep their stock |

- The header row is required; columns may be in any order. Quote fields that contain commas, quotes (doubled) or line breaks. Blank lines are skipped.
- Every row is checked before anything is saved. The preview lists every error as `{row, column, code, message}`, where `row` is the spreadsheet row (1 is the header; 0 means the whole file). While any error remains, `/import` answers `400 MENU_IMPORT_INVALID` with the same list in `details.errors`, and saves nothing.
- Dishes are matched to the menu by section and name, ignoring case: a match is updated, anything else is created. Importing the same file again changes nothing. Dishes not in the file are left alone. A dish name already used in a different section is an error, because names are unique across the menu.
- Limits (chosen defaults, not measurements): 256 KiB and 500 rows per file, and 30 previews or imports per restaurant per hour (`tabletap.catalog.menu-import.*`).

## Live updates (WebSocket)

Connect with STOMP over WebSocket to `/ws` and send the access token as a header of the CONNECT frame:

```js
const client = new Client({ brokerURL: "wss://<api>/ws", connectHeaders: { Authorization: `Bearer ${accessToken}` } });
```

| Topic | Who may subscribe | Messages |
|---|---|---|
| `/topic/restaurants/{restaurantId}/kitchen` | kitchen, owner | `ORDER_PLACED`, `ORDER_STATUS_CHANGED` |
| `/topic/restaurants/{restaurantId}/waiters` | waiter, owner | the above, plus `WAITER_CALLED`, `WAITER_CALL_ACKNOWLEDGED`, `BILL_REQUESTED`, `BILL_PAID` |
| `/topic/restaurants/{restaurantId}/tables/{tableId}` | that table's diners, waiter, owner | the table's order, waiter-call and bill messages, including `BILL_SPLIT_CHANGED` (the new split: `splitVersion`, `splitMode`, `splitWays`, `totalPaise`, `shares`, `sharedBy`; find your own share by your diner ID) |
| `/topic/restaurants/{restaurantId}/menu` | anyone at the restaurant | `ITEM_AVAILABILITY_CHANGED` |

Each message is `{ "type", "eventId", "occurredAt", "data" }`. Delivery is at least once, so ignore an `eventId` you have already seen. Messages are not replayed: after reconnecting, reload state over REST. Messages stop when the token expires, so reconnect with a refreshed token. A refused CONNECT or SUBSCRIBE closes the connection with a STOMP `ERROR` frame. A diner connection is also closed, with an `ERROR` frame whose message starts with `TABLE_ACCESS_REVOKED`, when the table's QR code is rotated or the table is removed: scan the code again. Clients cannot send messages.
