# TableTap: Project Brief

## What it is
TableTap is QR ordering for restaurants. A diner scans the QR code on their table, verifies their email with a one-time code, browses the menu and orders from their phone. Orders appear live on the kitchen screen, waiters get live updates and "call waiter" alerts, and at the end the bill is shown with a per-person split. Payment happens at the counter: there is no payment integration.

It is a multi-tenant platform: many restaurants use it, and each restaurant's data is fully isolated from every other restaurant.

This is a resume project. It must demonstrate: Spring Boot services, API design, databases and transactions, caching, queues, concurrency, security, testing, clean architecture, production reliability, microservices and system design.

## Defaults chosen in planning (owner to confirm or change before Phase 0)
| Topic | Default |
|---|---|
| Message broker | RabbitMQ (lighter than Kafka, fits command/event queues, free locally) |
| Cache / pub-sub | Redis in microservices mode; Caffeine + in-memory in combined mode |
| Gateway | Spring Cloud Gateway (microservices mode only) |
| Staff login | Email + password; JWT access token (15 min) + rotating refresh token |
| Diner login | Email OTP: 6 digits, valid 5 minutes, max 5 attempts, 60 s resend cooldown |
| Bill split | Equal split and split-by-items |
| Tax | No tax calculation in v1; show item totals only |
| Currency | INR only |
| Local tooling | No Docker on the developer machine (see "Running without Docker") |
| Frontend | React + Vite + TypeScript; functional UI only until the design phase |

## Tech stack
Use the latest stable release of each item at Phase 0, keeping the versions compatible with each other, and record the exact versions in the README. Do not add libraries outside this list without approval.

### Backend
| Concern | Technology |
|---|---|
| Language | Java 21 (LTS) |
| Framework | Spring Boot (same 4.x line as SeeNotKeep, unless a newer stable release exists) |
| Build | Maven wrapper, multi-module project |
| REST APIs | Spring Web MVC |
| Realtime | Spring WebSocket with STOMP |
| Inter-service calls | Spring `RestClient` with HTTP interface clients |
| Security | Spring Security, OAuth2 Resource Server (JWT, asymmetric keys), Argon2 or BCrypt password hashing |
| Validation | Jakarta Bean Validation (Hibernate Validator) |
| Persistence | Spring Data JPA, Hibernate, PostgreSQL, HikariCP |
| Migrations | Flyway (per module) |
| Messaging | RabbitMQ via Spring AMQP (microservices mode); in-memory event bus (combined mode) |
| Caching | Spring Cache with Redis via Spring Data Redis (microservices mode) or Caffeine (combined mode) |
| Rate limiting | Bucket4j (Redis-backed in microservices mode, in-memory in combined mode) |
| API gateway | Spring Cloud Gateway (microservices mode only) |
| Resilience | Resilience4j (timeouts, retries, circuit breakers) |
| API docs | springdoc-openapi |
| Email | Spring Mail (SMTP) behind a pluggable sender interface |
| QR codes | ZXing |
| Architecture rules | ArchUnit |
| Observability | Spring Boot Actuator, Micrometer (Prometheus format), Micrometer Tracing with OpenTelemetry, Jaeger, structured JSON logging |

### Testing
| Concern | Technology |
|---|---|
| Unit and integration | JUnit, Mockito, AssertJ, Spring Boot Test |
| Database in local tests | Embedded PostgreSQL (Zonky embedded-postgres): real Postgres, no Docker |
| Broker and Redis tests | Testcontainers (RabbitMQ, Redis, PostgreSQL), run in GitHub Actions only |
| Async assertions | Awaitility |
| Load testing | k6 |
| Frontend unit | Vitest |
| Frontend end-to-end | Playwright |

### Frontend
| Concern | Technology |
|---|---|
| Runtime / tooling | Node 24 (pinned with `.nvmrc`), Vite |
| UI | React, TypeScript |
| Routing | react-router |
| Server state | TanStack Query |
| Realtime client | @stomp/stompjs |

