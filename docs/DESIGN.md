# TableTap system design

**Status:** complete for Phase 8. The decision log keeps growing in later phases. Every number in section 9 was measured; targets and estimates are labelled as such.

## Contents
1. [Requirements and non-functional targets](#1-requirements-and-non-functional-targets)
2. [Capacity estimates](#2-capacity-estimates)
3. [Architecture](#3-architecture)
4. [Data ownership per service](#4-data-ownership-per-service)
5. [Scaling approach](#5-scaling-approach)
6. [Consistency model](#6-consistency-model)
7. [Failure modes and how each was tested](#7-failure-modes-and-how-each-was-tested)
8. [Observability](#8-observability)
9. [Load-test results](#9-load-test-results)
10. [Decision log](#10-decision-log)

## 1. Requirements and non-functional targets

### Functional requirements
TableTap is QR ordering for restaurants, for many restaurants on one platform.
- **Diner:** scans the table's QR code, verifies their email with a one-time code, joins the table's open session, browses the menu, orders, calls a waiter, asks for the bill and splits it equally or by items.
- **Kitchen:** sees orders live and moves them through `PLACED → ACCEPTED → PREPARING → READY → SERVED` (or `REJECTED`).
- **Waiter:** sees table activity and waiter calls live, acknowledges calls, marks items served and bills paid. Paying closes the table session.
- **Owner:** manages the restaurant, tables and QR codes (generate, rotate), the menu (including CSV import), availability, stock and staff (invite, deactivate), and sees all orders.
- Payment happens at the counter; there is no payment integration.

### Non-functional requirements
**Rules (hard, proven by tests):**
- **Tenant isolation:** every read and write is scoped by the restaurant in the caller's token. Every endpoint group has a tenant-isolation test.
- **No overselling:** stock is reserved with one conditional update. Concurrency tests and the k6 runs check it (section 9).
- **No duplicate orders:** a repeated idempotency key returns the original order.
- **No lost events:** the transactional outbox, idempotent consumers, and in microservices mode the full topology declared by every service plus mandatory publishing (DR-036).
- **Security:** sign-in codes hashed, expiring and locking; rate limits on sign-in, login and waiter calls; JWTs signed with asymmetric keys; CORS limited to the frontend.

**Targets (not measurements):**

| Target | Value | Where checked |
|---|---|---|
| Menu read latency, p95 | < 200 ms | k6 threshold (section 9) |
| Order placement latency, p95 | < 500 ms | k6 threshold (section 9) |
| Unexpected errors under the target load | 0 | k6 threshold (section 9) |
| A live update (order status, waiter call) reaching a screen | < 2 s after the change | Not measured. Playwright checks that it arrives without a reload, within its 15 s wait. |
| Availability, hosted combined mode | none: free hosting (Render's free instances sleep when idle) | n/a |

## 2. Capacity estimates

These are estimates from assumptions, not measurements. They size the design; section 9 holds the measured numbers.

| Assumption | Value |
|---|---|
| Restaurants | 500 |
| Tables per restaurant | 20 (10,000 tables) |
| Share of tables occupied at the busiest hour | 50% (5,000 table sessions) |
| Diners per table | 3 (15,000 diners signed in at once) |
| Orders per table session; session length | 3; 60 minutes |
| Menu loads per diner per session | 5 |
| Order status changes per order | 4 (accepted, preparing, ready, served) |
| Staff screens open per restaurant | 4 |
| Table turns per table per day | 4 |
| Lines per order | 3 |

**Derived, at the busiest hour:**
- **Orders:** 5,000 sessions × 3 ÷ 3,600 s ≈ 4.2 orders/s.
- **Menu reads:** 15,000 × 5 ÷ 3,600 s ≈ 21 reads/s. They are served from the cache, which a menu change invalidates by version (DR-006).
- **Events:** about 4.2 `OrderPlaced` plus 16.7 `OrderStatusChanged` per second, plus waiter calls and bills: about 25 events/s.
- **WebSocket connections:** 15,000 diners plus 2,000 staff, about 17,000 open at once.
- **Sign-in codes:** 15,000 diners an hour ≈ 4.2 emails/s at the busiest hour.

**Storage, per day:**
- Orders: 500 restaurants × 20 tables × 4 turns × 3 orders = 120,000 orders a day.
- Bytes: an order row (about 300 B), 3 lines (about 200 B each) and 5 status-history rows (about 150 B each) come to about 1.65 KB per order, before indexes.
- So about 200 MB a day, or about 72 GB a year, in ordering's database.
- Published outbox rows are deleted after an hour. Idempotency keys are deleted after their retention period. Processed-event IDs are kept for 7 days and then deleted (DR-049).

**What the estimate says:** the measured combined app on one laptop sustained 50 menu reads and 10 orders a second within the targets (section 9). That is above the estimated busiest-hour rate for 500 restaurants. But the test used 8 diners, not 17,000 WebSocket connections, and its single database was on the same machine. The WebSocket fan-out and the email rate are the parts not load-tested.

## 3. Architecture

```mermaid
flowchart LR
    subgraph Clients
        D[Diner phone]
        K[Kitchen display]
        W[Waiter phone]
        O[Owner dashboard]
    end
    D & K & W & O -->|HTTPS, WebSocket| GW[Gateway<br/>routing, token check, rate limit]
    GW --> ID[identity]
    GW --> CA[catalog]
    GW --> OR[ordering]
    GW --> RT[realtime<br/>STOMP over WebSocket]
    OR -->|reserve stock, HTTP + service token| CA
    ID -->|resolve table, HTTP + service token| CA
    ID & CA & OR -->|outbox relay| MQ[(RabbitMQ<br/>topic exchange,<br/>queue + DLQ per consumer)]
    MQ --> CA & ID & OR & RT
    MQ --> NO[notification]
    NO -->|SMTP| EM[Email service]
    ID --- DBI[(identity DB)]
    CA --- DBC[(catalog DB)]
    OR --- DBO[(ordering DB)]
    RT --- DBR[(realtime DB)]
    NO --- DBN[(notification DB)]
    CA & ID & GW & RT -.->|cache, rate limits, fan-out| RD[(Redis)]
    ID & CA & OR & RT & NO & GW -.->|OTLP traces| JG[Jaeger]
```

- **Microservices mode** is drawn above. Each module runs as its own service with its own database. The gateway is the only entry point.
- **Combined mode** runs every module in one Spring Boot app with one PostgreSQL database, one schema per module. The same interfaces have in-memory implementations: the event bus, cache (Caffeine), rate limits and WebSocket broadcast. There is no gateway, RabbitMQ or Redis.
- Business code does not know which mode it runs in. Only Spring profiles differ.

## 4. Data ownership per service

Each module owns its tables. No module reads another's (ArchUnit `ModuleBoundaryTest` and `MigrationBoundaryTest`). Copies of another module's data are kept from events and are named as copies.

| Service | Owns | Local copies, kept from events |
|---|---|---|
| identity | `staff_users`, `staff_invitations`, `refresh_tokens`, `diner_otps`, `diner_identities` | `restaurant_names` (catalog's `RestaurantNamed`, DR-036) |
| catalog | `restaurants`, `tables`, `menu_categories`, `menu_items` (stock included), `stock_reservations` | `open_table_sessions` (ordering's session events, DR-034) |
| ordering | `table_sessions`, `session_diners`, `orders`, `order_items`, `order_status_history`, `order_numbers`, `waiter_calls`, `bills`, `bill_shares`, `bill_item_assignments`, `idempotency_keys` | `table_token_generations` (catalog's `TableTokenRotated`, DR-029) |
| realtime | none | `table_token_generations` (DR-033) |
| notification | none | none |

Every module with consumers keeps `processed_events` (duplicates ignored). Identity, catalog and ordering also keep `outbox_events`.

## 5. Scaling approach

- **Stateless services:** sessions are JWTs, and rate limits, cache and live-update fan-out are in Redis. Any service can run as several instances behind the gateway.
- **Events:** each consumer has one queue, and its instances are competing consumers on it. Each outbox relay claims rows with `FOR UPDATE SKIP LOCKED`, so several instances relay without sending an event twice from the same batch.
- **Reads:**
  - The menu is cached per restaurant, with the menu version in the key, so a change is visible at once.
  - Cache misses go to the owning service's database only.
  - Read replicas are not used. They would need the version check to tolerate replica lag.
- **Writes:**
  - Stock is one conditional `UPDATE` per dish line, so contention is per dish, not per restaurant.
  - Order numbers lock one counter row per restaurant (DR-037). That serialises order placement within one restaurant, but not across restaurants.
- **Databases:** one per service, so each can be sized and moved separately. Partitioning by `restaurant_id` is the natural next step; every table already has it.
- **WebSocket:** realtime instances fan out through Redis pub/sub (DR-026). Connection counts per instance are not load-tested (section 2).
- **Measured limit:** see section 9. On one laptop, the combined app stopped meeting the targets somewhere between about 60 and 225 requests a second. A second instance needs microservices mode, or Redis-backed fan-out.

## 6. Consistency model

- **Within a service:** PostgreSQL transactions.
  - Placing an order claims the idempotency key, reserves stock in catalog (a separate call, with a compensating release on failure, DR-012) and records the order with its outbox event.
  - Saving a dish is one transaction (DR-044).
- **Between services: eventual consistency through events.**
  - *Transactional outbox:* the event is written with the change and relayed after commit, in order per module, until the broker confirms it.
  - *Unroutable events* stay in the outbox (DR-036).
  - *Failures:* an event that keeps failing for another reason is parked after 10 attempts, visible for investigation.
  - *Delivery:* at least once. Consumers record event IDs and ignore duplicates (`processed_events`, in the same transaction as their effect). The records are kept 7 days, far longer than any automatic redelivery (DR-049).
  - *Tracing:* events carry the trace of the request that caused them, so the change and all its consequences are one trace (DR-050).
  - *Failed consumers:* messages are retried with backoff, then moved to the consumer's dead-letter queue (microservices mode).
- **Idempotency:**
  - Order placement needs an `Idempotency-Key`. The same key with the same body returns the original order; the same key with a different body is refused.
  - Emails carry the event ID, so a redelivery does not send twice (EmailIdempotencyTest).
- **Ordering of related events:**
  - Copies kept from events carry versions or generations: token generations, the restaurant name version.
  - An older or repeated event never overwrites a newer value.
- **Synchronous calls** (stock reservation, table resolution) are bounded by timeouts, retried only when safe, and behind circuit breakers. They fail with a retryable `503`, never a half-done change (DR-022).

## 7. Failure modes and how each was tested

| Failure | Behaviour | Test |
|---|---|---|
| Two orders race for the last portions | Exactly the stock is sold, the rest refused | `OrderPlacementTest` (concurrency), `StockReservationsTest`, k6 runs (section 9) |
| A diner's phone sends the order twice | One order; the repeat returns it | `OrderPlacementTest`, k6 (1 in 5 orders resent) |
| RabbitMQ down | Reported as the bus being unavailable: events wait in the outbox without spending attempts, requests still succeed | `RabbitUnavailableTest`, `OutboxRelayTest` |
| An event published before its consumer's queue exists | Every service declares the whole topology; an unroutable event stays in the outbox and is retried | `LostEventsContainerTest` (RabbitMQ in WSL), `RabbitTopologyTest` |
| An event delivered twice, also in parallel | Its effect happens once | `ProcessedEventsTest`, `EmailIdempotencyTest`, `RealtimeTest` |
| A duplicate arriving after old records were cleaned up | Still ignored inside the 7-day window | `ProcessedEventsTest`, `ProcessedEventsCleanupTest` |
| A consumer keeps failing | Retried with backoff, then dead-lettered without blocking other consumers | `RabbitEventBusContainerTest` (RabbitMQ in WSL) |
| A consumer's service down | Its events wait in its queue | `RabbitEventBusContainerTest` |
| Redis down | Cache misses, rate limits fall back to each instance, live updates stay local | `RedisUnavailableTest`, `GatewayRateLimitFallbackTest` |
| Catalog down while ordering reserves stock | Retryable `503 SERVICE_UNAVAILABLE`, nothing half-saved | `CatalogOutageTest`, `CatalogClientTest` |
| A service down behind the gateway | `503` in the common error format with `Retry-After` | `GatewayRoutingTest` |
| A forged, expired or foreign token | `401` at the gateway and at every service | `GatewayRoutingTest`, `StaffAuthFlowTest`, tenant-isolation tests |
| Another restaurant's staff | `404` for any of its data | `*TenantIsolationTest` (identity, catalog, ordering), `TopicAccessTest` |
| Sign-in code guessing | Locks after 5 tries, also under parallel guesses; requests rate-limited per email (and per IP) | `DinerOtpTest`, `DinerSignInTest`, `IdentityConcurrencyTest`, `RateLimitTest` |
| A refresh token stolen and reused | The whole token family is revoked | `StaffAuthFlowTest`, `IdentityConcurrencyTest` |
| Catalog's response to a reservation lost | The retry reserves once; stock held by an abandoned placement is given back | `CatalogOutageTest`, `StockReservationsTest` |
| An old QR code after rotation | Refused; live connections at that table cut off | `TablesTest`, `DinerSignInTest`, `RealtimeTest` |
| A dish save failing part-way | Nothing saved | `DishSaveTest` |
| A production setting missing or unsafe (no SSL, console email, throwaway keys) | The app refuses to start and names every problem | `ProductionSettingsCheckTest`; the CI image job |
| An idle app (only health checks and keep-alive pings arriving) | No database connection at all, so Neon can scale to zero | `IdleDatabaseTest`, `OutboxRelayTest`, `ProcessedEventsTest` |
| An event whose immediate relay failed, with idle polling off | Retried with backoff from 1 s up to the 10-minute fallback; delivered | `IdleDatabaseTest`, `OutboxRelayTest` |
| A forged forwarded address sent straight to the backend | Ignored without the proxy secret; the address the server sees is used | `TrustedProxyFilterTest` |
| A page on another site posting to refresh or logout | Refused without the custom header; the cookie is SameSite=Strict | `RefreshCookieTest` |
| A script on the page looking for the refresh token | Not readable: HttpOnly cookie, nothing in storage | `staff-session.spec.ts` (Playwright) |
| Overload (more requests than the machine can serve) | Latency grows and k6 drops iterations; no wrong results. In an earlier, discarded run, one request got a `500` when the 10-connection database pool ran out. Stock stays exact. | k6 runs 2 and 3 (section 9) |

## 8. Observability

**Health.** `/actuator/health/liveness` and `/actuator/health/readiness` on every service. Readiness depends on PostgreSQL only (DR-028). These are open; nothing else under `/actuator` is.

**Logs** (DR-048).
- One JSON object per line (Elastic Common Schema) on the console of every app. During a request each line includes the trace and span IDs.
- In microservices mode they go to `logs/<service>.log`. For example, all lines of one request across services:
  `grep -h '"<trace-id>"' logs/*-service.log logs/gateway.log | jq -c '{t: ."@timestamp", svc: .service.name, msg: .message}'`

**Traces** (DR-046).
- Every request has a W3C trace that crosses the gateway and the services, and continues into the handlers of the events it causes (DR-050). Its ID is returned in `X-Trace-Id` and in `traceId` in every error, so a user's bug report leads straight to the trace and the log lines.
- *Microservices mode:* `scripts/start-microservices.sh` starts Jaeger on 127.0.0.1 and turns export on. To view: open http://localhost:16686, choose a service, or paste a trace ID.
- *Combined mode:* set `TRACING_EXPORT_ENABLED=true`, and `OTEL_EXPORTER_OTLP_TRACES_ENDPOINT` if the collector is not on `localhost:4318`.

**Metrics** (DR-047).
- `GET /actuator/prometheus` with `Authorization: Bearer $METRICS_TOKEN` on each service: the combined app on 8080, or in microservices mode the gateway on 8080, identity 8081, catalog 8082, ordering 8083, realtime 8084, notification 8085.
- Useful series:

| Question | Series |
|---|---|
| Request rate, errors, latency per endpoint | `http_server_requests_seconds_count`, `_bucket` (tags `uri`, `method`, `status`, `outcome`, `application`) |
| Database pool saturation | `hikaricp_connections_active`, `hikaricp_connections_pending`, `hikaricp_connections_timeout_total` |
| JVM | `jvm_memory_used_bytes`, `jvm_gc_pause_seconds`, `jvm_threads_live_threads`, `process_cpu_usage` |
| RabbitMQ client (microservices mode) | `rabbitmq_published_total`, `rabbitmq_consumed_total`, `rabbitmq_rejected_total` |
| Calls between services | `http_client_requests_seconds_*` |

**How someone would scrape and graph them** (not part of the project, by the owner's decision).
1. Install Prometheus, then scrape every service with the token. In `prometheus.yml`:
   ```yaml
   scrape_configs:
     - job_name: tabletap
       metrics_path: /actuator/prometheus
       scrape_interval: 15s
       authorization:
         type: Bearer
         credentials_file: /path/to/metrics-token   # the value of METRICS_TOKEN, readable by Prometheus only
       static_configs:
         - targets: [localhost:8080, localhost:8081, localhost:8082, localhost:8083, localhost:8084, localhost:8085]
   ```
2. Graph with Prometheus's own UI, or add Grafana with Prometheus as a data source. Useful queries:
   - p95 latency per endpoint: `histogram_quantile(0.95, sum by (application, uri, le) (rate(http_server_requests_seconds_bucket[5m])))`
   - request rate: `sum by (application) (rate(http_server_requests_seconds_count[1m]))`
   - share of 5xx: `sum(rate(http_server_requests_seconds_count{outcome="SERVER_ERROR"}[5m])) / sum(rate(http_server_requests_seconds_count[5m]))`
   - pool pressure: `max by (application) (hikaricp_connections_pending)`
3. Alert on the targets in section 1. For example, p95 of `GET /api/v1/menu` above 200 ms for 5 minutes, any 5xx rate above 1%, or pending database connections above 0 for a minute (this phase's overload runs showed the pool is the first thing to run out).
4. For a hosted deployment, keep the endpoint behind the token, or reachable only from the scraper's network.

## 9. Load-test results

**What was run:** `load/tabletap.js` (k6) against the combined app, after `load/prepare.sh` had created a separate restaurant with 8 signed-in diners at 8 tables.
- **Scenarios:** two at fixed arrival rates for 60 s each.
  - *menu:* diners read the menu.
  - *orders:* diners place orders, each taking 1 portion of a dish with limited stock plus 1 unlimited dish. 1 in 5 successful orders is sent again with the same idempotency key.
- **Teardown:** compares the dish's remaining stock with the number of orders the app reports.

**Machine and setup.** These figures describe this setup only:
- **Laptop:** 12th Gen Intel Core i5-1235U (6 cores, 12 threads), 7.6 GiB RAM visible to WSL2 (Linux 5.15) on Windows.
- **Software:** OpenJDK 21.0.13, the combined app as a jar (`DB_POOL_SIZE` default 10), and PostgreSQL 18.7 (Zonky's embedded binaries) on the same machine. k6 2.4.0 ran on the same machine too, so k6 and the app competed for CPU.
- **Settings:** trace export off (the default), JSON logs to a file.
- **Date:** 2026-12-24.

| Run | Target rate (menu + orders per s) | Requests (rate achieved) | Dropped iterations | Menu latency med / p95 / p99 | Order latency med / p95 / p99 | Orders placed / refused (sold out) / replayed | Unexpected responses | Stock check |
|---|---|---|---|---|---|---|---|---|
| 1 | 50 + 10 | 3,662 (61.0/s) | 0 | 3.9 / 6.8 / 12.3 ms | 18.1 / 36.7 / 70.9 ms | 300 / 300 / 59 | 0 | started 300, left 0, orders 300 |
| 2 | 200 + 25 | 13,569 (225.9/s) | 217 | 5.0 / 471.8 / 934.3 ms | 38.6 / 1,736.8 / 2,640.6 ms | 1,471 / 0 / 282 | 0 | started 1,500, left 29, orders 1,471 |
| 3 | 400 + 50 | 21,939 (365.3/s) | 5,472 | 33.1 / 767.5 / 1,331.1 ms | 543.3 / 2,580.1 / 3,749.2 ms | 2,000 / 825 / 407 | 0 | started 2,000, left 0, orders 2,000 |

**What it shows:**
- **Run 1 met every target:** menu p95 6.8 ms against 200 ms, and order p95 36.7 ms against 500 ms. It ran at about three times the estimated busiest-hour rate for 500 restaurants (section 2).
- **Runs 2 and 3 missed the latency targets.** Medians stayed low but the tails grew, and k6 could not start every iteration on time.
  - The exact rate where the targets stop holding on this machine is somewhere between runs 1 and 2. It was not searched for.
  - The likely limits are CPU (shared with PostgreSQL and k6), the 10-connection database pool and the per-restaurant order counter row (all orders were for one restaurant; DR-037). These were not profiled separately.
- **Correctness held in every run:**
  - The stock never went below zero.
  - The number of orders always equalled the portions taken.
  - Every repeated key returned the same order.
  - There were no responses other than placed or sold out.
  - In run 2, 29 portions were left because 25 orders a second for 60 s is 1,500 attempts, and some attempts were dropped.
- **Earlier invalid runs:** two runs made earlier in this phase are not counted. Trace export was misconfigured and on, with no collector, which added load (DR-046). One of them got one `500` when the database pool ran out under overload. The stock was still exact.

**Not load-tested:**
- *Microservices mode:* a load test through the gateway from one machine would mostly measure the gateway's per-IP limit (300 a minute by default).
- *WebSocket fan-out at many connections, and the email rate.*
- *Several restaurants at once:* the runs used one restaurant.

**To reproduce:**
```
load/prepare.sh                                        # LIMITED_STOCK=..., TABLETAP_APP_LOG=... as needed
k6 run --address 127.0.0.1:6565 -e MENU_RATE=50 -e ORDER_RATE=10 load/tabletap.js
```
Each run signs in 8 diners. With the default limit of 20 email codes per IP per hour, a restart of the local app (limits are in memory in combined mode) or a wait is needed after two runs.

## 10. Decision log

Each record states the choice, the alternative, why, and what it costs. Records are added when a decision is made and are not rewritten later; a reversal gets a new record that points back.

### DR-001: Refresh tokens in the JSON body, not cookies (Phase 1; replaced by DR-051 in Phase 9a)
- **Choice:** the login, refresh and accept-invitation responses return the refresh token in the JSON body; the client stores it and sends it back in the body of `/api/v1/auth/refresh` and `/logout`.
- **Alternative:** an `HttpOnly`, `Secure`, `SameSite` cookie scoped to the refresh path.
- **Why:** the frontend (Vercel) and backend (Render) are on different sites. A cookie would have to be `SameSite=None`, which makes it a third-party cookie, and browsers increasingly block those. Using no cookies also means no CSRF protection is needed.
- **Cost:** the token is readable by JavaScript, so an XSS bug on the frontend could steal it. Mitigations:
  - Refresh tokens rotate on every use.
  - Reusing an old token revokes the whole login family.
  - Tokens are stored only as hashes on the server.
  - They expire after 14 days.
  - The frontend must keep a strict Content Security Policy.
- **Revisit if** the frontend and API are served from one site (a custom domain with an `api.` subdomain), where a first-party cookie becomes the better option.

### DR-002: BCrypt for staff passwords, not Argon2 (Phase 1)
- **Choice:** BCrypt, cost 12 (configurable; 4 in tests only).
- **Alternative:** Argon2id, the current OWASP first recommendation.
- **Why:** Spring Security's Argon2 encoder needs Bouncy Castle, a library outside the approved stack. BCrypt is built in, well understood, and still an accepted OWASP choice.
- **Cost:**
  - BCrypt is not memory-hard, so GPU cracking is cheaper than with Argon2.
  - BCrypt ignores input beyond 72 bytes. Passwords are therefore capped at 72 bytes (and 10–64 characters), so no password is silently truncated.
- **Revisit if** Bouncy Castle is approved. Spring's `DelegatingPasswordEncoder` would allow migrating hashes on next login.

### DR-003: Staff emails are unique across all restaurants (Phase 1)
- **Choice:** one global unique index on the normalised (trimmed, lowercased) staff email.
- **Alternative:** emails unique per restaurant, with a restaurant chooser (or a restaurant slug) at login.
- **Why:** login is by email and password alone, so the email must identify exactly one account. The login page stays simple, and no login request has to name a restaurant before the user is authenticated.
- **Cost:**
  - One person cannot work at two restaurants with the same email; they need a second address.
  - Sign-up and invitation acceptance reveal that an email is already registered (409); rate limits on those endpoints slow probing.
  - Diners are unaffected: their identities are per restaurant, so one restaurant never sees another's diners.
- **Revisit if** multi-restaurant staff become a requirement. Moving to a person who has many memberships, each with its own restaurant and role, would mean a restaurant chooser after login and a membership claim in the token.

### DR-004: Access tokens stay valid until expiry after deactivation (Phase 1)
- **Choice:** deactivating a staff member immediately revokes all their refresh tokens and blocks login, but an access token they already hold stays valid until it expires (at most 15 minutes).
- **Alternative:** check the user's status on every request (a database or cache lookup), or keep a revocation list of token IDs (`jti`) that every service checks.
- **Why:** stateless JWT verification is what lets every service in microservices mode check tokens locally through the JWKS endpoint, without calling identity on every request. A short token lifetime bounds the exposure.
- **Cost:** a deactivated person can keep using the API for up to 15 minutes. Staff endpoints that load the user's own record (such as `/staff/me`) already refuse them.
- **Revisit if** that window becomes unacceptable. A `jti` deny-list in Redis (microservices mode), with an in-memory version in combined mode, fed by a `StaffDeactivated` event, would close it.

### DR-005: At-least-once email delivery: a rare duplicate is possible (Phase 1)
- **Choice:** events leave identity through the transactional outbox and may be delivered more than once. The notification module records each processed event ID in the same database transaction as its handling.
- **Alternative:** exactly-once delivery is not achievable with an external SMTP server, because sending an email and committing a database row cannot be one atomic step.
- **Why:** duplicates from the bus or the relay are ignored by the processed-events check. The remaining gap is narrow: the email is sent, then the process crashes before its row commits, so the retry sends it again. Sending twice is the safer failure for a sign-in code or an invitation; losing an email would block the user.
- **Cost:** after a crash at that exact moment, a recipient may get the same code or invitation twice. Both are harmless: they are the same code or link, which is still single use.
- **Revisit if** the email provider supports idempotency keys. Passing the event ID as that key would remove the duplicate entirely.

### DR-006: Menu cache invalidated by version, not by eviction (Phase 2)
- **Choice:** each restaurant has a `menu_version`, incremented in the same transaction as any change a diner could see (item details, availability, sold out or restocked, sections, the restaurant's name). The cached menu's key includes the version. A read fetches the version by primary key, then the menu for that version from the cache, loading it on a miss.
- **Alternative:** evict the cached menu after each change commits (the usual `@CacheEvict`).
- **Why:** evict-after-commit has a race. A reader that loaded the old menu just before the commit can store it after the eviction, and the stale menu is then served until the TTL expires. With versioned keys, a commit makes the old entry unreachable at that moment, and a late write can only land under a key nobody asks for again. The same scheme works unchanged with Redis in microservices mode: Redis would need a key scan to evict all of a restaurant's entries, and this needs none.
- **Cost:** one primary-key query per menu read. Superseded entries take memory until their TTL (10 min) frees them. Stock changes that don't change orderability don't bump the version, because diners never see counts; so the cache survives a busy service.
- **Tested:** a change made behind the application's back is not visible (the cache is in use); the same change through the API is visible on the next read.

### DR-007: Stock lives in the catalog and is reserved through a catalog contract (Phase 2)
- **Choice:** stock is a column of `menu_items`. Ordering (Phase 3) reserves and releases through `catalog.api.StockReservations`, never by touching catalog's tables.
- **How it stays correct:**
  - **No overselling:** each limited item is decremented with one conditional `UPDATE ... WHERE stock >= quantity`, backed by `check (stock >= 0)`.
  - **All or nothing:** a multi-item order is one transaction; one short line rolls back the rest.
  - **No deadlocks:** an order's items are updated in ID order.
  - **Idempotent:** keyed by the reservation ID. A duplicate call waits on the ID's primary key, then returns the first call's result. Release puts stock back once.
  - **Owner edits can't overwrite a decrement:** the entity maps `stock` as read-only, and owner changes lock the item row.
- **Alternative:** ordering keeps its own copy of the stock, fed by events. This is eventually consistent, so it could oversell between an event and its delivery, and it would need compensation.
- **Why:** the brief requires a single conditional update, which only works where the stock lives. One owner per piece of data also respects the module boundary rule.
- **Cost:** in microservices mode, placing an order makes a synchronous call to catalog. Phase 6 adds timeouts, retries and circuit breakers to it; idempotency makes the retries safe.
- **Tested:**
  - Parallel orders against limited stock: exactly the stock is sold.
  - Parallel duplicate reservation IDs reserve once.
  - Opposite line orders don't deadlock.
  - Owner edits during orders lose no decrement.
  - A multi-item order is all or nothing.

### DR-008: Catalog also uses the transactional outbox (Phase 2)
- **Choice:** `ItemAvailabilityChanged` goes through catalog's own outbox, like identity's events.
- **Alternative:** publish directly after commit. The brief requires the outbox only in ordering and identity.
- **Why:** a "sold out" event lost to a crash would leave diners' screens showing an item that can't be ordered. The outbox already exists in common, so using it costs one table.
- **Cost:** a small relay delay (not yet measured), and one table.

### DR-009: QR tokens stored in plaintext (Phase 2)
- **Choice:** `tables.qr_token` holds the token itself, with a unique index. Tokens are 128 random bits.
- **Alternative:** store only a hash, as is done for refresh tokens.
- **Why:** owners must be able to download and reprint a table's QR code at any time, so the token must be recoverable. The token is also printed on a card on the table. It is a locator, not a credential: diners still have to verify their email, and a diner token only lets someone order at that table.
- **Cost:** someone with read access to the database could start diner sign-ins at any table. Mitigations:
  - Rotation (old codes stop working at once).
  - Rate limits on the code request and on the public table lookup.
  - Waiters and kitchen staff never receive tokens; only owners do.

### DR-010: The restaurant appears in catalog shortly after sign-up (Phase 2)
- **Choice:** catalog creates the restaurant from identity's `RestaurantRegistered` event. Until that has happened, catalog endpoints answer `409 RESTAURANT_NOT_READY` and the client retries.
- **Alternative:** sign-up calls catalog synchronously, or catalog creates the restaurant lazily on first use.
- **Why:** one module owns each table, and there is no distributed transaction across services. In combined mode the outbox relay is woken on commit, so the delay is short; it has not been measured yet (Phase 8). Lazy creation wouldn't know the restaurant's name.
- **Cost:** clients must handle one retryable error code right after sign-up. The tests do so (`awaitRestaurantReady`).

### DR-011: A diner's access is bound to one session and one QR token generation (Phase 3)
- **Choice:**
  - Diner tokens carry `tgen`, the generation of the table's QR token at sign-in. Catalog increments it on every rotation.
  - On every diner ordering call, ordering checks that the table still exists and is on that generation; if not, it answers `403 TABLE_ACCESS_REVOKED`. Since the owner review of Phase 6 this check uses ordering's local copy of each table's generation, kept from catalog's `TableTokenRotated` events, instead of a call to catalog (DR-029). Realtime checks diner subscriptions the same way.
  - Each diner token (its `jti`) joins exactly one table session. Once that session closes, the token cannot order or join another session (`409 TABLE_SESSION_CLOSED`); the diner signs in again.
- **Alternative:**
  - A catalog event (`TableTokenRotated`) that ordering consumes to revoke memberships. This is eventually consistent, so there is a window after rotation in which old tokens still work.
  - Or short-lived diner tokens with refresh.
- **Why:** the owner's instruction was explicit: rotation and session close must stop ordering even with an unexpired 3-hour token. Phase 3 used a synchronous check, which is exact; the owner review of Phase 6 chose the event instead (DR-029), accepting a short window after a rotation. Ordering already depends on catalog synchronously for stock (DR-007), so this adds no new failure mode. Binding a token to one session stops a token from an earlier party being used on the next party's bill.
- **Cost:**
  - Until Phase 6: one extra catalog lookup per diner call. Now: one local primary-key query per diner call, and one catalog lookup when a diner joins (DR-029).
  - Diners who were seated when the code was rotated must scan the new code.
- **Tested:** the rotation and session-close cases from the owner's instruction, plus removal of the table and rejoining with the same token after the session closed.

### DR-012: Order placement in three steps: claim, reserve, record (Phase 3)
- **Choice:** the steps are described in `OrderPlacement`'s Javadoc:
  1. Claim the idempotency key, in its own transaction, which fixes the order ID.
  2. Reserve stock in catalog under that ID, which is idempotent.
  3. Record the order, its history and the `OrderPlaced` event, and mark the key completed, all in one transaction that holds a shared lock on the session.
  - **Retries:** a repeat with the same key and body returns the original order (`201`, `Idempotent-Replayed: true`). A different body gets `422`. A concurrent duplicate gets `409 ORDER_IN_PROGRESS`. A rejection is stored and repeated.
  - **Recovery:** a placement left `PENDING` is finished by a retry after 30 s (same order ID, so the same reservation is reused). If nobody retries, a sweeper releases its stock after 5 min.
- **Alternative:** one transaction that wraps the catalog call.
- **Why:** in microservices mode the catalog call is remote. Holding a database transaction and row locks across it ties up connections, and still cannot make the two databases commit atomically. Using the order ID as the reservation ID makes every step safe to repeat.
- **Cost:** a crash between steps 2 and 3 holds stock for up to `abandon-after` (5 min) unless the client retries.
- **Tested:**
  - Parallel duplicates create exactly one order.
  - A replay returns the same order with stock taken once.
  - A different body under the same key is refused.
  - Rejections are remembered per key.
  - A crashed placement is finished by a retry, reusing its reservation.
  - The sweeper releases abandoned stock.
  - 16 diners racing for 5 portions get exactly 5 orders.

### DR-013: Stock is released by catalog consuming `OrderStatusChanged` (Phase 3)
- **Choice:** when an order becomes REJECTED or CANCELLED, ordering only records the event (outbox). Catalog's idempotent consumer releases the reservation.
- **Alternative:** ordering calls `StockReservations.release` synchronously during the transition.
- **Why:** the transition commits even if catalog is briefly down, and the release is retried by the bus, with a dead-letter queue in microservices mode, instead of being lost or failing the kitchen's click. Release is idempotent per order, so redelivery and a reject/cancel race can't double-release.
- **Cost:** stock comes back shortly after the transition rather than within it (the relay delay; not yet measured).
- **Tested:** reject and cancel both release; a concurrent reject and cancel releases exactly once.

### DR-014: WebSocket authentication on the STOMP CONNECT frame (Phase 4)
- **Choice:**
  - The WebSocket handshake at `/ws` is open. The client sends `Authorization: Bearer <access token>` as a header of the STOMP CONNECT frame, which is verified exactly like a REST request.
  - Every SUBSCRIBE is checked against a fixed set of restaurant-scoped topics, by role:
    - kitchen: KITCHEN and OWNER;
    - waiters: WAITER and OWNER;
    - one table: that table's diners, WAITER and OWNER;
    - menu: everyone at the restaurant.
  - A diner must also still hold the table's current QR generation (DR-011).
  - Clients cannot SEND; they act through the REST API.
  - Messages to a connection stop when its token expires; the client reconnects with a fresh token.
- **Alternative:**
  - A token in the handshake query string: it ends up in access logs and proxies.
  - A cookie: the API deliberately has no cookie auth (DR-003), which keeps it free of CSRF.
  - A short-lived ticket from a REST call: an extra round trip and more state.
- **Why:** browsers cannot set headers on the WebSocket handshake, and the CONNECT frame is the first point where the client can send a header. It reuses the same decoder, claims and checks as the REST API.
- **Cost:** an open handshake costs the server a connection until CONNECT fails. The connection is closed on the first refused frame.
- **Tested:**
  - Missing and invalid tokens.
  - The role, table and restaurant matrix, plus unknown and wildcard topics.
  - A diner whose table's code was rotated.
  - An expired connection receiving nothing.
  - SEND refused.

### DR-015: Realtime pushes are built from domain events, at least once, with an event ID (Phase 4)
- **Choice:**
  - The realtime module consumes `OrderPlaced`, `OrderStatusChanged`, `WaiterCalled`, `WaiterCallAcknowledged` and `ItemAvailabilityChanged`, and pushes `{type, eventId, occurredAt, data}` to the topics in DR-014 through the `RealtimeBroadcaster` port.
  - Each consumer records processed event IDs in the `realtime` schema, so a redelivered event is not pushed twice.
  - `eventId` lets screens ignore anything they see twice; for example, the same event can arrive on two subscriptions.
- **Alternative:** the ordering and catalog services call the broadcaster directly.
- **Why:**
  - Pushes reflect committed state only: the outbox relays after commit.
  - Business modules stay unaware of screens.
  - Microservices mode only swaps the bus and the broadcaster (Redis fan-out) without touching this code.
- **Cost:**
  - A push is not a source of truth. A screen that reconnects reloads state over REST, because messages sent while it was offline are not replayed.
  - Order is per event, not global.
- **Tested:** the kitchen, waiters and table each receive order events; other tables don't; availability reaches the menu topic; a duplicate is pushed once.

### DR-016: Waiter calls: one open call per table session, rate-limited per table (Phase 4)
- **Choice:**
  - Calling while the session has an open call returns that call (`200`) and alerts no one again. Otherwise a new call is created (`201`) and `WaiterCalled` is emitted.
  - New calls are limited per table (default 3 per 10 minutes; the limit was chosen, not measured, and is configurable). Over the limit: `429` with `Retry-After`.
  - A waiter or owner acknowledges, which emits `WaiterCallAcknowledged`; it clears other waiters' alerts and tells the table.
  - Closing the session withdraws its open calls.
  - Simultaneous taps are serialised with a transaction-scoped advisory lock per session, so they don't spend rate-limit tokens. A partial unique index also guarantees at most one open call.
- **Alternative:** every tap is a new call, limited per diner.
- **Why:** the waiter needs to know which table, not how many times it was tapped. Limiting per table matches the brief ("rate-limited per table") and holds even when several diners at the table tap.
- **Tested:**
  - The live alert and the acknowledgement round trip.
  - Repeated and simultaneous calls give one call.
  - The rate limit, with other tables unaffected.
  - Role checks, tenant isolation, and closed or rotated tables.

### DR-017: The bill is live until paid, then recorded (Phase 5)
- **Choice:**
  - While a session is open, its bill (lines, total, shares) is computed on every read from the orders that were not rejected or cancelled. Prices were already fixed at placement (Phase 3). There is no tax (planning default).
  - Marking it paid locks the session row and requires every order to be served, rejected or cancelled (`409 ORDERS_IN_PROGRESS` otherwise). With `serveReadyOrders`, READY orders are marked SERVED by the paying staff member in the same transaction (owner review); PLACED, ACCEPTED and PREPARING orders still block payment. It then records the total and each share (`bill_shares`), closes the session, withdraws open waiter calls and emits `BillPaid`, all in one transaction.
  - Diners may keep ordering after asking for the bill; the bill updates.
  - Marking paid again returns the paid bill (`Idempotent-Replayed: true`).
- **Alternative:** freeze the bill when it is requested, and block or re-request on later orders.
- **Why:** one source of truth (the orders) and no stale totals. The lock already used by order placement (DR-012) makes "paid" and "a new order" mutually exclusive: an order racing the payment is either on the bill (and payment waits for it to be served) or refused, with its stock released.
- **Cost:** every bill read runs a few queries. Bills are read on demand, not in a hot loop.
- **Tested:**
  - The full flow, with the shares recorded and the session closed.
  - Payment refused while an order is in progress; void orders left out.
  - Nothing to bill.
  - Six parallel "paid" clicks give one payment and one event.
  - An order racing the payment.
  - Roles and tenant isolation.

### DR-018: Split arithmetic in whole paise, leftovers to the first shares (Phase 5)
- **Choice:** splits are `NONE` (one share), `EQUAL` (2–50 shares) or `BY_ITEMS`.
  - `BY_ITEMS`: each diner pays for what they ordered, unless a line is assigned to other diners, who share it equally.
  - Leftover paise from a division go one each to the first shares: for items, to the sharers who joined the table first.
  - Diners are shown as "Diner 1, 2, …" in join order, never by email.
  - Any diner at the table, a waiter or the owner may set the split, with optimistic concurrency (owner review; it replaced "last change wins"). Each change names the `version` it was based on. A stale change gets `409 SPLIT_CHANGED`, with the current split in the error's optional `details` field. The check runs under the session row lock, so two changes based on the same version cannot both succeed. Optimistic concurrency was chosen over last change wins so that a diner never silently overwrites a split someone else just chose.
- **Alternative:** fractional amounts with rounding at display; or banker's rounding.
- **Why:** money is integer paise everywhere (DR-008), so the shares must add up to the total exactly. A deterministic rule means every screen shows the same amounts. Labels keep diners' emails private (organisation PII rule).
- **Tested:** unit tests for each mode, the leftovers and strangers; a randomised check over 2,000 generated bills that shares always add up to the total and equal shares differ by at most one paisa; HTTP tests for each split and for invalid splits.

### DR-019: An optional `details` field in the error format (owner review of Phase 5)
- **Choice:** `{error, message, traceId}` gains an optional `details`, omitted unless set. Only `SPLIT_CHANGED` uses it, to return the current split.
- **Alternative:** put the current split in the message text, or make the client re-fetch after every 409.
- **Why:** the owner asked for the 409 to carry the current split. Machine-readable details avoid a second round trip and parsing text. Every existing error body is unchanged.
- **Tested:** the error handler returns `details` only when given; the split conflict tests read it.


### DR-020: Catalog's API crosses services over HTTP, as a separate contract artifact (Phase 6)
- **Choice:** the catalog interfaces other modules use (`TableDirectory`, `StockReservations` and their types) move to their own Maven artifact, `catalog-api`, together with the HTTP contract (`CatalogHttpContract`: paths and JSON shapes). In microservices mode, identity and ordering get `catalog-client`, an HTTP interface client implementing the same interfaces. The catalog service serves them on `/internal/v1/catalog/**`. In combined mode nothing changes: the client is off (`tabletap.clients.catalog.base-url` is unset) and the in-process catalog is injected.
- **Alternative:** have those services depend on the whole catalog module; or replace the calls with events and local read models.
- **Why:** a service then contains no catalog code it does not run, and the build proves it (the client may use only `catalog.api`; architecture test). These calls need an answer before the request can continue: is this table token valid, is there enough stock for this order. An event could not reserve stock atomically (DR-007). The same interfaces in both modes keep business code unaware of the mode.
- **Cost:** identity (diner sign-in) and ordering (joining a table, stock) depend on catalog being up (see DR-022 for how a failure is handled). Diner access checks on later requests do not call catalog: they use a local copy kept from events (DR-029), so realtime does not call catalog at all.
- **Tested:** a contract test runs the HTTP client against the combined app's real catalog endpoints and checks it answers exactly like the in-process catalog, for lookups, tenant scoping, token rotation, and idempotent reserve and release. Client unit tests cover the mapping of every response.

### DR-021: Services call each other with a shared service token on `/internal/**` only (Phase 6)
- **Choice:** internal endpoints live under `/internal/**` in a separate security chain. That chain accepts only the `X-Internal-Token` header, compared by SHA-256 digest in constant time, and grants the single role `INTERNAL_SERVICE`. User JWTs are not accepted there, and the token opens nothing on the public API. The gateway never routes `/internal/**` and strips any `X-Internal-Token` a client sends. The token comes from `INTERNAL_API_TOKEN` (at least 32 characters). Unset, every internal request is refused, which is the case for the hosted combined app.
- **Alternative:** forward the user's JWT (tenant from the token); mTLS between services; OAuth2 client-credentials tokens from identity.
- **Why:** the calls are made on behalf of the system, not one user. The sweeper releasing abandoned stock and the STOMP handshake, for example, have no user token. mTLS and client credentials need a certificate authority or a token round trip, which is heavy for a local demo.
- **Trade-off (accepted for the local demo):**
  - One secret is shared by every service, so a compromised service, or a leaked `.env.microservices`, can call any internal endpoint. Internal endpoints exist only on catalog today (table lookups, stock reservation and release).
  - The token does not say which service is calling, so internal calls cannot be authorised or audited per caller.
  - Changing the token means restarting every service at once; there is no overlap period.
  - Tenant IDs in internal paths come from the calling service, which took them from the authenticated user's token; catalog trusts them.
- **Future upgrade: per-service credentials.** Planned, not built.
  - Each service gets its own credential, either an OAuth2 client-credentials token issued by identity with a per-service scope (for example `catalog.stock:reserve` for ordering only), or one secret per calling service checked against an allow-list of endpoints.
  - Catalog then authorises each internal endpoint by caller and logs which service made each call.
  - Credentials can be rotated one service at a time, with old and new accepted together for a short overlap.
  - mTLS between services is the further step, if they ever run outside one trusted host.
- **Tested:** no token, a wrong token and a user's JWT each get 401; the service token on a public endpoint gets 401; the gateway returns 404 for `/internal/**` and strips the header.

### DR-022: Calls to catalog are bounded, retried only when safe, and fail with a retryable 503 (Phase 6)
- **Choice:**
  - Connect timeout 1 s and read timeout 2 s; chosen defaults, not measurements.
  - Retry (3 attempts, exponential backoff from 100 ms) wraps a circuit breaker (count window of 20 calls, opens at 50% failures after 10 calls, open for 10 s). Only I/O errors and 5xx count as failures or are retried: a 404 is an answer, other 4xx are bugs, and calls refused by an open circuit are not retried. Every catalog operation is idempotent (reserve and release are keyed by order ID), so retries are safe.
  - When catalog cannot answer, callers get `503 SERVICE_UNAVAILABLE` with `Retry-After: 2`.
  - Order placement during an outage, where stock may or may not have been reserved: the idempotency key is handed back at once (`releaseForRetry`), so a retry with the same key takes it over and repeats the reservation under the same order ID. If nobody retries, the abandoned-placement sweeper (5 min) releases the stock. If the table closes while the release fails, the key stays PENDING for the sweeper.
- **Alternative:** no retries (fail at the first error); or retries without a breaker, which piles waiting requests onto a failing catalog.
- **Why:** a brief catalog restart should not fail orders, and a long outage should fail fast instead of tying up threads.
- **Cost:** a request can take up to 3 × 2 s plus backoff before the breaker opens. Resilience4j is used through its core modules (circuitbreaker, retry, micrometer), configured in code. Its Spring Boot starter would only move the same settings into YAML.
- **Tested:** the client against a stub covers retry then success, giving up with 503, timeout, the circuit opening and refusing without a call, and 4xx neither retried nor counted. Integration tests cover placement when catalog is unreachable before reserving (an immediate retry succeeds), when the response is lost after reserving (the retry reuses the reservation, stock taken once), when nobody retries (the sweeper returns the stock), and when the table closes during an outage (the key is kept for the sweeper).

### DR-023: RabbitMQ: one topic exchange, a queue and a dead-letter queue per consumer, publisher confirms (Phase 6)
- **Choice:**
  - Events go to the durable topic exchange `tabletap.events` with routing key `<Type>.v<version>`, as persistent JSON messages whose message ID is the event ID.
  - Each consumer (`EventHandler.consumerName()`) has its own durable queue, `tabletap.<consumer>`, dead-lettering into its own `tabletap.<consumer>.dlq`. Every consumer receives every event it subscribes to; instances of one service share its queues.
  - The publisher waits for the broker's confirm before returning, so the outbox marks an event published only once RabbitMQ has it.
  - A failing handler is retried in place 4 times with backoff (500 ms, doubling, at most 10 s), then the message goes to the DLQ (`RejectAndDontRequeueRecoverer`). The body is never logged, because it may contain sign-in codes. The DLQ is inspected in the management UI; there is no automatic redrive.
  - An unreachable broker, a refused connection, a missing confirm or a nack is reported as `EventBusUnavailableException`. The outbox then waits without spending the event's attempts, so an outage of any length parks nothing. Attempts, and parking after 10, still apply to failures of one event (for example, one that cannot be serialised).
  - Topology is a `Declarables` bean that Spring's RabbitAdmin declares on every new connection, so a service starts while the broker is down and recovers after a broker restart. Duplicate consumer names fail the start.
- **Alternative:** a queue per event type shared by consumers (consumers would steal each other's messages); requeue on failure (a poison message loops forever); Spring's `@RabbitListener` (handlers are discovered at runtime from `EventHandler` beans, the same ones the in-memory bus uses).
- **Why:** delivery is at least once end to end (outbox, then confirms, then ack after the handler), and every handler already ignores duplicates by event ID. A poison message must not block a queue.
- **Cost:** while a message is being retried in place, its queue waits (up to about 20 s at the defaults). With 2 consumers per queue, events for the same table can be handled out of order, as they could already with the in-memory bus's worker pool. Handlers do not rely on order.
- **Tested** (tagged `containers`; Testcontainers in CI, or a local broker): two consumers both receive each event once and in order; events published while a consumer is stopped wait in its queue; a failing consumer is tried 4 times, its message lands in its DLQ with the event ID, and the other consumer and later messages are unaffected. Topology naming and duplicate detection are unit-tested. Without Docker: publishing to an unreachable broker is reported as the bus being unavailable, and the outbox relays nothing during an outage of three times `maxAttempts` polls, spends no attempts, then publishes in order.

### DR-024: Redis cache keys carry a per-restaurant generation; a Redis failure is a cache miss (Phase 6)
- **Choice:** keys look like `tabletap:cache:<cache>:<restaurant>:g<generation>:<key>`, with a TTL per cache. Evicting a restaurant's entries increments its generation counter, one O(1) command; old entries are never read again and expire with their TTL. When Redis fails, reads are misses and writes are skipped. A failed eviction is logged as an error, and the TTL bounds staleness. Values are JSON, as in combined mode.
- **Alternative:** `SCAN` and delete by prefix (slow and not atomic); Spring's `RedisCacheManager` (its `clear()` is cache-wide, not per tenant).
- **Why:** the cache is an optimisation and must never be the reason a request fails. The menu cache is keyed by menu version (DR-006), so it never serves stale data even if an eviction is lost.
- **Tested:** against a real Redis, entries are shared between two instances; evict and evict-tenant work and leave other tenants alone; the TTL expires entries. Against an unreachable Redis (no Docker), the cache passes through to the loader.

### DR-025: Rate limits are shared across instances in Redis, and fall back to per-instance limits when Redis is down (Phase 6; fallback from the owner review)
- **Choice:**
  - The services' limits (OTP, login, call waiter and others) use Bucket4j on Redis (Lettuce, compare-and-swap), so a limit holds across every instance of a service. Bucket keys are SHA-256 hashes, so emails and IP addresses are not stored in Redis.
  - The gateway adds a coarse per-IP limit: 300 requests a minute, a chosen default, not measured. It uses Bucket4j's asynchronous API, consistent with the brief, instead of Spring Cloud Gateway's own Redis limiter.
  - When Redis does not answer within 1 s, the same policy is enforced by in-memory Bucket4j buckets in that instance (the combined mode's `InMemoryRateLimiter` in the services; a bounded Caffeine map of buckets in the gateway). For the next 5 s Redis is not tried again, so requests during an outage do not each wait for the timeout. The first successful Redis call switches back. A warning is logged when the fallback starts and an info message when Redis is back.
- **Alternative:** fail open (allow everything while Redis is down; the Phase 6 build before the owner review), or fail closed (refuse everything).
- **Why:** failing closed would lock every diner and owner out during a Redis outage. Failing open would leave the OTP email, login and call-waiter limits off for the whole outage. Per-instance limits keep every limit on and need nothing external.
- **Cost:** during an outage the limit is per instance, so with N instances a key can get up to N times the capacity. The in-memory buckets start full and are dropped when Redis returns, so a client can get up to one extra capacity's worth across the switch. Alerting on the warning is a Phase 8 item.
- **Tested:** against a real Redis, 20 concurrent attempts through two limiter instances allow exactly the capacity (5), report a retry-after, and store no clear-text keys; the gateway returns 429 with `Retry-After` past its limit. With Redis unreachable (no Docker needed): the service limiter still refuses past the capacity, per key, with a retry-after; after one failed attempt it does not try Redis again until the 5 s interval has passed (controlled clock); and the gateway returns 429 with `Retry-After`, in the common error format, past its limit. Against a real Redis, the service limiter moves back to Redis after an outage, and while Redis is up the in-memory fallback is never used.

### DR-026: Live updates fan out across realtime instances through Redis pub/sub (Phase 6)
- **Choice:** an event reaches one realtime instance (instances share the queue), but the screen may be connected to another. Every broadcast is therefore published on the Redis channel `tabletap:realtime`, and every instance holding WebSocket connections subscribes and delivers it to its own connections. If publishing fails, the message is still delivered to the instance's own connections. If Redis is down at start, subscribing is retried in the background with backoff and the service starts anyway.
- **Alternative:** a RabbitMQ fan-out queue per instance; or a full STOMP broker relay.
- **Why:** pub/sub is fire-and-forget, matching what pushes already are. Messages are not replayed (DR-015); screens re-fetch over REST after every reconnect (Phase 7 notes). The brief lists Redis for WebSocket fan-out.
- **Tested:** against a real Redis, a broadcast reaches the connections of two instances; the wire format keeps topic, type and payload. Against an unreachable Redis, delivery to the instance's own connections still works and starting does not fail.

### DR-027: The gateway checks tokens but authorises nothing (Phase 6)
- **Choice:**
  - Spring Cloud Gateway (WebFlux) routes by path, including the WebSocket.
  - A request carrying a bearer token must carry a valid one, verified with identity's JWKS using the same issuer, audience and 30 s clock skew as the services. Otherwise it gets 401 at the gateway.
  - Requests without a token pass, because sign-up, login and diner codes are public; the services make every role and tenant decision.
  - `/internal/**`, `/actuator/**` and unknown paths get 404 in the platform's error format; a service that is down gets 503 with `Retry-After`.
  - CORS and security headers stay in the services, so responses do not carry them twice.
  - The gateway does not use the servlet-based `common` module. Its small error writer duplicates the format. A test proves the two identical against common's own `ApiError` and `ErrorCodes` (on the gateway's test classpath only): same fields in the same order and nothing else, a code common defines, the same status-to-code mapping, a trace ID of the same form, and that ID in the `X-Trace-Id` header.
- **Alternative:** authorise at the gateway, which would duplicate every endpoint's role rules; or no token check at the gateway.
- **Why:** rejecting bad tokens early costs services nothing, while one place for authorisation (the service that owns the data) keeps tenant checks next to the queries.
- **Tested:** every route reaches its service; an unknown key, wrong issuer, wrong audience, an expired token and garbage are each refused with nothing forwarded; a valid token is forwarded unchanged; internal paths and unknown paths give 404; a down service gives 503; the 404, 401, 429 and 503 the gateway writes over real HTTP each match the common format.

### DR-028: Readiness depends on PostgreSQL only; RabbitMQ and Redis outages degrade the service (Phase 6)
- **Choice:** the RabbitMQ and Redis health contributors are disabled, so `/actuator/health/readiness` stays UP while either is down. Each service starts without them: consumers and the fan-out subscription connect when the broker or Redis comes back.
- **Why:** taking every instance out of rotation because the broker is down would turn a delay into an outage. Events wait in the outbox (DR-008) and are relayed when the broker returns; the cache passes through; rate limits are enforced per instance in memory (DR-025); live updates stay on the local instance.
- **Cost:** monitoring must watch broker and Redis connectivity separately; that is a Phase 8 dashboard item.
- **Tested:** each service starts on embedded PostgreSQL with RabbitMQ and Redis pointed at a closed port, reports ready, and contains only its own module. Identity accepts a sign-up while both are down, and the event waits unpublished in the outbox.

### DR-029: Diner access is checked against a local copy of each table's token generation, kept from events (owner review of Phase 6)
- **Choice:**
  - When the owner rotates a table's QR code or removes the table, catalog writes a `TableTokenRotated` event (table ID, the new generation, reason `ROTATED` or `TABLE_REMOVED`) to its outbox, in the same transaction.
  - Ordering and realtime each keep `table_token_generations` in their own schema: the latest generation per table and whether it was removed. The handlers are idempotent (processed event IDs), and the upsert keeps the highest generation, so a late or repeated event never restores access.
  - Ordering's diner calls and realtime's diner subscriptions compare the diner token's `tgen` with that local copy: a removed table, or a newer generation, gives `403 TABLE_ACCESS_REVOKED` (or a refused subscription). A table with no row has never been rotated or removed.
  - Joining a table session still reads the table from catalog once (it needs the table's label, and catalog is authoritative at that moment). Diner sign-in in identity still resolves the QR token in catalog.
- **Alternative:** the synchronous catalog check of DR-011 (exact, but one catalog call per diner request, and realtime depending on catalog); or caching that call (the same window as an event, plus a TTL to choose).
- **Why:** the owner chose it in the Phase 6 review. Ordering and realtime no longer call catalog on every diner request; realtime no longer calls catalog at all; and a catalog outage no longer blocks diners who are already seated.
- **Cost:** a rotated QR code stops older diner tokens once the event is processed: after the outbox relay in combined mode, plus RabbitMQ delivery in microservices mode. Until then, a diner with an older token can still order. The window has not been measured; it is a Phase 8 load-test item.
- **Tested:** combined mode: rotation and removal revoke diners in ordering (orders, session) and realtime (subscriptions) once both have processed the event; ordering and realtime each refuse a diner on their local copy alone, with catalog unchanged; a stale generation-2 event delivered after generation 3 leaves the generation at 3 and the diner refused. Microservices mode: the end-to-end test rotates the table's code through the gateway, and the diner is refused once ordering has the event from RabbitMQ.

### DR-030: Menu import from CSV: validate everything, then save all or nothing (Phase 6.5)
- **Choice:**
  - Two stateless endpoints take the CSV file as the request body. `POST /api/v1/menu/import/preview` validates and reports; `POST /api/v1/menu/import` takes the same file, validates it again, and saves it.
  - Nothing is kept on the server between preview and import, so there is no staged upload to expire or clean up. The import re-checks against the menu as it is at that moment.
  - The CSV parser is a small RFC 4180 parser in standard Java (quoted fields, doubled quotes, line breaks in quotes, CRLF or LF, a UTF-8 BOM). Strict UTF-8 decoding: other encodings are reported, not guessed.
  - Validation collects every error, as `{row, column, code, message}`, before anything is written. Row numbers are spreadsheet rows, counted in records, not lines.
  - The import runs in one transaction. It first increments the restaurant's menu version, which locks the restaurant's row, so concurrent imports and menu edits of that restaurant wait for it. It then validates again, creates the missing sections, and creates or updates dishes.
  - If any write fails, everything is rolled back. A unique-name race gives `409 MENU_CHANGED`.
  - Dishes are matched by section and name, ignoring case. Since names were already unique across a restaurant's menu (Phase 2), a name in another section is reported as an error rather than silently moving the dish.
  - Unchanged dishes are not written, so a re-import is a no-op. An update that changes whether a dish can be ordered emits `ItemAvailabilityChanged`, as single edits do.
  - A new optional `veg` field on menu items (null when not stated) backs the `veg` column. The item API and the diner menu show it, and the item API can set it.
- **Alternative:**
  - Multipart upload with a server-side staged preview, confirmed by ID. That is more state, and stale if the menu changes in between.
  - A CSV library, not allowed without approval.
  - Partial imports (save the good rows), which the owner ruled out.
- **Why:** the owner can fix every problem in one pass. The import is all or nothing by construction (one transaction, validation before writes, locked against concurrent menu changes), and re-importing a corrected file is always safe.
- **Cost:**
  - A file is parsed twice (preview, then import).
  - Bodies are capped at 256 KiB and 500 rows (chosen defaults, not measurements), so a large menu is split across files.
  - Dishes cannot be moved between sections by import.
- **Tested:**
  - Every validation rule (21 cases), header and file-level errors, and a file with several errors listed in row order.
  - Nothing saved while any error remains, sections included.
  - A database failure partway through the save, injected with a test trigger after sections, new dishes and an update were written, rolls back everything.
  - Re-importing the same file changes nothing and keeps IDs; a changed file updates matched dishes in place (case-insensitive) and adds new ones; without a stock column, stock is kept.
  - Owner only (kitchen, waiter, diner 403; no token 401); size and row limits; the per-restaurant rate limit.
  - Tenant isolation: importing the same names into two restaurants never touches the other's dishes.

### DR-031: Deactivated staff are reactivated, not re-invited (Phase 6.6)
- **Choice:**
  - `POST /api/v1/staff/{id}/reactivate` (owner only) sets a deactivated kitchen or waiter account active again. It is the same account, with the same email, role and password hash.
  - Refresh tokens revoked at deactivation stay revoked, so the person signs in again and gets a new token family.
  - The lookup is scoped to the owner's restaurant, with the same `404 STAFF_NOT_FOUND` as deactivate for any other ID. The owner account is refused (`409 CANNOT_REACTIVATE`).
  - An already active member is refused (`409 STAFF_ALREADY_ACTIVE`) rather than silently succeeding. The row is locked (`select … for update`), so of two concurrent reactivations exactly one succeeds.
  - Inviting an email that belongs to a deactivated member of the same restaurant is refused at invite time (`409 STAFF_DEACTIVATED`, "reactivate them instead"), so the owner is never given a link that cannot be accepted.
- **Alternative:**
  - Let re-invitation replace the old account: delete it, or let the invitation reuse it. Deleting would lose the account's history (who moved orders, who acknowledged calls), and the owner ruled out deleting data. Reusing it through an invitation would let the invitee set a new password, which reactivation does not need.
  - Make reactivation idempotent (200 when already active), which the owner ruled out.
- **Why:** deactivation is reversible by design. The person keeps one identity, so audit records stay attached to one account, and the owner sees a clear next step instead of a dead invitation link.
- **Cost:**
  - Emails are unique across all restaurants, and the invite check covers only the owner's own restaurant. An email that belongs to staff of another restaurant still fails only when the invitation is accepted (`EMAIL_TAKEN`). Refusing it at invite time would tell one restaurant which emails have accounts at others. Kept that way deliberately.
  - Deactivation does not revoke an access token already issued; it expires on its own (the access-token lifetime, 15 minutes by default). This is unchanged by this phase. `/staff/me` already refuses deactivated accounts, and reactivation issues no token.
- **Tested:** owner-only (kitchen and waiter 403); tenant isolation with the same not-found error as deactivate; the owner account refused; already active refused, including a second reactivation; a deactivated member cannot sign in and, once reactivated, signs in with the old password; old refresh tokens still fail while a fresh sign-in's work; inviting a deactivated member's email (any letter case) refused with no invitation stored and no email sent; the staff list shows both states.

### DR-032: Refused orders name the items, and the replay does too (Phase 6.7)
- **Choice:** `INSUFFICIENT_STOCK` and `ITEMS_UNAVAILABLE` carry `details.itemIds`, the items catalog refused. The IDs are stored with the refusal on the idempotency key (`error_item_ids`, a `uuid[]` column), so a retry with the same key rebuilds the identical body.
- **Alternative:** re-ask catalog on a replay. That could give a different answer from the first one (stock may have been added since), which breaks "same key, same answer".
- **Why:** the diner's screen can mark the exact lines to change instead of asking them to guess.
- **Cost:** a nullable column. Refusals stored before it existed replay without details.
- **Privacy:** only IDs the diner sent in the order are returned, so nothing about another restaurant's menu is revealed (an unknown or foreign item ID is simply echoed).

### DR-033: Diner connections are re-checked on delivery and closed on revocation (Phase 6.7)
- **Choice:**
  - Every message to a diner connection is checked against realtime's local copy of the table's token generation (`realtime.table_token_generations`). A revoked connection gets a STOMP `ERROR` frame (`TABLE_ACCESS_REVOKED`), which closes it, instead of the message.
  - When realtime processes `TableTokenRotated`, after its update commits, it broadcasts an internal message through the existing `RealtimeBroadcaster`. Every instance receives it (in-memory in combined mode, Redis pub/sub in microservices mode), closes its own revoked diner connections, and never sends it to clients.
  - Staff connections are neither checked nor closed.
- **Alternative:**
  - Close only on the event, with no delivery check. A message could slip through between the event and the close, or reach an instance that missed the broadcast.
  - Keep generations in memory on each instance. Each instance would need its own copy kept in step, and a restarted instance would start empty; the database copy is already shared by realtime's instances.
- **Why:** the check at delivery makes the guarantee (nothing delivered after the event is processed). The close on the event makes it prompt, without waiting for the next message.
- **Cost:** one primary-key lookup per message per diner connection. Diner connections are few per table, and the menu topic is quiet. A per-instance cache is the upgrade if load tests show a need (Phase 8).
- **Tested:** see the Phase 6.7 log (rotation, removal, the delivery check alone, re-sign-in, staff unaffected, and the end-to-end close through Redis).

### DR-034: Removing a table with an open session is refused, from a local copy (Phase 6.7)
- **Choice:**
  - Ordering publishes `TableSessionOpened` (when a join creates the session) and `TableSessionClosed` (paid, or closed with nothing to pay) through its outbox.
  - Catalog keeps a copy (`catalog.open_table_sessions`) and refuses `DELETE /tables/{id}` with `409 TABLE_HAS_OPEN_SESSION` while the table has an open session.
  - The removal and the event handlers lock the table's row, so within catalog they run one at a time. A close is never undone: an "opened" arriving after its "closed" changes nothing.
  - Ordering's migration V7 announces sessions already open at upgrade, so the copy starts complete.
- **Alternative:** a synchronous call from catalog to ordering at removal. It would make catalog depend on ordering, which already depends on catalog: a cycle, and removal would fail while ordering is down.
- **The race, and how it is handled:**
  - Joining reads the table from catalog synchronously, and catalog returns active tables only. Once a removal commits, no new session can open.
  - The window is the other way round: a session opens, and the owner removes the table before `TableSessionOpened` reaches catalog. That is normally milliseconds (the outbox relay, then the broker).
  - Then the removal succeeds. `TableTokenRotated(TABLE_REMOVED)` revokes the diners, as for any removal (DR-029, DR-033), and staff can still see the session and settle its bill or close it. Nothing is lost. A test reproduces this case.
  - Closing the window fully would need catalog to take part in opening sessions (a synchronous write on every first join, plus repair if ordering fails after it). Not worth it for a short, recoverable window.
- **Cost:** two more events. Removal is refused for a moment after a session closes, until `TableSessionClosed` arrives (the safe direction).
- **Tested:** see the Phase 6.7 log.

### DR-035: Split changes are pushed to the table (Phase 6.7)
- **Choice:** a successful split change writes `BillSplitChanged` to ordering's outbox in the same transaction. It carries the bill, session and table IDs, the new `splitVersion`, and the split as the bill endpoint shows it: mode, ways, total, shares, and who shares each line. Realtime pushes it to the table topic as `BILL_SPLIT_CHANGED`. The consumer records processed event IDs, like the others.
- **Alternative:** push only "the split changed" and let every screen fetch the bill. Simpler, but it is a burst of requests at every change, and screens show the old split until their fetch returns.
- **Why:** everyone at the table sees the new split at once, and the version tells a client whether its own pending change is stale.
- **Cost:** the per-viewer `me` flags cannot be in a shared message. Clients find their own share by their diner ID, which the bill endpoint gives them. A stale write is refused before anything is written, so it publishes nothing.
- **Tested:** see the Phase 6.7 log.

### DR-036: Identity keeps a copy of restaurant names, fed by events (Phase 6.8)
- **Choice:** catalog owns the restaurant's name. It writes `RestaurantNamed(name, version)` to its outbox when it creates the restaurant (version 0) and on every rename (the restaurant's menu version, which the rename increments under the restaurant's row lock). Identity keeps `restaurant_names` (identity migration V2): it records the name the owner typed at sign-up (version -1), then takes a name from an event only if its version is higher. A late or redelivered event never brings back an old name. Catalog migration V5 announces every existing restaurant once, through catalog's own outbox, with a separate event ID for each.
- **Uses:** the invitation preview returns `restaurantName`. `410 INVITATION_EXPIRED` and `409 EMAIL_TAKEN` (at accept) put it in `details`. It is always the restaurant that sent the invitation, looked up by the invitation's own restaurant ID. `EMAIL_TAKEN` says nothing about which restaurant the email belongs to.
- **Alternatives:** (a) identity calls catalog over HTTP for each preview. It is a public, unauthenticated endpoint, so every preview would become a cross-service call, and a catalog outage would break invitations. (b) Copy the name into the invitation when it is sent. That is simpler, but a rename would not reach invitations already sent.
- **Why:** this is the pattern already used for table token generations and open sessions. Identity answers on its own, and the name follows renames.
- **Cost:** a rename takes the outbox relay and, in microservices mode, the broker to reach identity, normally well under a second. Between sign-up and catalog's first event, the sign-up value is shown; it is the same name. If identity has no row, `restaurantName` is null (the field is still present). That happens only for a restaurant whose announcement never arrived.
- **Limit found in Phase 6.8, fixed in Phase 8:** a message was dropped if it reached RabbitMQ before the consumer's queue existed. On the first start after the 6.8 upgrade, the start script started every service at once, and catalog sent its 8 announcements before identity had created its queue. The local identity copy stayed empty until the announcements were sent again (see the Phase 6.8 log). Combined mode was never affected: its in-memory bus has every handler from the start.
- **The fix (Phase 8), in the shared messaging layer, for every event:**
  - *Every service declares the whole topology.* `EventSubscriptions.ALL` (in `common`) lists every consumer in the system by name and event. In microservices mode every service declares the exchange and every consumer's queue, dead-letter queue and binding, not only its own. It declares them when the service is ready, and Spring's RabbitAdmin declares them again on every new connection, which always opens before the first publish. So a queue exists before anything is published to it, whichever service starts first. A service whose own consumer is missing from the list refuses to start, and a test checks that the combined app's consumers and the list are exactly the same, so the list cannot drift.
  - *Unroutable messages are detected and kept.* Events are published as mandatory. RabbitMQ returns a message that no queue receives before it confirms it, on the same channel, so the publisher sees the return before `waitForConfirmsOrDie` completes. A returned event declares the topology again and raises `EventUnroutableException`, a kind of `EventBusUnavailableException`. The outbox then keeps the event unpublished, without spending its attempts, and tries it on the next run, in order. With the whole topology declared everywhere, this only happens if the broker lost its topology (for example a queue deleted by hand). The redeclare repairs that, and the next attempt goes through.
  - *Why a bus condition and not a failed attempt:* counting it against the event would park the event after 10 tries (about 10 seconds) and send later events ahead of it. A missing queue is a broker condition that the redeclare repairs, so the event waits, like during a broker outage, and a warning is logged.
  - *Alternatives:* (a) deploy consumers before publishers. That is an operational rule nothing enforces, and it does not cover a deleted queue. (b) An alternate exchange that collects unroutable messages. It keeps them, but someone has to move them back by hand. (c) Declare only one's own queues and retry returns. That works, but an event waits until its consumer's service first starts. With the whole topology declared everywhere, it waits in its queue instead, and the publisher's outbox moves on.
  - *Cost:* every service declares all 34 queues (17 consumers, each with a dead-letter queue), most of which it does not consume. Declaring is idempotent and happens once per connection. Adding a consumer means adding one line to `EventSubscriptions.ALL`, which the start-up check and the test enforce.
- **Tested (Phase 8),** against RabbitMQ installed in WSL. The publishing service starts and publishes before the consuming service has ever started, and the event still arrives. Without the consumer's queue, a publish is reported as unroutable, not silently dropped. An unroutable event stays in a real outbox (embedded PostgreSQL) through more runs than the attempt limit, neither published nor parked, and is delivered once its queue is back. The bus redeclares the topology itself, so the next attempt succeeds. Every service declares every consumer's queue. An unlisted consumer stops start-up. Every event type has at least one consumer. The combined app's consumers equal the list.

### DR-037: Order numbers per restaurant, from a counter row (Phase 6.8)
- **Choice:** every order gets `number`: 1, 2, 3… per restaurant, in placement order. `ordering.order_numbers` holds each restaurant's last number. Step 3 of placement (DR-012) increments it with one `insert … on conflict do update … returning`, just before inserting the order, in the same transaction. The row stays locked until that transaction ends. Concurrent placements at one restaurant therefore take numbers one at a time. A placement that rolls back gives its number back, so numbers have no gaps from failures. A unique constraint on `(restaurant_id, number)` backs this up.
- **Retries:** the number is part of the stored order, so an idempotent retry returns the same number and uses none. A placement finished by a retry after a crash takes its number when it is finally recorded.
- **Where it appears:** every order response (`number`), `OrderPlaced` and `OrderStatusChanged` (`orderNumber`), and so the realtime pushes built from them. The event field is optional and was added without a new event version. An event written before this phase has none (null), and consumers do not need it.
- **Backfill:** ordering migration V8 numbers existing orders per restaurant by creation time (ties broken by order ID, so the result is repeatable) and sets each counter to the restaurant's highest number.
- **Alternatives:** (a) a PostgreSQL sequence per restaurant. Sequences do not roll back, so failed placements would leave gaps, and every new restaurant would need DDL. (b) `max(number) + 1`. Without a lock, concurrent placements get the same number; with a lock, it is the same as the counter row but scans the orders.
- **Cost:** placements at the same restaurant wait for each other only for the end of step 3, a single local transaction; placements at different restaurants do not wait. Load tests in Phase 8 will measure it. A number is unique per restaurant, not globally; the order ID stays the identifier in the API.
- **Tested:** see the Phase 6.8 log.

### DR-038: The CSV preview returns every row (Phase 6.8)
- **Choice:** `POST /api/v1/menu/import/preview` now also returns `rows`: every data row in file order, with the row number, section, name, description, price in paise, veg, available, stock, an `action` and that row's errors. `action` is `CREATE`, `UPDATE` or `UNCHANGED` (the same three outcomes the summary counts), or null for a row with errors. A value that could not be read is null; the row's errors say why. A row with the wrong number of fields has no values. Blank lines are skipped as before, so they have no row. `errors` and `summary` are unchanged, and so are the limits.
- **Alternative:** the frontend parses the file itself to show the rows. That copies the server's validation rules into the browser, where they could drift apart.
- **Why:** the screen shows what will be imported exactly as the server will import it.
- **Cost:** a larger response, bounded by the existing row and size limits. A row's errors appear twice, in `errors` and in the row, so existing clients keep working.
- **Tested:** see the Phase 6.8 log.

### DR-039: Clearing a dish's type with `clearVeg` (Phase 6.8)
- **Choice:** `PUT /api/v1/menu/items/{id}` takes an optional `"clearVeg": true`, which sets the type back to "not stated" (null). `veg` true or false sets it. `veg` absent or null still leaves it unchanged, as before. Sending `veg` with `"clearVeg": true` is refused with `400 VALIDATION_FAILED`.
- **Alternatives:** (a) treat an explicit `"veg": null` as "clear" and an absent field as "leave". JSON can tell them apart, but a record DTO cannot without extra machinery, and existing clients that send `null` would start clearing types. (b) A three-valued `type` field (`VEG`, `NON_VEG`, `NOT_STATED`). That is a second way to say the same thing next to `veg`.
- **Why:** it is explicit and cannot be sent by accident, and existing clients see no change.
- **Tested:** see the Phase 6.8 log.

### DR-040: Orders by time range, with counts per status (Phase 6.8)
- **Choice:** `GET /api/v1/orders` takes optional `from` and `to` (ISO-8601 instants) on the placement time, `from` inclusive and `to` exclusive, together with the existing status and session filters. New `GET /api/v1/orders/counts?from=…&to=…` returns `{from, to, total, byStatus}`, with every status listed (zero if none): one grouped query. Counts ignore the status filter, so every filter tab can show its count. Either bound may be left out. A range where `from` is not before `to`, or a value that is not an instant, gets `400 VALIDATION_FAILED`. Both endpoints are for staff, scoped by the caller's restaurant like every query. Ordering migration V8 adds an index on `(restaurant_id, created_at)`.
- **Time zones:** the server knows only instants. The frontend works out "today" in the browser's time zone and sends its start and end.
- **Alternative:** put the counts in the list response. That changes the shared page format, and counting for every page fetch is wasted work.
- **Tested:** see the Phase 6.8 log.

### DR-041: Where the frontend keeps tokens (Phase 7; for staff, replaced by DR-051 in Phase 9a)
- **Choice:** the staff access token (15 minutes) is kept only in memory. The staff refresh token is kept in `sessionStorage`, so a reload in the same tab stays signed in: the app trades it for a new access token, then restores the user with `GET /api/v1/staff/me`. Closing the tab ends the session. The access token is refreshed a minute before it expires and after any 401, one refresh at a time, and the realtime connection reconnects with the new token. Sign out calls `logout`, which revokes the refresh token on the server. A diner has no refresh token, only a 3-hour diner token: it is kept in `sessionStorage` under the table's QR token, so a reload keeps the diner at the table without a new email code.
- **Alternatives:** (a) an httpOnly cookie for the refresh token. This is the safest option against script injection, but the API returns refresh tokens in the JSON body and has no cookie support, and this phase does not change the backend. (b) `localStorage`. It survives closing the browser, so a stolen token works for longer, and every tab shares one session. Not used. (c) Memory only. Every reload would sign staff out and send diners back to the email code (rate-limited), which is not workable on phones.
- **Why:** of the options the current API allows, `sessionStorage` keeps the token for the tab's lifetime only and is not shared with other tabs.
- **Cost:** a script running on the page (an XSS flaw) could read the stored token. Defences: React escapes all output, the app renders no HTML strings, the frontend has no third-party scripts, refresh tokens rotate on every use, and the backend revokes the whole login if an old one is replayed. Moving the refresh token to an httpOnly cookie is the better design, and needs a backend change; it is recorded for a later phase.

### DR-042: The frontend's place and tooling (Phase 7)
- **Choice:** the brief does not say where the frontend goes. It is in `frontend/` at the repo root: React, TypeScript and Vite, with TanStack Query for server state, `@stomp/stompjs` for live updates, Vitest and Playwright. Node 24 is pinned in `.nvmrc` and in `package.json` `engines`. There are no other libraries: no UI kit, CSS framework or router extras. Styles are copied from `docs/ui/screens/` (the screens use inline styles), with the design tokens as CSS variables in `src/styles.css`.
- **Development:** `npm run dev` serves the app on port 5173 and proxies `/api` and `/ws` to the combined app (`TABLETAP_BACKEND`, default `http://localhost:8080`), so the browser sees one origin. A deployed build calls the API on its own origin as well, through Vercel (DR-052, which replaced `VITE_API_URL` in Phase 9a). The dev server polls for file changes, because change events from a Windows drive (`/mnt/c`) do not reach WSL.
- **Fonts:** Cormorant Garamond and Inter load from Google Fonts, as the screens do. The backend's security headers apply to API responses only, and the frontend sets no Content-Security-Policy that would block them.
- **QR codes** come from the backend: each image is fetched with the access token and shown from memory, and none is generated in the browser.
- **Look check:** `tools/look-check.mjs` screenshots each built screen next to its design file at the artboard size in the design's HTML comment. During the check, the app's API answers are stubbed with the designs' own sample data, so the two images show the same content. The screenshots go to `frontend/screenshots/`, which is not committed. The real API is exercised by the Playwright flows.

### DR-043: The diner menu's dark mode follows the phone's setting (Phase 7, decided after review)
- **Choice:** the diner menu is dark when the phone asks for a dark colour scheme (`prefers-color-scheme: dark`) and light otherwise. There is no switch on the diner screens. The kitchen display keeps its own light-mode switch.
- **Why:** the design draws a dark menu but no switch for it. Following the phone needs no extra control, and diners already chose a scheme for their phone.
- **Decided by:** the owner, when approving Phase 7. `docs/ui/UI-SPEC.md` says so.

### DR-044: Saving a dish is one request and one transaction (Phase 8)
- **Choice:** `PUT /api/v1/menu/items/{id}/full` (owner only) saves the dish form in one transaction: the details, the type (`veg`, or `clearVeg` to set it back to not stated, never both), the availability switch and, when `updateStock` is true, the stock (`stock: null` stops tracking it). Either all of it is saved or none of it is. The existing endpoints for details, availability and stock stay as they were. The owner's dish form uses the new one.
- **Stock is sent only when changed:** without `updateStock`, the stock is left as it is, so portions reserved by orders while the form was open are not overwritten. A `stock` without `updateStock` is refused (`400 VALIDATION_FAILED`) rather than silently ignored.
- **Events:** the dish's orderability is compared at the start and at the end of the whole change. `ItemAvailabilityChanged` is written once, in the same transaction, only if it differs. The reason is `MANUAL` when the owner flipped the switch; otherwise it is `SOLD_OUT` or `RESTOCKED` from the stock. Switching a dish off while restocking it therefore sends nothing, because diners could not order it before or after.
- **Alternatives:** (a) keep three requests (Phase 7). A failure part-way left a half-saved dish, for example new details with the old stock. (b) Make `PUT /items/{id}` accept availability and stock too. That changes what an existing endpoint does: its callers and tests rely on it never touching stock.
- **Tested:** all fields saved together. Stock kept unless `updateStock`, and `null` stops tracking it. `clearVeg` clears the type, and `veg` with `clearVeg` is refused without changing anything. A failure at the last step (writing the event, forced by a test-only database trigger) leaves the details, switch, stock and menu version as they were. Exactly one event per real change of orderability, with the right reason. Another restaurant's owner, or a section of another restaurant, gets 404. Kitchen gets 403, and no token gets 401. The owner Playwright flow edits a dish through it.

### DR-045: The refresh token moves to an httpOnly cookie in Phase 9 (decided after Phase 7 review; done in Phase 9a, DR-051)
- **Decision:** DR-041 (the refresh token kept in `sessionStorage`) stays as it is for now. In Phase 9, when the frontend and backend are deployed on their real origins, the refresh token moves to an httpOnly, Secure, SameSite cookie set by the backend, and the frontend stops handling it.
- **Why later:** the cookie's attributes and CORS settings depend on the deployed origins (Vercel and Render), which are chosen in Phase 9.
- **Decided by:** the owner, when approving Phase 7.

### DR-046: Tracing with Micrometer Tracing and OpenTelemetry, exported to Jaeger only when turned on (Phase 8)
- **Choice:** every service and the combined app use Micrometer Tracing with the OpenTelemetry bridge (`spring-boot-starter-opentelemetry`, in the Spring Boot BOM).
  - *Propagation:* traces are always created and propagated with W3C `traceparent`, through the gateway, the services' HTTP clients and the incoming requests.
  - *One trace ID everywhere:* it is in every log line, in `X-Trace-Id`, and in `traceId` in every error body, the gateway's own errors included. A request that arrives with a `traceparent` keeps its trace ID.
  - *Export:* spans go to an OTLP endpoint (Jaeger) only when `TRACING_EXPORT_ENABLED=true`. The microservices start script turns it on and starts Jaeger. Combined mode and the tests leave it off.
  - *Sampling:* 100% (`TRACING_SAMPLING_PROBABILITY`), a default chosen for a small app, not a measurement.
- **Jaeger:** v2.23.0 from its official release, with checksums verified, installed under `~/.local` without root (`scripts/install-observability-tools.sh`). It runs all-in-one with in-memory storage and every listener on 127.0.0.1 (`scripts/observability/jaeger-local.yaml`).
- **Alternatives:**
  - (a) The OpenTelemetry Java agent. It instruments more automatically, but it is a separate agent outside the brief's list, and it bypasses Spring's observation API, which the metrics already use.
  - (b) Zipkin. Jaeger is the brief's choice.
  - (c) Export always on. Found in this phase: with no collector listening, the exporter's retries and full queues took CPU from the app under load and logged errors. Export is opt-in, and a test proves no exporter exists when it is off.
- **Limit (removed in Phase 8.6 by DR-050):** a trace ended at the outbox. An event is relayed later, from another thread, so its consumers started new traces.
- **Cost:** spans are kept in memory by Jaeger and lost when it stops. That is enough for a local demonstration. A deployment would point `OTEL_EXPORTER_OTLP_TRACES_ENDPOINT` at a hosted collector.
- **Tested:**
  - A `traceparent` is continued in `X-Trace-Id` and the error body.
  - Each request without one gets its own ID.
  - Log lines carry the request's trace ID.
  - No exporter exists when export is off.
  - The gateway sends the same trace on to the service, with its own span as the parent, and its own errors name that trace.
  - On the microservices stack (Phase 8 log), Jaeger received spans from all six services. One order placement is one trace: the gateway, ordering-service, and catalog-service's stock reservation called by ordering.

### DR-047: Metrics at `/actuator/prometheus`, behind a scrape token; no Prometheus or Grafana in the project (Phase 8, owner decision)
- **Choice:** every service, the gateway and the combined app expose Micrometer metrics in Prometheus text format at `/actuator/prometheus`.
  - *What is exposed:* HTTP server latency histograms (so percentiles can be computed across instances), HTTP client calls between services, JVM, process CPU, HikariCP and the RabbitMQ client. Every series is tagged with `application`. The app's own cache interface publishes no metrics.
  - *Who can read it:* only a request carrying the scrape token, `Authorization: Bearer <METRICS_TOKEN>` (at least 32 characters). User tokens are not accepted. With no token configured, nothing can read the metrics.
  - *Placement in the security chains:* in the services, the endpoint has its own security chain, ahead of the API chain. In the gateway, a filter checks the token and the JWT check skips this path. The gateway never routes `/actuator/**` to services.
- **No Prometheus or Grafana:** the owner decided not to add either. How someone would scrape and graph the metrics is documented in "Observability" above.
- **Alternatives:**
  - (a) Leave the endpoint open, as many examples do. Metrics name endpoints and show traffic, so they are not public.
  - (b) Push with OTLP metrics. That needs a collector, and Prometheus's pull model is what the brief names.
  - (c) Reuse the internal service token. One leaked secret would then open both the internal APIs and the metrics; separate tokens can be rotated separately.
- **Tested:** no token, a wrong token or a user's token gets 401; the scrape token gets the Prometheus text with request histograms tagged by application. This holds for the combined app and for the gateway. On the microservices stack, each service's endpoint was read with the token (Phase 8 log).

### DR-048: JSON logs in Elastic Common Schema everywhere, with the trace ID (Phase 8)
- **Choice:** every app writes one JSON object per line to the console, in Spring Boot's built-in structured logging (`logging.structured.format.console: ecs`).
  - *Fields:* timestamp, level, logger, thread, service name and message.
  - *Trace fields:* during a request, also the trace and span IDs, which Micrometer Tracing puts in the logging context.
  - *Scope:* this is now the default in every profile, not only `prod`.
- **Alternatives:**
  - (a) A JSON encoder library such as logstash-logback-encoder. That is an extra dependency for what Boot does itself.
  - (b) Plain text locally and JSON in production. Then local logs could not be searched with the same tools, and trace IDs would be easy to miss.
- **Cost:** console logs are harder to read by eye; `jq` helps. The test and demo helpers that read emails from the log still work, because they search the raw text.
- **Tested:** a warning logged inside a request is one JSON object with level, service name and that request's trace ID (`ObservabilityTest`).

### DR-049: Processed-event records are deleted after 7 days, in small batches (Phase 8.6, owner decision)
- **Choice:**
  - Every app runs a clean-up of the `processed_events` records its consumers keep (`ProcessedEventsCleanup` in `common`). It covers every module schema the app holds: all five in combined mode, one per service in microservices mode.
  - It runs every hour (`tabletap.processed-events.interval`) and deletes records older than the retention window (`tabletap.processed-events.retention`, default 7 days, at least 1 day). The age is measured on the database's clock, which also stamps the records.
  - It deletes oldest first, at most 1,000 rows per statement (`batch-size`). Each statement is its own short transaction, so the table is never locked for long and consumers keep inserting in between.
  - Each module has a migration adding an index on `processed_at`, so a batch is found without scanning the table.
- **Why 7 days is safe:** a record only has to outlast the time in which the same event can arrive again after it was handled. That time, from the current settings:

| Source of a repeat delivery | How late it can come |
|---|---|
| In-memory bus retries (combined mode) | 4 attempts, 0.2 s, 0.4 s, 0.8 s apart: about 1.4 s |
| RabbitMQ consumer retries | 4 attempts, 0.5 s, 1 s, 2 s apart: about 3.5 s (at the allowed maximum of 20 attempts and 10 s between them, under 3 minutes) |
| The outbox publishes again because the transaction that marks an event published did not commit | The next relay run (1 s), or as soon as the database is back |
| RabbitMQ redelivers a message that was handled but not yet acknowledged (the consumer stopped between commit and acknowledgement) | When that consumer's service is running again |

  - *Failed handlings:* a handling that fails records nothing. Failed, dead-lettered or parked events can therefore be replayed at any age without being mistaken for duplicates.
  - *Margin:* the automatic sources above take seconds to minutes. Seven days is several orders of magnitude longer.
  - *When a duplicate could slip through:* only in an outage longer than 7 days in the middle of a hand-off (a service or its database down for over a week at that exact moment), or a manual replay of a message that had already been handled successfully. Operators replaying messages by hand should do it within the window. The minimum of one day stops the window from being set short enough to matter.
- **Alternatives:**
  - (a) Keep the records forever. At the estimated scale (section 2), that is one row per event per consumer, growing without end.
  - (b) Partition the table by day and drop old partitions. Cheaper deletes, but more schema machinery than this load needs.
  - (c) One `DELETE` of everything old. It could hold locks and produce a large transaction after a long pause.
- **Tested:**
  - Records older than the window are deleted in batches (25 rows in batches of 10) and recent ones kept.
  - A duplicate arriving inside the window is still ignored after a clean-up, both in the unit test and in the app.
  - The app's clean-up covers all five module schemas, and each has the index.
  - A retention under one day is refused at startup.

### DR-050: Events carry the trace of the request that caused them (Phase 8.6, owner decision)
- **Choice:**
  - *Writing:* when an event is written to the outbox, the current W3C trace context is stored in its envelope as `traceparent`, an optional field, so envelopes without it stay valid.
  - *Handling:* both event buses (in-memory in combined mode, RabbitMQ in microservices mode) run each handler inside a consumer span, `event <type> <consumer>`. That span continues the event's trace.
  - *Result:* the handler's log lines, its database and HTTP calls, and the events it writes in turn all carry the trace of the original request. One order placement is one trace, from the gateway through ordering and catalog to realtime's push.
  - *Without a stored context:* an event that carries none (written before this change, or by a background job outside any request) starts a new trace.
  - *Where it lives:* `EventTracing` in `common`, with Micrometer Tracing's `Tracer` and `Propagator`. It is off when an app has no tracer.
- **This replaces the limit in DR-046.** There, a trace ended at the outbox.
- **Alternatives:**
  - (a) An AMQP message header. It would work only in microservices mode; the envelope works in both modes, and the outbox keeps it with the event.
  - (b) Span links instead of parent and child. More precise for fan-out, but Jaeger shows linked spans as separate traces, which is what this change removes.
- **Cost:**
  - A trace now spans everything an order causes, so it stays open as long as the slowest consumer.
  - An event handled after a long outage still joins its original trace, possibly hours later.
  - A `traceparent` reveals only random trace and span IDs.
- **Tested:**
  - In combined mode, an order placed with a given trace produces an `OrderPlaced` event carrying that trace, handled in it.
  - A kitchen rejection's trace appears in the log line written by catalog's stock-release handler.
  - A request without an incoming trace passes its own trace on.
  - In microservices mode, checked in Jaeger (Phase 8.6 log).

### DR-051: The staff refresh token is an HttpOnly cookie on the frontend's own domain (Phase 9a, owner decision; replaces DR-001 and, for staff, DR-041)
- **Choice:**
  - *Setting the cookie:* sign-up, login, invitation accept and refresh set the refresh token as `tabletap_refresh`, with these flags:
    - `HttpOnly`: no script can read it.
    - `Secure`.
    - `SameSite=Strict`.
    - `Path=/api/v1/auth`: the browser sends it only to the auth endpoints.
    - `Max-Age` = the refresh token's lifetime (14 days).
  - *Rotation and logout:* refresh rotates it. Logout revokes the whole login and clears it. A refused refresh also clears it.
  - *Response bodies:* the token is no longer in any response body. Refresh and logout no longer read one from the request body either.
  - *Access token:* unchanged. It stays in memory only and travels as a `Bearer` header.
  - *Diners:* also unchanged. They have no refresh token, only the 3-hour diner token in `sessionStorage` (DR-041).
- **How the cookie stays first-party:**
  - The frontend and backend are on different sites (Vercel and Render).
  - The browser reaches the API through the frontend's own domain: Vercel rewrites `/api/*` to Render (DR-052). The cookie therefore belongs to the frontend's domain, and `SameSite=Strict` holds.
  - This removes DR-001's reason for avoiding cookies: a cross-site cookie would have needed `SameSite=None`.
- **CSRF:**
  - Refresh and logout also require an `X-Requested-With` header, any non-empty value. Otherwise they answer `403 CSRF_HEADER_REQUIRED` and touch nothing.
  - A page on another site cannot add a custom header without a CORS preflight. The backend's CORS rules don't allow this header, and the browser calls the API same-origin anyway.
  - Together with `SameSite=Strict`, a forged request carries either no cookie or no header.
- **Frontend:**
  - *Signed-in hint:* `staffAuth` no longer stores any token. `localStorage` keeps only a "signed in before" hint, so a page tries a refresh only when one can work; diners and visitors never call it. The hint is worthless without the cookie.
  - *Refreshes across tabs:* tabs now share one login, because the cookie is per browser. They refresh one at a time through the browser's Web Locks API, because two parallel refreshes would look like a replayed token and revoke the login (DR-001's theft detection).
  - *Lifetime:* closing the tab no longer signs staff out. The cookie lasts as long as the refresh token. This suits kitchen and waiter tablets that stay signed in.
- **Alternatives:**
  - (a) Keep `sessionStorage` (DR-041). A script injection could read the token.
  - (b) A cookie straight from Render's domain. That is third-party, needing `SameSite=None`, which browsers increasingly block.
  - (c) The `Origin` header instead of a custom header. It is absent on some same-origin requests, and checking it would depend on the proxy.
- **Breaking change:** the `refreshToken` field is gone from the auth responses. The repo's only client is the frontend, so nothing else needed changing.
- **Tested:**
  - `RefreshCookieTest` (6 tests):
    - sign-up, login and accept set the cookie with every flag, and no body contains the token;
    - refresh works with the cookie and the header, and rotates the cookie;
    - without the cookie, refresh fails, even when the old body field is sent;
    - without the header, refresh and logout are refused and change nothing;
    - logout clears the cookie and revokes the token;
    - a refused refresh clears the cookie.
  - The existing auth tests (rotation, theft detection, concurrency, deactivation) now use the cookie.
  - In Chromium, the Playwright flow `staff-session.spec.ts` shows:
    - the cookie's flags;
    - no script can see it;
    - a reload refreshes with the header and rotates it;
    - signing out removes it.

### DR-052: The frontend on Vercel: `/api` through a rewrite, the WebSocket direct to Render (Phase 9a)
- **Choice:**
  - *Config file:* `frontend/vercel.json` sets the Vite build (`npm ci`, `npm run build:vercel`, `dist`).
  - *Routing:*
    1. `/api/(.*)` goes to `https://<render host>/api/$1`. Since Phase 9a.1 this is a `routes` entry rather than a rewrite, so it can also set the trusted-proxy header (DR-056).
    2. Then the single-page-app fallback: `/(.*)` to `/index.html`, so deep links like `/invite?token=…` and `/t/<token>` work. Vercel serves real files before rewrites, so the built assets are unaffected.
  - *Security headers:* static responses get `nosniff`, `X-Frame-Options: DENY` and `Referrer-Policy: no-referrer`. Built assets are cached as immutable.
  - *Frontend code:* the app calls the API on its own origin. It opens the WebSocket at `VITE_WS_URL`, Render directly, authorised with the access token as before. `VITE_API_URL` is gone.
- **What Vercel's documentation says** (read 2026-12-24, rewrites and limits pages):
  - Rewrites to external origins are supported and forward the request.
  - They wait at most 120 seconds.
  - They honour the origin's `Cache-Control` headers, which is on by default for new projects. The backend sends `no-store` on every API response, and `KeepAliveTest` checks this, so nothing is cached.
  - The visitor's IP is forwarded in `X-Forwarded-For` and `X-Real-IP`.
  - The first matching rewrite wins.
  - Files win over rewrites.
  - `vercel.json` has no environment variables in rewrite destinations. A `vercel.ts` file could have them, but it needs a package outside the approved stack.
- **Not stated in the documentation, so checked after the first deploy (DEPLOY.md step 4):**
  - whether `Set-Cookie` passes through external rewrites unchanged;
  - WebSocket support through rewrites. Not relied on: the WebSocket goes direct.
- **The backend address in two places:** the Render host is written once in `vercel.json` (a placeholder until deployment) and once in `VITE_WS_URL`. The Vercel build runs `tools/check-deploy-config.mjs` first. It refuses to build if:
  - the placeholder is still there;
  - `VITE_WS_URL` is missing or not `wss://`;
  - the two hosts differ;
  - the `/api` rewrite is not ahead of the fallback.

  A guessed `onrender.com` name in the repo could have sent passwords to someone else's service, hence the placeholder.
- **Tested:** Vitest tests (4) on the check and on the committed `vercel.json`, and 3 on the addresses the app uses. The rewrite itself only runs on Vercel.
- **Cost:**
  - Every API call makes one more hop, through Vercel.
  - The per-IP rate limits may see Vercel's addresses instead of visitors' (DEPLOY.md section 4: open point).

### DR-053: Production profile, startup check and the Render image (Phase 9a)
- **Configuration from the environment only:**
  - `combined,prod` reads every value from environment variables (DEPLOY.md lists them).
  - `ProductionSettingsCheck`, run before anything starts, refuses to start and names every problem at once if:
    - a required variable is missing;
    - `DB_URL` does not require SSL;
    - the CORS origin is not an exact `https://` origin;
    - the frontend URL is not `https://`;
    - the metrics token is under 32 characters;
    - a development helper is on (throwaway keys, the console email sender that logs sign-in codes, trace export, API docs).

    It reads values the way the app binds them, so relaxed names like `TABLETAP_IDENTITY_DEVSECRETS` are caught too.
- **Database:**
  - Neon's direct connection with SSL, and a pool of 5 connections.
  - Hikari waits up to 10 s for a connection, which leaves time for Neon to wake a suspended compute.
  - Connections above the minimum of one close after 5 idle minutes.
  - The size is a choice for one instance with 0.1 CPU, not a measurement. Neon's smallest compute allows about 105 direct connections.
- **Migrations:** Flyway runs for every module at each startup, before JPA and before the app takes traffic. This was already the case. Neon recommends a direct connection for migrations, and its pooler does not support the session-level advisory locks Flyway uses, so the app does not use the pooled host.
- **Image:**
  - A root `Dockerfile`: a multi-stage build with the Maven wrapper, a JRE runtime image, a non-root user and `SPRING_PROFILES_ACTIVE=combined,prod`.
  - Render sets `PORT`, which the app already reads.
  - The health check path is `/actuator/health/readiness`.
  - `.dockerignore` keeps `.env*`, logs, keys, the frontend and the docs out of the build.
- **Memory, for a 512 MB instance:**
  - *JVM limits:* serial collector, heap 128–224 MB, metaspace up to 160 MB, compiled code 64 MB, 512 KB thread stacks, direct buffers 32 MB. Out of memory exits the process, so Render restarts it. Tomcat is limited to 50 threads.
  - *Measured on this laptop,* with exactly these flags and the JVM limited to one processor, running the five Playwright flows:
    - resident memory peaked at 397 MB, sampled every second;
    - the app was ready 20 s after starting.

    That is not Render. Its 0.1 CPU will start much more slowly, and the startup time there is not measured.
  - *How the cap was chosen:* the first attempt, with a 256 MB heap cap on all 12 cores, peaked at 464 MB. Native memory tracking then showed 142 MB of heap in use, so the cap went down to 224 MB.
- **CI:**
  - The developer machine has no Docker, so GitHub Actions builds the image. It checks that the image refuses to start in production without its settings, and that it starts with 512 MB of memory and answers the health check and `/keepalive` (job `backend-image`).
  - That job runs with the local profile, because the CI database has no SSL.
  - It has not run yet, because nothing is pushed.
- **Alternatives:**
  - (a) Buildpacks instead of a Dockerfile. The brief names a Dockerfile.
  - (b) Percentage-based JVM memory. It is harder to reason about against a fixed 512 MB, and it can't be reproduced outside a container.

### DR-054: A tiny keep-alive endpoint, and what keeping the app awake costs (Phase 9a)
- **Choice:**
  - `GET /keepalive` answers `ok` (2 bytes, `text/plain`, `no-store`).
  - It needs no token, touches no database, reveals nothing, and is hidden from the API docs.
  - An external cron pings Render directly every 10 minutes, since Render's free service sleeps after 15 minutes without traffic.
- **Why not the health endpoint:**
  - Readiness also answers without a token. But the brief asked for an endpoint whose answer stays a few bytes, whatever health details are added later.
  - The keep-alive endpoint also keeps a cron service's checks out of health monitoring.
- **Cost, from the providers' documentation (not measured):**
  - Neon's free plan has 100 CU-hours a month. A 0.25 CU compute that never sleeps uses about 186 of them.
  - The app's timers (outbox backstop every second, abandoned-placement sweep every minute) keep the database busy while the app is awake.
  - A 24-hour keep-alive would therefore very likely exhaust Neon's free compute around mid-month.
  - DEPLOY.md section 4 lists the options. The schedule is the owner's decision.
  - *Resolved in Phase 9a.1 by DR-055:* the timers no longer touch the database while the app is idle, so a 24-hour ping keeps Render awake without keeping Neon awake.
- **Tested:** `KeepAliveTest` covers the answer, the missing token, the content type and `no-store`. It also checks that API responses, login included, are `no-store`, so Vercel's rewrite cannot cache them.

### DR-055: Background jobs leave the database alone while the app is idle (Phase 9a.1, owner decision)
- **Problem:** Render's free service sleeps after 15 minutes without traffic, so the app is kept awake by a keep-alive ping. Its timers then queried the database around the clock: the outbox fallback every second, the abandoned-placement sweep every minute, and the processed-events clean-up every hour. Neon never had 5 quiet minutes, so it never scaled to zero, and its free 100 CU-hours would run out around mid-month (DR-054).
- **Choice (combined mode):** one process holds every module, so it knows when it has written anything. Each job now touches the database only when there can be work:
  - *Outbox fallback.*
    - **Interval:** `tabletap.outbox.poll-interval`, set to 10 minutes in combined mode (`TABLETAP_OUTBOX_POLL_INTERVAL`).
    - **When it queries:** with `poll-when-idle` off, the check runs only if this process committed an event since the relay's last run, the last run left events unpublished (a failure, or the bus unavailable), or the app has just started (events committed before a crash).
    - **Unchanged:** events still go out right after their commit.
    - **Retries:** events a run left behind are retried after 1 s, 2 s, 4 s and so on, up to the 10-minute interval, so a failure is never retried later than the fallback window.
  - *Published-outbox clean-up:* now at most every 10 minutes, and only during a relay run that happens anyway. Rows past the 1-hour retention may stay longer while idle, which is harmless.
  - *Abandoned-placement sweep:*
    - **When it queries:** with `tabletap.ordering.sweep-when-idle` off, only within `abandon-after` (5 minutes) plus two sweep intervals of this process's last placement activity (a claim, completion, rejection or release) or of its start.
    - **Why that window is enough:** an unfinished placement can only come of age `abandon-after` after such a moment, so every one is still found.
    - **Finished idempotency keys:** they are forgotten during those sweeps. While idle they are kept longer, which a client cannot notice.
  - *Processed-events clean-up:* runs only if this process recorded a handled event since its last run, or has just started. With no new records nothing new can expire. Records that come of age while the app is idle are deleted at the next run after new activity, which only makes duplicate detection more conservative. A failed run tries again at the next check.
  - *Connection pool (production):* `minimum-idle 0`, and an unused connection closes after one minute. An idle app holds no connection, whatever Neon counts as activity.
  - *Health and keep-alive:* readiness and `/keepalive` never touch the database (tested).
- **Microservices mode:**
  - *Outbox and sweep keep polling as before* (`poll-when-idle` and `sweep-when-idle` default to true). Several instances of a service can share a database, and one instance cannot see what another wrote: an event left by a crashed instance, or a placement it abandoned, would wait for that instance to restart. Polling stays safe, and microservices mode runs only locally.
  - *The processed-events rule applies in both modes.* Skipping a clean-up only keeps records longer, which is always safe.
- **Correctness:**
  - *Events:* none is lost. Every append either wakes the relay at commit, or, after a crash, is relayed by the startup run. Every failure keeps `workLeft` set until a run gets through. Delay after a failure is at most the 10-minute fallback; in practice the first retries come after seconds.
  - *Abandoned placements:* still cleaned within `abandon-after` plus a sweep interval, as before.
- **Tested:**
  - `OutboxRelayTest` (4 new):
    - an idle check takes no connection;
    - an append makes the check run;
    - an event whose immediate relay and first retry failed is delivered, with 2 attempts recorded, after which the relay is idle again;
    - events committed before a start are relayed at start.
  - `ProcessedEventsTest` (1 new): the clean-up skips the database until a new record is written.
  - `IdleDatabaseTest`, the combined app with timers shortened to 200 ms and every connection counted:
    - for 3 seconds of idle, with the health check and keep-alive called every 250 ms, no connection is taken;
    - after activity, an order whose immediate relay is made to fail is delivered by the fallback (attempts = 1);
    - a dead placement is abandoned by the sweeper;
    - an expired processed-event record is deleted;
    - then the app is idle again with no connection.
- **Estimate, not measured** (DEPLOY.md section 4): Neon is awake while the app is used, plus about 7 minutes of sweeps and its own 5 minutes before suspending, plus one short wake at the next hourly clean-up. A day with 12 busy hours would use about 12.3 compute-hours of 0.25 CU, about 380 a month against the 400 the free plan allows. Lighter use leaves a wide margin. The real figure is to be checked on Neon's usage page after the first week.
- **Alternatives:**
  - (a) Only lengthening the timers by configuration. The sweep must still run within minutes of an order, and a long outbox fallback would delay a failed event's retry by as long.
  - (b) PostgreSQL `LISTEN`/`NOTIFY` instead of polling. Neon's pooled connections do not support it, and it would hold a connection open, which keeps Neon awake.
  - (c) Pausing the keep-alive at night. It needs an external schedule, and the first visitor of the day waits a minute for Render.

### DR-056: Visitors' addresses from a forwarded header, only with the proxy's secret, prepared but off (Phase 9a.1, owner decision)
- **Problem:** every API call reaches Render through Vercel (DR-052), so the backend likely sees Vercel's addresses. Per-IP rate limits (sign-up, login, diner codes, table look-ups) would then be shared by all visitors. A forwarded header on its own proves nothing, because anyone can call Render directly and send one.
- **Choice:**
  - *Backend:* `TrustedProxyFilter` (in `common`, first in the filter chain). It is off unless `TRUSTED_PROXY_SECRET` is set. When set, a request whose `X-TableTap-Proxy-Secret` matches, compared in constant time, gets its address from `TRUSTED_PROXY_CLIENT_IP_HEADER` (default `X-Real-IP`), if that header holds exactly one IPv4 or IPv6 address. Every other request keeps the address the server sees.
  - *The secret stays private:* the header is hidden from the rest of the app (`getHeader`, `getHeaders`, `getHeaderNames`), so it cannot reach a log or a response.
  - *Secret rules:* at least 32 characters, and it must not start with `$`. That second rule means an unexpanded Vercel placeholder can never match. Both the filter and the production startup check enforce them.
  - *Debug logging:* logging for `com.tabletap.common.web` at DEBUG logs, per request, the address seen, the forwarded headers, whether the secret was absent, valid or invalid, and the address used. It never logs the secret. This is for the first-deploy header check, and is switched off again after it, because addresses are personal data.
- **Vercel:** its documentation (rewrites page and `vercel.json` reference, read 2026-12-24) describes setting a request header on requests sent to an external origin. It uses a `routes` entry with a `request.headers` `set` transform whose value is `$VAR`, the variable listed in the transform's `env` allow-list, and it notes that `set` replaces any value the visitor sent.
  - `frontend/vercel.json` therefore routes `/api/(.*)` with that transform. The single-page-app fallback stays a rewrite; the documentation allows `routes` alongside `rewrites` and `headers`.
  - *Unset variable:* the documentation says Vercel then sends the literal `$TRUSTED_PROXY_SECRET`, which the backend refuses. Until both sides have the secret, nothing changes.
  - *Routing Middleware alternative:* it would need `@vercel/functions` to forward with changed headers, a package outside the stack, so it was not used.
  - *Build check:* the Vercel build check now requires the `/api` route with this transform, and refuses a second `/api` rewrite that would bypass it.
- **Not yet known, so checked before switching on** (DEPLOY.md step 6):
  - Vercel's documentation does not say whether it replaces a client-supplied `X-Real-IP`. The check sends a forged one through Vercel and reads the debug line.
  - It also does not say whether query strings survive a `routes` destination. That is checked in step 4.
- **Microservices mode:** the gateway is not behind Vercel and keeps its own client-address handling. The filter is present in the services but off.
- **Tested:**
  - `TrustedProxyFilterTest` (6):
    - with the variable unset, nothing changes, even with both headers;
    - a forged forwarded header without the secret, or with a wrong or truncated one, is ignored;
    - with the right secret, the forwarded IPv4 or IPv6 address is used;
    - a missing, listed, malformed or out-of-range address keeps the server's;
    - the secret header is invisible to the app;
    - a short or `$`-prefixed secret is refused.
  - `TrustedProxyWiringTest`: the filter is in the app and off.
  - `ProductionSettingsCheckTest`: the secret is optional, but must be strong when set.
  - Vitest: the committed `vercel.json` has the route and transform, and a missing transform or a bypassing rewrite is refused.
- **Alternatives:**
  - (a) Trust `X-Forwarded-For` from anyone. Spoofable by direct callers.
  - (b) An allow-list of Vercel's IP addresses. They are not published as a stable list.
  - (c) Leave per-IP limits on Vercel's addresses. This stays the behaviour until step 6 is done.
