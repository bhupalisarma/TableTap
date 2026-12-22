# Phase log

## Phase 0: Skeleton (awaiting approval)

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
