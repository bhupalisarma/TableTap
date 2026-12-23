# TableTap

QR ordering for restaurants. A diner scans the QR code on their table, verifies their email with a one-time code, and orders from their phone. Orders show up live on the kitchen screen, waiters get live updates and "call waiter" alerts, and the bill is split per person at the end. Payment happens at the counter.

It is a multi-tenant platform: every restaurant's data is isolated from every other restaurant's.

The project brief is in [CLAUDE.md](CLAUDE.md), and the phase log in [docs/PHASES.md](docs/PHASES.md).

**Status:** Phases 0–5 are complete and approved: identity, catalog, ordering, realtime updates and billing, in combined mode. Microservices mode, the frontend, observability and deployment come in later phases (see `docs/PHASES.md`).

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
| Bucket4j | 8.23.0 | Rate limiting (`bucket4j_jdk17-core`) |
| Nimbus JOSE + JWT | 10.9.1 | Brought in by Spring Security's OAuth2 resource server |
| ZXing | 3.6.0 | QR codes (`core` only; PNG output uses the JDK) |
| GitHub Actions | checkout v7, setup-java v6, upload-artifact v7 | |

### Chosen now, added in a later phase

| Item | Version | Phase |
|---|---|---|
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
| `SPRING_PROFILES_ACTIVE` | yes | `combined,local` for development; `combined,prod` when hosted. `prod` cannot be combined with `local` or `test` |
| `DB_URL` | yes | JDBC URL, e.g. `jdbc:postgresql://localhost:5432/tabletap` |
| `DB_USERNAME`, `DB_PASSWORD` | yes | Database credentials |
| `JWT_PRIVATE_KEY` | in `prod` | RSA key of at least 2048 bits, PKCS#8 PEM (`openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048`). Literal `\n` is accepted for single-line values. In `local`, a throwaway key is generated when unset |
| `OTP_HMAC_SECRET` | in `prod` | At least 32 characters; keys the hashes of diner sign-in codes. Generated in `local` when unset |
| `JWT_ISSUER` | no | `iss` claim, default `tabletap` |
| `FRONTEND_ORIGIN` | in `prod` | Origin allowed by CORS. Defaults to `http://localhost:5173` in `local` |
| `FRONTEND_BASE_URL` | in `prod` | Web app URL, used in invitation links and table QR codes (`<url>/t/<token>`). Must be http(s). Defaults to `http://localhost:5173` in `local` |
| `EMAIL_FROM` | in `prod` | Sender address |
| `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD` | in `prod` | SMTP server of the email provider |
| `EMAIL_SENDER` | no | `local` only: `console` (default) prints emails, including sign-in codes, to the log. Refused outside `local`/`test` |
| `PORT` | no | HTTP port, default 8080 |
| `DB_POOL_SIZE` | no | Connection pool size, default 10 |

## API so far

The full reference is the OpenAPI document per module, at `/v3/api-docs/{module}` and `/swagger-ui.html` (`local` profile only). Errors always look like this:

```json
{ "error": "INVALID_CREDENTIALS", "message": "Email or password is incorrect", "traceId": "4bf92f3577b34da6a3ce929d0e0e4736" }
```

A few errors add a machine-readable `details` field; it is omitted otherwise. At present only `409 SPLIT_CHANGED` uses it, carrying the current bill split.

| Endpoint | Who | Purpose |
|---|---|---|
| `POST /api/v1/auth/signup` | public | Owner sign-up; creates the restaurant's tenant ID |
| `POST /api/v1/auth/login` | public | Email and password; returns an access token (15 min) and a refresh token |
| `POST /api/v1/auth/refresh` | public | Rotates the refresh token; reusing an old one revokes the whole login |
| `POST /api/v1/auth/logout` | public | Revokes the refresh token |
| `POST /api/v1/auth/invitations/preview`, `/accept` | public (token) | Staff invitation link |
| `GET /api/v1/staff/me` | staff | Own profile |
| `GET /api/v1/staff`, `POST /api/v1/staff/{id}/deactivate` | owner | Staff list (paginated), deactivation |
| `POST`, `GET /api/v1/staff/invitations`, `DELETE /api/v1/staff/invitations/{id}` | owner | Invite KITCHEN or WAITER, list, revoke |
| `POST /api/v1/diner/otp`, `/verify` | public | Diner email code for a table; returns a diner token (3 h) |
| `GET /api/v1/restaurant` | staff | The caller's restaurant. Answers `409 RESTAURANT_NOT_READY` for a moment after sign-up; retry |
| `PUT /api/v1/restaurant` | owner | Rename |
| `POST /api/v1/tables`, `PUT`, `DELETE /api/v1/tables/{id}` | owner | Add, relabel, remove tables |
| `GET /api/v1/tables`, `/{id}` | staff | Tables (paginated); QR tokens are shown to owners only |
| `POST /api/v1/tables/{id}/rotate-token` | owner | New QR token; old printed codes stop working |
| `GET /api/v1/tables/{id}/qr.png?size=512` | owner | Printable QR code (128–1024 px) |
| `GET /api/v1/public/tables/{token}` | public | Restaurant name and table label for the QR landing page (rate-limited per IP) |
| `GET /api/v1/menu` | staff, diner | The menu as diners see it, cached; items marked orderable or not, no stock counts |
| `POST`, `GET /api/v1/menu/categories`, `PUT`, `DELETE /api/v1/menu/categories/{id}` | owner | Menu sections (only empty ones can be removed) |
| `POST`, `GET /api/v1/menu/items`, `GET`, `PUT`, `DELETE /api/v1/menu/items/{id}` | owner | Items (price in paise), with stock |
| `PUT /api/v1/menu/items/{id}/availability` | owner, kitchen | Switch an item on or off (the only menu change the kitchen can make) |
| `PUT`, `DELETE /api/v1/menu/items/{id}/stock`, `POST /api/v1/menu/items/{id}/stock/adjust` | owner | Set the stock, stop tracking it, or add/remove portions relative to the current level |
| `POST /api/v1/diner/session` | diner | Join the table's open session (opens one if needed); repeatable |
| `GET /api/v1/diner/session` | diner | The diner's session and all of its orders |
| `POST /api/v1/diner/orders` | diner | Place the cart. Requires `Idempotency-Key` (8–100 of `A-Z a-z 0-9 - _`); a retry returns the original order |
| `POST /api/v1/diner/orders/{id}/cancel` | diner | Cancel your own order before preparation starts |
| `GET /api/v1/orders?status=…&sessionId=…`, `GET /api/v1/orders/{id}` | staff | Orders (oldest first, paginated); detail with status history |
| `POST /api/v1/orders/{id}/status` | staff | Next state: kitchen ACCEPTED/PREPARING/READY/REJECTED, waiter SERVED/CANCELLED, owner any |
| `GET /api/v1/table-sessions?status=…`, `/{id}` | staff | Table sessions with their orders |
| `POST /api/v1/table-sessions/{id}/close` | waiter, owner | Close a session with nothing to pay for |

