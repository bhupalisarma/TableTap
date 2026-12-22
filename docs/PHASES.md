# Phase log

## Phase 2: Catalog (approved 2026-12-22)

### Built
- **Restaurants:** created from identity's `RestaurantRegistered` event by an idempotent consumer. Staff can read their restaurant and owners can rename it. For a moment after sign-up the endpoints answer `409 RESTAURANT_NOT_READY` (DR-010).
- **Tables:**
  - The owner can add, relabel and remove tables. Labels are unique per restaurant, ignoring case, among active tables.
  - Each table has a QR token of 128 random bits. Rotation makes the old printed codes stop working at once, and removing a table does the same.
  - QR codes are served as PNGs (ZXing core, written with the JDK's ImageIO), encoding `<FRONTEND_BASE_URL>/t/<token>`; a test decodes them.
  - Waiters and kitchen staff can list tables but never see the tokens.
  - A rate-limited public lookup gives the restaurant name and table label for the QR landing page.
- **`TableDirectory` is implemented,** so diner sign-in works end to end. The Phase 1 stub and its 503 path in the running app are gone, and the identity tests now use real tables.
- **Menu:**
  - Sections (only empty ones can be removed) and items with prices in paise. Names are unique per restaurant, ignoring case.
  - The owner can switch an item on or off and remove items; removed items are archived, so orders that reference them keep their meaning.
  - Item details, availability and stock are separate endpoints, so editing one can never overwrite another.
- **Stock:**
  - Optional per item. The owner can set it, adjust it relatively (safe while orders come in), or stop tracking it.
  - The `catalog.api.StockReservations` contract (DR-007) is for ordering in Phase 3. Reservation is atomic and all or nothing, safe under concurrency, idempotent per reservation ID, and has an idempotent release.
- **Availability events:** `ItemAvailabilityChanged` (reasons MANUAL, SOLD_OUT, RESTOCKED, REMOVED) is published through catalog's outbox (DR-008). It fires only when orderability actually changes.
- **Diner menu:** `GET /api/v1/menu`, for diners and staff. It is cached in Caffeine under keys that include the menu version, so a change is visible on the next read (DR-006). It shows whether each item can be ordered, never stock counts, and hides empty sections.
- **Tests:** 201 in total, all passing without Docker.
  - Integration tests cover tables and QR codes, the menu and caching, stock reservations, and tenant isolation for every catalog endpoint group, plus reservations across restaurants.
  - Stock reservation tests cover: 40 parallel orders on 10 portions, idempotent duplicates in parallel, all or nothing, no deadlocks, owner edits during orders, and release and restock.
  - Unit tests cover the orderability rule, token format, QR sizes, and frontend URL validation.

### Decisions
Recorded in `docs/DESIGN.md`:
- DR-006: menu cache invalidated by version.
- DR-007: stock reserved through a catalog contract.
- DR-008: catalog uses the outbox too.
- DR-009: QR tokens stored in plaintext.
- DR-010: the restaurant appears in catalog shortly after sign-up.

Also:
- **Identity's outbox injection** is now explicit (`@Qualifier`), not matched by parameter name, since there are two outboxes.
- **Menu editing is owner-only,** except availability (see the approval note below).
- **Existing diner tokens survive a QR rotation** (until their 3 h expiry). Table sessions in Phase 3 decide who may still order.

### Deviations from the brief (for approval)
1. The outbox is also used in catalog, which the brief lists only for ordering and identity (DR-008).
2. The catalog side of stock reservation is built in Phase 2, not Phase 3, because stock lives in catalog. Phase 3 wires ordering to it.
3. A public, rate-limited endpoint `GET /api/v1/public/tables/{token}` was added for the QR landing page. It isn't in the brief's flows but supports flow 1 ("scan → /t/{tableToken}").

Approval: deviations 1–3 and DR-006 to DR-010 were approved, with one addition made before the commit: KITCHEN staff may switch an item's availability (sold out / back on), and nothing else on the menu. `KitchenAvailabilityTest` proves the kitchen can toggle availability, gets 403 on details, price, stock, removal and sections, and can't reach another restaurant's items; waiters and diners can't toggle at all.


## Phase 1: Identity (approved 2026-12-22)

Agreed before starting:
- Diner OTP is built against a catalog contract (`catalog.api.TableDirectory`). Tests use a stub, and the running app answers `503 DINER_SIGNIN_UNAVAILABLE` until Phase 2 implements the lookup.
- Sign-up assigns the restaurant ID and publishes a new `RestaurantRegistered` event; catalog creates the restaurant record from it in Phase 2.

### Built
- **Owner sign-up and login.** Email and password; emails are normalised and unique across the platform. Passwords are hashed with BCrypt (cost 12), and must be 10 to 64 characters and at most 72 bytes, since BCrypt ignores anything beyond 72 bytes. Unknown emails are still checked against a dummy hash, so login timing doesn't reveal which emails exist.
- **Tokens.**
  - Access tokens are RS256 JWTs (15 min for staff, 3 h for diners) with claims `sub`, `rid`, `roles`, `kind` and, for diners, `tid`.
  - The audience, issuer and timestamps are all validated, and the public key is published at `/.well-known/jwks.json`.
  - In prod the signing key comes from `JWT_PRIVATE_KEY`; startup fails without it.
- **Refresh tokens.** Opaque 256-bit tokens, stored as SHA-256 hashes and rotated on every use. Presenting an already-used token revokes the whole family. Rotation runs in its own transaction, so a revocation is committed before the 401 is sent.
- **Staff invitations.**
  - The owner invites a KITCHEN or WAITER; inviting the same email again replaces the pending invitation.
  - Invitations expire after 72 h, are single use (row-locked), and can be previewed, accepted and revoked.
  - The emailed link carries the token in the URL fragment (`/invite#token`), so it never reaches server logs.
  - Deactivating staff revokes their refresh tokens.
- **Roles:** `@PreAuthorize` on every staff endpoint. Diner tokens cannot use staff endpoints.
- **Diner email OTP.** A 6-digit code, stored only as an HMAC-SHA256 keyed by `OTP_HMAC_SECRET` and bound to the OTP's ID, and compared in constant time.
  - It is valid for 5 minutes, at the requesting table only, and once.
  - It locks after 5 wrong guesses; guesses are row-locked, so parallel guessing can't exceed the limit.
  - Resend has a 60 s cooldown, and a new code supersedes the previous one.
- **Rate limits:** a `RateLimiter` port, implemented in combined mode with Bucket4j buckets held in a size-bounded Caffeine map. Limits apply per IP and per email on sign-up, login, refresh, invitations and OTP request/verify, and are configurable. Responses are `429 RATE_LIMITED` with `Retry-After`.
- **Outbox** (common, used by identity): events are written in the business transaction and published by a relay. The relay is woken after each commit and also polls; it publishes in order and retries failures. A repeatedly failing event is parked, and published rows are deleted after 1 h, because some events carry codes.
- **Idempotent consumers:** a `processed_events` table per consuming module, written in the same transaction as the handling.
- **Events:** `RestaurantRegistered`, `StaffInvited` and `OtpRequested`, listed in `KnownEvents`. Payloads with secrets redact them in `toString()`.
- **Notification module:** a pluggable `EmailSender`. SMTP (Spring Mail) is used in deployed environments. A console sender, which logs codes, is accepted only with the `local`/`test` profiles, and `prod` cannot be combined with those. Email handlers are idempotent, and an already-expired code is not emailed.
- **`TenantContext`:** implemented from the validated JWT (`CurrentUser`).
- **Tests:** 162 in total, all passing without Docker. There are unit tests for the OTP, password, secrets, rate-limit, outbox, idempotency and claims rules, and HTTP integration tests for:
  - **Flows:** sign-up, login, refresh, logout, invitations, diner OTP.
  - **Tenant isolation:** another restaurant's staff and invitations can't be listed, deactivated or revoked, and the tenant can't be overridden with a request parameter.
  - **Concurrency:** parallel sign-ups with one email, refreshes of one token, OTP guesses, and acceptances of one invitation.
  - **Rate limits.**
  - **Token forgery:** a token with swapped claims, `alg: none`, or garbage is rejected.
  - **Duplicate events:** a redelivered event sends one email.

### Decisions
- **Refresh tokens travel in JSON bodies, not cookies.** The frontend (Vercel) and backend (Render) are on different sites, and browsers increasingly block third-party cookies. Without cookies, CSRF protection is not needed.
- **BCrypt rather than Argon2:** Argon2 in Spring Security needs an extra library (Bouncy Castle).
- **Staff emails are unique across all restaurants**, because login is by email alone. One person cannot work at two restaurants with the same email.
- **Diner identities are per restaurant**, so one restaurant never sees another's diners.
- **Access tokens of deactivated staff stay valid until they expire** (at most 15 min); refresh is blocked immediately.
- **Delivery is at least once:** an email could be sent twice if the server crashes between sending it and recording it.
- **Sign-up reveals that an email is taken (409).** This is standard; the sign-up rate limit makes probing slow.
- **Only one signing key for now;** key rotation (publishing several keys in the JWKS) can be added later if wanted.
- **The OTP stays out of the email subject**, because subjects show on lock screens and in mail logs. A test caught the earlier version leaking it into `toString()`.

### Deviations from the brief (for approval)
1. `RestaurantRegistered` is added to the event set (agreed before starting).
2. The diner OTP endpoints answer `503` in the running app until Phase 2 (agreed before starting).
3. `springdoc-openapi-starter-webmvc-api` is used by the identity module for `@Operation` annotations. It is springdoc, which is on the stack list, but it's a second springdoc artifact.

Approval: deviations 1–3 and the decisions were approved. The trade-offs are recorded as DR-001 to DR-005 in `docs/DESIGN.md`.


## Phase 0: Skeleton (approved 2026-12-22)

### Built
- A multi-module Maven build (wrapper 3.3.4, Maven 3.10.3, SHA-256-pinned) on Spring Boot 4.2.1 and Java 21. Versions are recorded in the README.
- Modules `common`, `identity`, `catalog`, `ordering`, `realtime` and `notification`, plus `platform/inmemory`, `apps/combined`, `test-support` and `architecture-tests`.
- Ports in `common`, with combined-mode implementations in `platform/inmemory`, selected by `tabletap.mode` (set by the `combined` profile):
  - `EventPublisher` / `EventHandler` → `InMemoryEventBus`: asynchronous. Each handler gets a JSON round-tripped copy of the event. Failed deliveries are retried with exponential backoff, then dead-lettered.
  - `CacheStore` → `CaffeineCacheStore` (Spring Cache + Caffeine). The API is tenant-scoped (every entry belongs to one `RestaurantId`), values are stored as JSON, and only configured cache names are accepted.
  - `RealtimeBroadcaster` → `InMemoryRealtimeBroadcaster`, which fans out to this instance's `LocalRealtimeDelivery` beans. STOMP delivery comes in Phase 4.
- An event envelope (`eventId`, `type`, `version`, `restaurantId`, `occurredAt`, `payload`), with type and version declared by `@EventType`.
- Per-module database schemas: each module declares a `ModuleSchema`, and `ModuleMigrator` runs Flyway once per schema (own folder, own history table) before JPA starts.
- One error format (`{error, message, traceId}`) for controller errors, security 401/403 and container errors (`/error`). Every response carries an `X-Trace-Id` header.
- A deny-by-default security baseline: stateless, CORS limited to the frontend origin, and headers `nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer` and `Cache-Control: no-store`. Only health probes and API docs are open.
- Actuator liveness and readiness probes, and graceful shutdown. JSON (ECS) logs in the `prod` profile.
- One OpenAPI document per module (`/v3/api-docs/{module}`), enabled only in the `local` profile.
- Startup fails immediately, with an actionable message, if no run mode is configured.
- Tests (`./mvnw verify`, no Docker needed): unit tests for the ports and the error handling; integration tests of the whole app over real HTTP against embedded PostgreSQL 18.7; architecture tests.
- Architecture tests (ArchUnit) that fail the build when:
  - a module uses another module outside its `api` package
  - a module depends on a run-mode implementation
  - `common` depends on a module
  - an `api` package exposes internals
  - a JPA entity is mapped outside its module's schema

  Migration SQL is also checked for references to another module's schema. Self-tests run each rule against deliberately broken fixtures, to prove the rule catches them.
- A container-tagged test that runs the same startup and migrations on the official `postgres:18-alpine` image, plus GitHub Actions CI running `./mvnw verify -Pcontainers`.

### Decisions
- **Zonky:** uses plain `embedded-postgres` with a small Spring initializer. Zonky's Spring integration library still declares Spring 5.3.
- **Flyway:** driven per module (`ModuleMigrator`) rather than through Boot's single-Flyway starter. Each module's schema can then be migrated, and later split into its own database, independently.
- **JSON logs:** use Spring Boot's built-in structured logging (ECS), so no logging library is added.
- **Library versions:** libraries in the Spring Boot BOM use Boot's chosen version (for example Awaitility 4.3.0, although 4.4.1 exists) to stay compatible.
- **PostgreSQL 18:** chosen for local, test and CI. Neon's support for version 18 must be confirmed before deployment (Phase 9).

### Deviations from the brief (for approval)
1. Spring Security (deny-by-default) is configured in Phase 0 rather than first appearing in Phase 1, so that nothing is ever exposed by accident.
2. The `gateway` module is not created yet. It needs Spring Cloud Gateway and only exists in microservices mode, so it arrives in Phase 6.
3. The container-tagged test in Phase 0 covers PostgreSQL only. RabbitMQ and Redis container tests arrive in Phase 6 with their implementations.
4. The planning defaults in the brief (RabbitMQ, Redis, email OTP and so on) were taken as confirmed, since Phase 0 was requested without changes.

Approval: all four deviations and the decisions were approved; PostgreSQL 18 was confirmed (it is Neon's default) and the planning defaults were confirmed.