### Infrastructure and hosting
| Concern | Technology |
|---|---|
| Containers | A `Dockerfile` for the combined app, built by Render (not locally). An optional Docker Compose file for microservices mode, for anyone who has Docker |
| Microservices mode locally | PostgreSQL, RabbitMQ, Redis and Jaeger installed directly in WSL (Ubuntu); scripts to start and stop every service |
| CI | GitHub Actions (build and all tests on every push) |
| Hosting (combined mode) | Render (backend, Docker), Neon (PostgreSQL), Vercel (frontend) |
| Email delivery | A free transactional email service over SMTP (chosen at deployment; check free limits) |

## Hard rules
1. Use the tech stack above, with the Maven wrapper; verify compatible versions in Phase 0 and record them.
2. One codebase, two run modes (see Architecture). Combined mode must run with **only Postgres** as an external dependency, so it can be hosted free.
3. Tenant isolation is non-negotiable: every read and write is scoped by `restaurant_id`. Tests must prove that one restaurant's staff cannot read or change another restaurant's data.
4. No payment integration of any kind.
5. No secrets in the repo. All configuration comes from environment variables; commit only `.env.example` files.
6. Module boundaries are enforced: a module never reads another module's tables. Cross-module communication is only via its public API or events. Add an architecture test (ArchUnit or Spring Modulith) that fails the build on violations.
7. Work phase by phase. At the end of each phase: build passes, all tests pass, then write a short summary (what was built, decisions made, anything deviating from this brief) and **stop and wait for approval** before the next phase.
8. Any deviation from this brief must be raised and approved first, not done silently.
9. Never write numbers in docs or the README that were not measured. Targets are labelled as targets.
10. Docker must never be required on the developer machine. Everything local runs natively (see "Running without Docker").

## Running without Docker
- **Day-to-day development:** combined mode. Database: Neon (a development branch) or PostgreSQL installed in WSL. Events, cache and realtime run in memory, so RabbitMQ and Redis are not needed.
- **Local tests:** use embedded PostgreSQL for database tests and the in-memory implementations for events, cache and realtime. `./mvnw verify` must pass with no Docker installed.
- **Broker and Redis tests:** integration tests that need real RabbitMQ or Redis are tagged (e.g. `@Tag("containers")`) and run with Testcontainers in GitHub Actions, which has Docker available. They are skipped locally by default.
- **Microservices mode demo:** PostgreSQL, RabbitMQ, Redis and Jaeger installed in WSL with the package manager. Provide `scripts/install-deps.sh` (one-time setup), `scripts/start-microservices.sh` and `scripts/stop-microservices.sh`, which start every service with the Maven wrapper in the background and write logs to `logs/`. Document every step in the README.
- **Hosting:** Render builds the `Dockerfile` on its own servers; nothing Docker-related runs locally.

## Users and roles
| Role | How they log in | What they can do |
|---|---|---|
| OWNER | Email + password (signs up, creates the restaurant) | Manage restaurant, tables, QR codes, menu, stock, staff; see all orders |
| KITCHEN | Email + password (invited by owner) | See incoming orders, move them through preparation states |
| WAITER | Email + password (invited by owner) | See table activity, call-waiter alerts, mark items served, mark bills paid |
| DINER | Email OTP after scanning a table QR | View menu, order for their table, call waiter, request and split the bill |

## Architecture

### Modules (each becomes a service in microservices mode)
| Module | Responsibility |
|---|---|
| identity | Staff accounts, invitations, roles, diner OTP, JWT issuance (publishes a JWKS endpoint) |
| catalog | Restaurants, tables, table QR tokens, menu categories and items, availability, stock |
| ordering | Table sessions, carts, orders, order state machine, bills and splits, call-waiter requests |
| realtime | WebSocket connections; pushes events to kitchen, waiter and diner screens |
| notification | Sends emails (OTP, staff invitations) through a pluggable sender |
| gateway | Routing, JWT validation, rate limiting (microservices mode only) |
| common | Shared event definitions, error format, tenant context; no business logic |