| `POST /api/v1/diner/waiter-calls` | diner | Call a waiter (optional `note`); while a call is open it is returned (200) instead of alerting again; rate-limited per table |
| `GET /api/v1/diner/waiter-calls/open` | diner | The table's open call (204 if none) |
| `GET /api/v1/waiter-calls?status=OPEN`, `POST /api/v1/waiter-calls/{id}/acknowledge` | waiter, owner | See and acknowledge calls |

| `GET /api/v1/diner/bill` | diner | The table's bill: lines, total, orders in progress, split and shares (your share has `me: true`) |
| `POST /api/v1/diner/bill/request` | diner | Ask for the bill (the waiters are alerted once) |
| `PUT /api/v1/diner/bill/split` | diner | `{"mode":"NONE","version":0}`, `{"mode":"EQUAL","ways":3,"version":0}` or `{"mode":"BY_ITEMS","version":0,"sharedBy":[{"orderItemId":12,"dinerIds":["…","…"]}]}`. `version` is the bill's `splitVersion` as last seen; if someone changed the split meanwhile: `409 SPLIT_CHANGED` with the current split in `details` |
| `GET /api/v1/bills?status=OPEN&requested=true` | waiter, owner | Bills, oldest first |
| `GET /api/v1/table-sessions/{id}/bill`, `PUT …/bill/split` | waiter, owner | See a table's bill; set its split |
| `POST /api/v1/table-sessions/{id}/bill/paid` | waiter, owner | Record payment at the counter (no payment integration). Orders still with the kitchen block it; READY orders too, unless the body is `{"serveReadyOrders": true}`, which marks them served in the same action. Closes the session; safe to repeat |

Diner ordering calls answer `403 TABLE_ACCESS_REVOKED` once the table's QR code has been rotated (or the table removed), and `409 TABLE_SESSION_CLOSED` once the diner's session has closed; in both cases the diner scans the table's code and signs in again.
| `GET /.well-known/jwks.json` | public | Public keys for verifying access tokens |
| `GET /actuator/health/liveness`, `/readiness` | public | Health probes |

Send access tokens as `Authorization: Bearer <token>`. The restaurant (tenant) always comes from the token, never from the request.

## Live updates (WebSocket)

Connect with STOMP over WebSocket to `/ws` and send the access token as a header of the CONNECT frame:

```js
const client = new Client({ brokerURL: "wss://<api>/ws", connectHeaders: { Authorization: `Bearer ${accessToken}` } });
```

| Topic | Who may subscribe | Messages |
|---|---|---|
| `/topic/restaurants/{restaurantId}/kitchen` | kitchen, owner | `ORDER_PLACED`, `ORDER_STATUS_CHANGED` |
| `/topic/restaurants/{restaurantId}/waiters` | waiter, owner | the above, plus `WAITER_CALLED`, `WAITER_CALL_ACKNOWLEDGED`, `BILL_REQUESTED`, `BILL_PAID` |
| `/topic/restaurants/{restaurantId}/tables/{tableId}` | that table's diners, waiter, owner | the table's order, waiter-call and bill messages |
| `/topic/restaurants/{restaurantId}/menu` | anyone at the restaurant | `ITEM_AVAILABILITY_CHANGED` |

Each message is `{ "type", "eventId", "occurredAt", "data" }`. Delivery is at least once, so ignore an `eventId` you have already seen. Messages are not replayed: after reconnecting, reload state over REST. Messages stop when the token expires, so reconnect with a refreshed token. A refused CONNECT or SUBSCRIBE closes the connection with a STOMP `ERROR` frame. Clients cannot send messages.