### Run modes
- **Combined mode** (free hosting): one Spring Boot app containing all modules. Events go through an in-memory event bus. One Postgres database with a separate schema per module. Caching with Caffeine; WebSocket broadcast in memory.
- **Microservices mode** (local, with dependencies installed in WSL; see "Running without Docker"): each module runs as its own service with its own database. Events go through RabbitMQ. Redis for caching, rate limits and WebSocket fan-out across instances. Spring Cloud Gateway in front.
- Switching modes is configuration only (Spring profiles). Business code must not know which mode it runs in: define interfaces such as `EventPublisher`, `CacheStore` and `RealtimeBroadcaster` with one implementation per mode.

### Events (minimum set)
`OrderPlaced`, `OrderStatusChanged`, `ItemAvailabilityChanged`, `WaiterCalled`, `BillRequested`, `BillPaid`, `OtpRequested`, `StaffInvited`.
- Events are versioned and serialised as JSON with an event ID, type, version, restaurant ID and timestamp.
- **Outbox pattern** in ordering and identity: the event is written in the same transaction as the business change, then published by a relay.
- **Idempotent consumers**: every consumer records processed event IDs and ignores duplicates.
- Failed messages are retried with backoff, then moved to a dead-letter queue (microservices mode).

## Core flows
1. **Diner joins:** scan the QR code → `/t/{tableToken}` → enter email → receive OTP → verify → diner session tied to that table's open table session.
2. **Order:** browse the menu (cached) → cart → place order with an idempotency key → stock reserved atomically → `OrderPlaced` → appears on the kitchen screen live.
3. **Kitchen:** order states `PLACED → ACCEPTED → PREPARING → READY → SERVED`, plus `REJECTED` (from PLACED only) and `CANCELLED` (rules below). Every change is pushed live to the waiter and that table's diners.
4. **Call waiter:** the diner taps the button → `WaiterCalled` → the waiter screen alerts; the waiter acknowledges. Rate-limited per table.
5. **Bill:** a diner requests the bill → total for the table session → split equally or by items → the waiter marks it paid at the counter → the table session closes.

## Key rules
- **Order state machine:** only valid transitions are allowed; invalid ones are rejected with a clear error. Cancelling is allowed only before PREPARING. Every transition is stored with who did it and when.
- **Stock:** limited-stock items are reserved with a single conditional UPDATE (decrement only if enough remains) so concurrent orders can never oversell. Rejected or cancelled orders release their stock.
- **Idempotency:** placing an order requires an idempotency key; a repeat request with the same key returns the original result and never creates a second order.
- **OTP:** codes are stored hashed, compared in constant time, expire after 5 minutes, and lock after 5 wrong attempts. Requests are rate-limited per email and per IP. In local development only, the OTP may also be logged to the console; this must be impossible in the production profile.
- **Table QR tokens:** random and unguessable; the owner can rotate a table's token (old QR codes stop working).
- **Table sessions:** a table has at most one open session at a time; diners join the open session. Closed sessions are read-only.
- **Tenant context:** derived from the authenticated token, never from request parameters supplied by the client.

## Data model (starting point; refine per phase)
- identity: `staff_users`, `staff_invitations`, `refresh_tokens`, `diner_otps`, `diner_identities`
- catalog: `restaurants`, `tables`, `menu_categories`, `menu_items` (price in paise, availability, optional stock)
- ordering: `table_sessions`, `session_diners`, `orders`, `order_items`, `order_status_history`, `waiter_calls`, `bills`, `bill_shares`, `idempotency_keys`, `outbox_events`, `processed_events`
- All schema changes through Flyway migrations, per module.

## API style
- REST, JSON, versioned under `/api/v1`. OpenAPI documentation generated for every module.
- One error format everywhere: `{ "error": "CODE", "message": "...", "traceId": "..." }`.
- Pagination for lists. Validation with Bean Validation.
- WebSocket (STOMP) topics scoped per restaurant, table and role; subscriptions are authorised using the same JWT.

## Security
- Spring Security with JWT (asymmetric keys; services verify tokens via the identity JWKS endpoint).
- Role-based access checks on every endpoint; tenant scoping on every query.
- Passwords hashed with BCrypt or Argon2. Refresh tokens rotated and revocable.
- Rate limiting on OTP, login and call-waiter endpoints.
- CORS restricted to the frontend origin. Security headers as in SeeNotKeep.

## Reliability and observability
- Actuator health checks (liveness and readiness) per service.
- Timeouts, retries and circuit breakers (Resilience4j) on every synchronous call between services.
- Structured JSON logs with trace IDs. Distributed tracing with OpenTelemetry (Jaeger installed in WSL for microservices mode). Metrics via Micrometer.
- Graceful shutdown.

## Testing
- Unit tests for rules (state machine, splits, OTP, stock).
- Integration tests running the real HTTP layer: locally against embedded PostgreSQL with in-memory events; in GitHub Actions also against real RabbitMQ and Redis via Testcontainers.
- Concurrency tests: many parallel orders against limited stock never oversell; duplicate idempotency keys never create two orders.
- Tenant isolation tests for every endpoint group.
- Event tests: outbox delivery, duplicate delivery ignored, dead-letter handling.
- Architecture test enforcing module boundaries.
- Both run modes tested: the main end-to-end flow passes in combined mode and in microservices mode.
- Frontend: Vitest for logic, Playwright for the main flows.
- Load tests (k6) in the final phase, with results recorded only from real runs.

## Frontend (functional until the UI design phase)
One React app with separate areas: diner (mobile-first), kitchen display (tablet/desktop), waiter (mobile), owner dashboard. Keep the UI plain and functional; a full visual design comes later and must not require backend changes.

## System design deliverable
`docs/DESIGN.md`, completed in the final phase:
- requirements and non-functional targets
- capacity estimates
- architecture diagram
- data ownership per service
- scaling approach
- consistency model (outbox, idempotency)
- failure modes and how each was tested
- load-test results
- decision records explaining "why A over B" for every major choice

## Deployment (combined mode)
- Backend: Render free web service (Docker). Database: Neon Postgres. Frontend: Vercel. Same pattern as SeeNotKeep.
- Email: a pluggable sender (SMTP or a provider's API) configured by environment variables, using a free transactional email service. Check its current free limits before deploying.
- Microservices mode is for local demonstration only (native installs in WSL), documented in the README.

## Build phases
0. **Skeleton:** multi-module Maven build, modules, run-mode profiles and interfaces (event bus, cache, realtime), embedded PostgreSQL for tests, architecture test, GitHub Actions CI (build + all tests, including container-tagged tests). Confirm `./mvnw verify` passes with no Docker installed. Record the chosen versions.
1. **Identity:** owner sign-up and login, JWT and refresh tokens, staff invitations and roles, diner email OTP, rate limits.
2. **Catalog:** restaurants, tables, QR tokens (generate and rotate), menu, availability, stock, caching with invalidation.
3. **Ordering core:** table sessions, cart, idempotent order placement, atomic stock reservation, state machine, outbox and events.
4. **Realtime:** WebSocket updates for kitchen, waiter and diner; call-waiter flow.
5. **Billing:** bill calculation, equal and by-item split, mark paid, close session.
6. **Microservices mode:** run every module as its own service with its own database; RabbitMQ, Redis, gateway; resilience patterns; dead-letter queues; WSL install and start/stop scripts; optional Docker Compose file; tests for both modes.
7. **Frontend:** functional diner, kitchen, waiter and owner screens; Playwright tests for the main flows.
8. **Observability and load testing:** tracing, metrics, dashboards; k6 load tests with recorded results; complete `docs/DESIGN.md`.
9. **Deployment:** combined mode on Render + Neon + Vercel; README with setup, both run modes, environment variables and deployment steps.
