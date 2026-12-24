# Phase log

## Phase 9a.1: Neon can sleep; trusted client addresses prepared (waiting for review)

Two follow-ups from the Phase 9a review. Code and documents only; nothing was deployed or pushed.

### 1. The database is left alone while the app is idle (DR-055)
- **Outbox:**
  - The fallback check is now every 10 minutes in combined mode (`TABLETAP_OUTBOX_POLL_INTERVAL`).
  - It queries only if an event was committed since the relay's last run, the last run left events unpublished, or the app has just started. Left-over events are retried after 1 s, 2 s, 4 s and so on, up to the fallback interval.
  - Deleting published rows happens only during runs that happen anyway.
- **Abandoned-placement sweep:** queries only within 7 minutes (abandon-after plus two sweeps) of the last placement activity or of the start.
- **Processed-events clean-up:** runs only after new records, in both modes.
- **Production pool:** keeps no idle connection; an unused one closes after one minute.
- **Microservices mode:** the outbox and the sweep keep polling as before. Several instances may share a database, and an instance cannot see another's writes; this is recorded in DR-055.
- **Tests:**
  - 4 new in `OutboxRelayTest`, 1 new in `ProcessedEventsTest`.
  - `IdleDatabaseTest`: no database connection while idle, health check and keep-alive included. After activity, the failed event is delivered by the fallback, the dead placement is abandoned and the expired record is deleted; then it is idle again.
- **DEPLOY.md** section 4 explains how this keeps Neon within its free hours with a 24-hour keep-alive. That section is an estimate, labelled as one, with a usage check in step 5.

### 2. Trusted client addresses behind Vercel, prepared but off (DR-056)
- **Backend:** `TrustedProxyFilter` takes the visitor's address from `X-Real-IP` (configurable), only when `X-TableTap-Proxy-Secret` matches `TRUSTED_PROXY_SECRET`. Off while the variable is unset. The secret header is hidden from the rest of the app.
- **Vercel:** its documentation describes exactly this, a `routes` entry with a `request.headers` transform taking `$TRUSTED_PROXY_SECRET` from an allow-listed variable, with no new library. `vercel.json` now routes `/api` that way. Until the variable is set, Vercel sends the literal placeholder, which the backend refuses. Routing Middleware would have needed `@vercel/functions`, so it was not used.
- **Tests:** `TrustedProxyFilterTest` (6), `TrustedProxyWiringTest` (1), one new production-check test, and updated Vitest checks of `vercel.json`.
- **DEPLOY.md step 6:** check the real headers with a forged one through Vercel, then set the secret on both sides, check, and switch the debug log off again.

### Verification
- `./mvnw clean verify`: exit 0. 520 tests in 85 suites, 0 failures, 0 errors, 0 skipped. That is 506 before, plus 14 new: 4 outbox, 1 processed-events, 1 idle-database, 6 trusted-proxy filter, 1 wiring, 1 production check.
- **Container-tagged tests** against RabbitMQ and Redis in WSL: 14 tests, all pass.
- **Microservices end-to-end test:** passes, with the outbox and sweep polling as before. The stack was started with `START_TIMEOUT_SECONDS=600`, and was ready within it.
- **Frontend:** 55 unit tests (the deploy-check tests rewritten for the `/api` route). All five Playwright flows pass, with no errors in the app log.
- **Localhost only:** everything started listened on 127.0.0.1 only, checked with `ss -ltnp`.
- **Not run here:** the Docker image build and its CI job. This machine has no Docker, and nothing is pushed.

## Phase 9a: Ready for production deployment (approved 2026-12-24)

Code and documents only. Nothing was deployed or pushed. Hosting as in the brief: the combined app on Render, PostgreSQL on Neon, the frontend on Vercel.

### 1. The refresh token in an HttpOnly cookie (DR-051, replacing DR-001 and DR-041 for staff)
- **Cookie:** sign-up, login, invitation accept and refresh set `tabletap_refresh` with HttpOnly, Secure, SameSite=Strict, Path `/api/v1/auth` and Max-Age 14 days. Logout revokes the token and clears the cookie, and so does a refused refresh.
- **Bodies:** no response body has `refreshToken` any more, and the old body field is ignored.
- **CSRF:** refresh and logout also require `X-Requested-With`, or answer `403 CSRF_HEADER_REQUIRED`.
- **Frontend:** stores no token. A `localStorage` hint says only whether to try a refresh. Tabs refresh one at a time (Web Locks), since they now share the login.
- **Tests:**
  - 6 new backend tests in `RefreshCookieTest`.
  - The existing auth tests now go through the cookie.
  - A new Playwright flow, `staff-session.spec.ts`, checks the cookie's flags, that no script can read it, a reload with refresh and rotation, and that signing out removes it.

### 2. Production configuration (DR-053, DR-054)
- **Startup check:** with `combined,prod`, `ProductionSettingsCheck` stops the app before anything starts, naming every missing or unsafe setting: database (SSL required), JWT key, OTP secret, SMTP, sender, metrics token, CORS origin and frontend URL. It also refuses the development helpers.
- **Profile:**
  - Neon's direct connection with a pool of 5.
  - Tomcat limited to 50 threads.
  - Trace export fixed off.
  - Migrations still run at every startup.
- **Image:**
  - A root `Dockerfile` for Render: it reads `PORT`, the health check path is `/actuator/health/readiness`, and the JVM's memory areas are capped for 512 MB.
  - Measured here, one processor, the five Playwright flows: peak resident memory 397 MB, ready in 20 s. Not measured on Render's 0.1 CPU.
- **CI:** a new GitHub Actions job builds the image, checks that production refuses to start without its settings, and starts it with 512 MB. It has not run, since nothing is pushed.
- **Keep-alive:** `GET /keepalive` answers `ok` (2 bytes), without a token or database access.
- **Demo data:** `scripts/demo-data.sh` still refuses any host but localhost.
- **Tests:** `ProductionSettingsCheckTest` (7) runs against the real configuration files. `KeepAliveTest` (2) also checks that API responses are `no-store`.

### 3. Frontend production build (DR-052)
- **Rewrites:** `frontend/vercel.json` sets the build. `/api/*` is rewritten to Render, then the single-page-app fallback lets `/invite` and `/t/<token>` deep links load.
- **WebSocket:** goes to Render directly at `VITE_WS_URL`. `VITE_API_URL` is gone.
- **Backend host:** `vercel.json` cannot read environment variables, so the Render host is a placeholder replaced at deployment. `npm run build:vercel` refuses to build if it is still the placeholder, or if it and `VITE_WS_URL` disagree.
- **Vercel's documentation:** what it says, and what it doesn't (Set-Cookie through rewrites, WebSocket), is recorded in DR-052. The unstated parts are checked after deploying.

### 4. docs/DEPLOY.md
- Every Render and Vercel variable, with its purpose, an example format and whether it is a secret.
- The steps in order (Neon, migrations, Render, Vercel, keep-alive), with checks after each, and how to generate the secrets.

### Open points for the owner (not changed)
1. **Neon compute hours** (DEPLOY.md section 4, DR-054):
   - The app touches the database every second (outbox backstop) and every minute (abandoned-placement sweep).
   - A 24-hour keep-alive would therefore very likely use Neon's 100 free CU-hours by about mid-month. This is arithmetic on the documented limits, not a measurement.
   - Options: ping only in opening hours; no keep-alive; longer timers by configuration; a paid plan.
2. **Client IP behind Vercel:**
   - Every API call now arrives through Vercel, so the per-IP rate limits likely see Vercel's addresses, shared by all visitors. Per-email limits still hold.
   - Trusting `X-Forwarded-For` instead would let direct callers to Render pick their own address.
   - Needs a decision, and a look at the real headers after the first deploy.
3. **First-deploy checks:** Set-Cookie through Vercel's rewrite, and the Java driver verifying Neon's certificate with `verify-full`, are not stated in the providers' documentation. DEPLOY.md lists them as checks, with a fallback for the second.

### Verification
- `./mvnw clean verify`: exit 0. 506 tests in 82 suites, 0 failures, 0 errors, 0 skipped. That is 491 before, plus 15 new: 6 cookie, 7 production check, 2 keep-alive.
- **Container-tagged tests** against RabbitMQ and Redis in WSL (lost events, event bus, Redis, the gateway's rate limit, real PostgreSQL): 14 tests, all pass.
- **Microservices end-to-end test:** passes.
  - The start script gave up at its 300-second limit while the five services were still starting. All six were ready about 30 s later. This is the cold start accepted in Phase 8.6.
  - Through the gateway, sign-up set the cookie with its flags. Refresh without the header was refused (403) and passed with it (200).
- **Frontend:** 55 unit tests (48 before, plus 7). All five Playwright flows pass, including the new staff-session flow.
- **Localhost only:** everything started in this phase listened on 127.0.0.1 only, checked with `ss -ltnp`. That covers the six services, Jaeger, the combined app, Vite and the private test PostgreSQL.
- **Not run here:** the Docker image build and its CI checks. This machine has no Docker, and nothing is pushed.

## Phase 8.6: Processed-event clean-up and traces through events (approved 2026-12-24)

Requested by the owner when approving Phase 8, deciding its three open points.

### Owner decisions on the Phase 8 open points
1. **Slow first requests after a fresh start** (the first sign-up or WebSocket connection through the gateway exceeding a timeout on a cold, busy laptop): left as a local cold-start issue. No code change.
2. **`processed_events` clean-up:** done (DR-049).
3. **Trace ID carried with events:** done (DR-050).

### Processed-event clean-up (DR-049)
- Every app deletes `processed_events` records older than `tabletap.processed-events.retention` (default 7 days, at least 1 day), every hour, oldest first, at most 1,000 rows per statement.
- New migrations add an index on `processed_at` in all five modules: identity V3, catalog V6, ordering V9, realtime V3, notification V2.
- The retention was checked against every way an event can arrive again: automatic retries take seconds to minutes. The table and the remaining cases are in DR-049.
- **Tests:**
  - 3 new in `ProcessedEventsTest`: batched delete keeps recent records; a duplicate inside the window is still ignored; a retention under a day is refused.
  - 3 new in `ProcessedEventsCleanupTest` (combined app): all five schemas cleaned, recent records kept; a duplicate inside the window is still ignored after a clean-up; the index exists in each schema.

### Traces through events (DR-050)
- The outbox stores the current W3C `traceparent` in each event's envelope.
- Both buses run each handler in a span that continues that trace: in-memory in combined mode, RabbitMQ in microservices mode.
- **Tests:** 3 new in `EventTracingTest` (combined app):
  - an `OrderPlaced` event carries the request's trace and is handled in it;
  - a real handler's log line (catalog's stock release after a kitchen rejection) carries the trace of the request that caused it;
  - a request without an incoming trace passes on its own.
- **Checked in Jaeger** on the microservices stack, from the end-to-end test's run:
  - One order placement is one trace of 20 spans: gateway → ordering-service → catalog-service (stock reservation) → realtime-service (`event OrderPlaced realtime.order-placed`, reached through RabbitMQ).
  - Placing an order sends no email, so notification-service is not in that trace. It appears in the diner sign-in trace instead: gateway → identity-service → catalog-service (table lookup) → notification-service (`event OtpRequested notification.otp-email`).
  - The test's second order request, which repeats an idempotency key, returns the stored order. Its trace has no event, as expected.

### Verification
- All container-tagged tests against RabbitMQ and Redis in WSL: lost events, RabbitMQ event bus, Redis, the gateway's Redis rate limit, real PostgreSQL. All pass.
- The microservices end-to-end test passed on the first run.
- Frontend: 48 unit tests and all four Playwright flows pass.
- `./mvnw clean verify`: exit 0. 491 tests in 79 suites across all modules, 0 failures, 0 errors, 0 skipped (482 before Phase 8.6, plus 9 new).
- Everything started in this phase listened on 127.0.0.1 only, checked with `ss -ltnp`: the six services, Jaeger (UI, query and OTLP ports), the combined app, Vite and the private test PostgreSQL.

## Phase 8: Observability, load testing, and four owner items (approved 2026-12-24)

Requested by the owner when approving Phase 7. Run unattended. The owner asked for 8.1 to 8.3 to be committed on their own before the rest.

### 8.1 Lost events in microservices mode (DR-036)
- Every service now declares the whole event topology at startup: every consumer's queue, dead-letter queue and binding, from one shared list (`EventSubscriptions.ALL` in `common`). A service whose own consumer is not listed refuses to start, and a test checks that the list equals the combined app's consumers.
- Events are published as mandatory. A message no queue receives comes back, the bus declares the topology again, and the event stays in the outbox (without spending attempts) and is tried again in order, instead of being dropped by the broker.
- Tests, against RabbitMQ and Redis installed in WSL: 4 new broker tests (published before the consumer's service started; unroutable reported; kept in a real outbox through more runs than the attempt limit, then delivered; self-redeclare) and 3 new topology tests. All 24 tests in `platform/microservices` pass, container-tagged ones included. New combined-app test: the app's consumers equal the list.

### 8.2 Save a dish in one request (DR-044)
- `PUT /api/v1/menu/items/{id}/full`: details, type, availability and stock in one transaction. One `ItemAvailabilityChanged` only when orderability changes. `clearVeg` works as before. The existing endpoints are unchanged.
- The owner's dish form uses it (one request instead of up to three), through a small tested function (`dishSaveBody`).
- Tests: 6 new (all fields saved, stock kept unless changed, type cleared, failure part-way saves nothing, events only on change, tenant isolation and roles); the catalog tenant-isolation test covers the new endpoint; 3 new frontend unit tests (48 in all).

### 8.3 Missing Playwright flows
- Split by items: two diners at one table, one shares an espresso with the other; both screens show the new shares, and the other diner's screen updates live without a reload.
- Call waiter: the diner calls, the call appears on the waiter's screen, the waiter acknowledges it, the diner sees "A waiter is coming to your table."
- The owner flow now also edits a dish through the new endpoint.
- These three flows pass against the combined app with the Café Aroma demo data.

### Decisions recorded from the Phase 7 review
- The diner menu's dark mode follows the phone's setting (DR-043); UI-SPEC updated.
- The refresh token moves to an httpOnly cookie in Phase 9; DR-041 is unchanged (DR-045).

### 8.4 Tracing, metrics, JSON logs (DR-046 to DR-048)
- **Tracing:**
  - Micrometer Tracing with the OpenTelemetry bridge in every service and the combined app.
  - W3C trace context crosses the gateway and the services' HTTP clients.
  - The request's trace ID is in every log line, `X-Trace-Id` and every error body. The gateway's own errors now use the request's trace instead of a random ID.
  - Export to Jaeger is opt-in (`TRACING_EXPORT_ENABLED`). The microservices start script turns it on and starts Jaeger.
- **Metrics:**
  - `/actuator/prometheus` on all seven apps, readable only with `METRICS_TOKEN`.
  - Its own security chain in the services; a filter, plus an exemption from the JWT check, in the gateway.
  - No Prometheus or Grafana, by the owner's decision. `docs/DESIGN.md` section 8 explains how to scrape and graph the metrics.
- **Logs:** JSON (Elastic Common Schema) by default everywhere, not only in `prod`.
- **Found and fixed:** the property that turns trace export off had been renamed in Spring Boot 4 (`management.tracing.export.otlp.enabled`). With the old name, the app kept trying to send spans to a collector that was not running. Under load, that cost CPU and logged errors. A test now proves no exporter exists when export is off.
- **Found by the full build and fixed:**
  - *Error trace ID:* when an error is rendered on the `/error` dispatch, tracing can start a new trace, so the error body named a different trace than the `X-Trace-Id` header. `TraceIds.current()` now takes the ID `TraceIdFilter` gave the request, and uses the logging context only outside a request. The existing test `CombinedModeIntegrationTest.errorsRaisedOutsideControllersUseTheStandardFormatAndKeepTheTraceId` caught it in the full build; it had passed in an earlier run.
  - *Test cleanup race:* the WebSocket test client's cleanup could fail when the server had just closed a connection it refused (`RealtimeTest.clientsCannotSendMessages`, in `@AfterEach`). Cleanup now treats "already closed" as closed. The test's assertion is unchanged.
- **Tools:**
  - `scripts/install-observability-tools.sh` installs Jaeger 2.23.0 and k6 2.4.0 from their official GitHub releases, with checksums verified, under `~/.local` without root.
  - The first k6 download stalled. It was stopped and retried with connect and total time limits, then installed with a verified checksum.
- **Local only:** every service listens on 127.0.0.1 in the start script (`SERVER_ADDRESS`), and so does Jaeger (`scripts/observability/jaeger-local.yaml`; its default configuration listens on all interfaces). `docker-compose.microservices.yml` gained a Jaeger service; it is not run, because there is no Docker locally.
- **Tests:** `ObservabilityTest`, 5 new: scrape token required and user tokens refused; trace continued in header and body; a new trace per request; JSON log line with the trace ID; no exporter when export is off. `GatewayRoutingTest` has 2 new: trace passed on to the service and named in the gateway's errors; scrape token.
- **Checked on the microservices stack:**
  - Jaeger received spans from all six services.
  - One order placement is one trace across the gateway, ordering-service and catalog-service (the stock reservation).
  - Each service's `/actuator/prometheus` returned 401 without the token and metrics with it.
  - `ss -ltnp` showed every listener on 127.0.0.1.

### 8.5 Load tests (k6) and DESIGN.md
- **k6:** `load/prepare.sh` (localhost only) creates a separate restaurant with 8 signed-in diners. `load/tabletap.js` reads the menu and places orders on a dish with limited stock, resends 1 in 5 orders with the same key, and checks the stock against the app's order count at the end.
- **Three measured runs** against the combined app on one laptop, recorded in `docs/DESIGN.md` section 9 with the machine's specification:
  - At 50 menu reads and 10 orders a second, every target was met.
  - At 200 + 25 and 400 + 50, the latency targets were missed.
  - Stock and idempotency held in every run.
  - Two earlier runs, made while trace export was misconfigured, were discarded.
- **`docs/DESIGN.md` completed:** requirements and targets, capacity estimates (labelled as estimates), architecture diagram, data ownership, scaling, consistency, failure modes with their tests, observability, load-test results, and DR-046 to DR-048.

### Verification
- **Before the 8.1–8.3 commit:** the broker tests against RabbitMQ and Redis in WSL (24 in `platform/microservices`), the new combined-app tests, 48 frontend unit tests and three Playwright flows.
- **After 8.4–8.5:**
  - All container-tagged tests against RabbitMQ and Redis in WSL: Rabbit, Redis, lost events and the gateway's Redis rate limit.
  - The microservices end-to-end test on the stack with Jaeger. Before the two fixes above, it passed on the third run. The first two failed on slow first requests just after the services started, while Maven was compiling on the same laptop: the owner sign-up took 12.3 s in identity-service, beyond the gateway's 10 s response timeout (504); then the first WebSocket connection took over 5 s. Nothing was changed between those runs. On the final code, with only the e2e module built, it passed on the first run.
  - Frontend: 48 unit tests, and all four Playwright flows against the combined app (rerun on the final code: all pass).
  - `./mvnw clean verify` on the final code: exit 0. 482 tests in 77 suites across all modules, 0 failures, 0 errors, 0 skipped (465 before Phase 8). Container-tagged and microservices end-to-end tests are not part of the default build and ran separately, as above.
- **Localhost only:** everything started in this phase listened on 127.0.0.1 only, checked with `ss -ltnp` after each start: the combined app, the six services, Vite, the private test PostgreSQL, and Jaeger with its UI, query and OTLP ports. k6's own API was given `--address 127.0.0.1:6565`.

### Open points (decided by the owner in the Phase 8 approval; see Phase 8.6)
- **Cold first requests through the gateway (decided: left as a local cold-start issue, no change):** on this laptop the first sign-up and the first WebSocket connection after a fresh start of all six services can exceed the gateway's 10 s response timeout or the test client's 5 s connect wait. Options: warm the services up in the start script, raise the gateway's response timeout, or leave it, since it only affects a cold local start.
- **`processed_events` grows without pruning** (DESIGN.md section 2): a retention job would be needed at scale. Done in Phase 8.6 (DR-049).
- **Traces end at the outbox** (DR-046): carrying the trace context in the event envelope would join a change and its consumers in one trace. Done in Phase 8.6 (DR-050).

## Phase 7: Frontend (approved 2026-12-24)

Requested by the owner with the UI design in `docs/ui/` (screens and `UI-SPEC.md`), to be built from 7a to 7e unattended. The backend is not changed in this phase. Anything that needs the owner's decision is left as a visible "Needs decision" placeholder with a TODO naming the issue, and listed here.

### 7a. Setup and look
- **Skeleton:** `frontend/` (DR-042), Node 24 (`.nvmrc`), React 19, Vite 8, TypeScript 7, react-router 8, TanStack Query 5, `@stomp/stompjs` 7, Vitest 5 and Playwright 1.66. These are the libraries the brief lists, and no others. `docs/ui/` is committed with this part.
- **Design tokens** (light and dark) and shared styles in `src/styles.css`. Shared components: pill buttons, inputs, cards, badges, banners, the problem-screen frame, the staff sign-in frame, the owner sidebar, and the quiet loading and "Needs decision" placeholders.
- **Routing** as in UI-SPEC section 2. Staff are sent to their screen by `user.role`. A staff area refuses other roles and sends them to their own screen.
- **Auth and API layer (DR-041):** the access token is kept in memory and the refresh token in `sessionStorage`. The app refreshes before expiry and once after a 401, and after a reload restores the user with `GET /api/v1/staff/me`. Errors are read in the API's one format. Every code in the spec maps to its screen or message, and anything else gets one calm message. Money is shown as ₹240, or ₹246.67 when there are paise.
- **Realtime client:** STOMP at `/ws` with the access token on CONNECT. It reconnects on its own. After a reconnect or a token refresh it subscribes again and tells the screens to re-fetch, and it exposes the connection state for the connection-lost banner. A `TABLE_ACCESS_REVOKED` ERROR frame stops it and shows the QR problem screen.
- **Screens:** staff sign in, owner sign-up, accept invite (with "Your name") and its three problem screens (08, 09, 10), the diner scan-and-sign-in and email-code screens, and their problem screens (01, 02 inline, 03 with the resend countdown from `Retry-After`).
- **Look check:** all 11 screens were compared with their designs at the artboard size. Two differences were fixed: the code digits were 4 px shorter (the design's inputs keep the browser's content-box sizing), and the dev server served stale styles from the Windows drive, so it now polls for changes. No visible differences remain in these 11 screens.
- **Tests:** 13 unit tests (money, role routing, error mapping, countdown). The production build passes.
- **Choices where the design is silent:**
  - Accepting a waiter's invite says "Join {restaurant} as a waiter" with "Accept and open tables". The design draws the kitchen version only.
  - Inline errors appear above the submit button.
  - When the resend countdown ends, the code screen offers "Resend code".

### 7b. Diner
- **Screens:** menu (light and dark), review order, order status with call waiter, bill (whole table, split equally, split by items), and the diner problem screens: dish sold out while ordering (04), waiter call limit (05), connection lost (06), QR no longer works (07), plus "Bill paid. Thanks for coming!" when the table closes.
- **Joining:** the menu area joins the table's open session once (`POST /api/v1/diner/session`), then reads the session, menu, open waiter call and bill. A 401 clears the diner session and returns to sign-in, and `TABLE_ACCESS_REVOKED` shows the QR problem screen.
- **Cart:** kept per table in `sessionStorage`, so a reload keeps it. Up to 20 of a dish, and one note per dish line (200 characters), sent with that line.
- **Ordering:** a new idempotency key for each order attempt, reused when the same cart is sent again after a failure; a new key once the cart changes or the order succeeds. `INSUFFICIENT_STOCK` and `ITEMS_UNAVAILABLE` name the dishes from `details.itemIds`.
- **Live updates:** order changes, waiter calls, the bill request, split changes (applied from the push when it is newer, otherwise re-fetched) and bill paid on the table topic; availability on the menu topic. After every reconnect the screens re-fetch.
- **Call waiter:** `RATE_LIMITED` shows the countdown from `Retry-After`. "A waiter is coming" appears when a waiter acknowledges; as accepted, it is not restored after a reload.
- **Bill:** splits are sent with the bill's version. On `SPLIT_CHANGED` the latest split is shown with a short message.
- **Realtime change:** the client now tells screens to re-fetch after every connect, the first included, and shows "reconnecting" when the first connect fails too (it used to stay "connecting", so the connection-lost banner never showed).
- **Look check:** 10 screens compared at their artboard size. Fixed: a round header button was 2 px taller (border-box), and the connection-lost banner did not appear (above). No visible differences remain.
- **Tests:** 34 unit tests (21 new: cart, split state, order progress and labels).
- **Choices where the design is silent:** the menu's dark mode follows the phone's setting, as no switch is drawn; "A waiter has been called." and the call cooldown banners use the drawn banner style; "The waiter has been asked" replaces the bill button once asked; an empty bill says "Nothing to pay for yet."

### 7c. Kitchen and waiter
- **Kitchen display:** three columns: New (`PLACED`), Preparing (`ACCEPTED` tagged "Accepted" with "Start preparing", and `PREPARING` with "Mark ready"), and Ready. Oldest first, with the age of each order, dish notes under the dish, and Reject on new orders. Dark by default with a light switch, kept in `localStorage` as a display preference (no personal data). Live on the kitchen topic, re-fetched after every reconnect, with the connection-lost banner.
- **Waiter tables:** open waiter calls ("On my way" acknowledges), bill requests, and a tile per table with its state (calling, bill asked, ready to serve, preparing, new order, served, seated, free) and the amount due. Live on the waiters topic.
- **Table detail and payment:** the table's orders with "Mark served" on ready ones, the bill and its split, and "Mark paid" with the option to serve ready orders first (`serveReadyOrders`). Returns to the tables after payment.
- **Look check:** 4 screens (kitchen dark and light, waiter tables, table detail). The look-check sample data was corrected so its totals add up. The only difference left is "40 seconds ago" against the design's "30 seconds ago", which is the time the check takes to run.
- **Tests:** 39 unit tests (5 new: kitchen columns and actions, ages, table tile states and priority).
- **Choices where the design is silent:** the "Served" and "Seated" tile states use the drawn tile style; the first new order on the kitchen display is highlighted.

### 7d. Owner
- **Orders:** today's orders (from the browser's midnight to the next), newest first, with the count per status from `/api/v1/orders/counts` as filter chips, and "Show more" past 50. Refreshes on kitchen pushes.
- **Menu:** sections with dish counts and "+ Section", the dish table with the availability switch (live for diners), type, stock and Edit.
- **Add or edit dish:** name, description, section, price, type (Veg, Non-veg, Not stated; choosing "Not stated" on a typed dish sends `clearVeg`), availability and stock (empty stops tracking). An edit saves details, then availability, then stock, as separate requests.
- **CSV import:** preview with every row from the server, cells with errors in red and the row's first error as its status, the import button disabled until the file is fixed, and the import-done summary. "Download sample CSV" serves the copy of `scripts/demo/cafe-aroma-menu.csv` added to `frontend/public/` in 7a.
- **Tables and QR codes:** QR images are fetched from the backend with the access token and shown from memory; Download PNG, Rotate code and Remove table each confirm first. A seated table cannot be removed. Add table names the new table.
- **Staff:** invite kitchen or waiter by email, the team and pending or expired invites in one table, resend, revoke, deactivate and reactivate.
- **Error wording added** for `MENU_IMPORT_INVALID`, `VALIDATION_FAILED`, `WAITER_CALL_NOT_OPEN`, `ORDER_IN_PROGRESS`, `IDEMPOTENCY_KEY_REUSED` and `PAYLOAD_TOO_LARGE`, all checked against the backend.
- **Look check:** 7 screens. Fixed: the "Import CSV" outline button was 2 px short, the "Sold out" label sat 6 px high, and "Choose another file" lacked its underline. No visible differences remain.
- **Tests:** 45 unit tests (6 new: today's range, rupee and stock parsing, the import wording).
- **Choices where the design is silent:** the CSV screen before a file is chosen, the "+ Section" form, the "Add table" form, and "Show more" use the drawn styles. The orders screen shows today only, as no date picker is drawn. A CSV cell that could not be read (for example a type of "nv") shows "—", because the preview returns the parsed value, not the raw text.

### 7e. Tests
- **Unit tests (Vitest):** 45 in 9 files, all passing: money formatting, role routing, error mapping, the resend countdown, cart, split state, order progress and labels, kitchen columns and table tiles, and the owner helpers.
- **End-to-end flows (Playwright),** against the combined app with the Café Aroma demo data, through the Vite dev server. 2 flows, both passing on three runs in a row:
  - A diner signs in with the emailed code, orders two dishes; the kitchen accepts, starts preparing and marks it ready (seen live by the diner); the waiter serves it; the diner splits the bill equally and asks for it; the waiter sees the split and marks it paid, and the diner sees the visit end. The kitchen and waiter accept their invites in the app first.
  - A new owner signs up, imports a CSV with a bad price (the import stays disabled with "Fix row 2…"), then the fixed file, adds a table and sees its QR code from the backend, and invites a waiter.
- Codes and invite links are read from the app's log, as the backend's end-to-end test does. There is no test-only route. The demo owner's password is read from its file and never printed.
- **Found by the flows:** the import button counted only the valid rows ("Import 1 dish" for a two-row file). It now counts every row while the file has errors, as the design does, and the server's count once it is valid.
- Not covered by a flow: the split by items (unit tests cover its state), and the call-waiter alert.
- **README:** a Frontend section (run, unit tests, build, end-to-end flows and their variables) and the frontend versions.

### Where the code and the spec or screens differ (the code wins)
- Demo table labels are "T4" and "Patio-1"; the screens' "Table 4" is sample data.
- The diner joins the table's session from the menu area (`POST /api/v1/diner/session`) right after signing in.
- `OTP_COOLDOWN` on the first code request goes straight to the code step, since a code was already sent.
- `ITEMS_UNAVAILABLE` shows the same "Not enough … is left" message as `INSUFFICIENT_STOCK`; both name the dishes from `details.itemIds`.
- The CSV preview returns parsed values, so a cell that could not be read (such as a type of "nv") shows "—", not the raw text.
- Editing a dish is up to three requests (details, availability, stock): the API has no single update for all three.
- The owner orders screen shows today (the browser's midnight to the next); the API takes any range, but the design draws no picker.

## Phase 6.8: Backend changes the frontend needs (approved 2026-12-23)

Requested by the owner after the Phase 7a check found screens that need data the API did not give. Done in the order given, each inside its owning module plus the shared event types. The frontend folder and `.nvmrc` were left as they were and are not in this commit.

### 1. Restaurant name in invitation responses (DR-036)
- The invitation preview returns `restaurantName`. `410 INVITATION_EXPIRED` (preview and accept) and `409 EMAIL_TAKEN` (accept) carry it in `details`. It is always the inviting restaurant's name.
- Catalog owns the name and publishes a new `RestaurantNamed` event (outbox) on creation and on rename. Identity keeps a local copy (identity migration V2, its first consumed event, so it also gets a `processed_events` table), recorded at sign-up and then updated from the events; an older name never replaces a newer one. Catalog migration V5 announces existing restaurants. Identity does not read catalog's data.
- Tests: preview, expired (preview and accept) and email-taken return the right name. When the email belongs to another restaurant's staff, that restaurant's name appears in neither response. A rename reaches the preview. An older event does not replace a newer name, and an unknown restaurant has no name. The migration announces an existing restaurant. The end-to-end test checks a rename through RabbitMQ.

### 2. Order numbers (DR-037)
- Every order has `number`: 1, 2, 3… per restaurant, in placement order, from a per-restaurant counter row locked in the placement transaction (ordering migration V8). It appears in every order response, as `orderNumber` in `OrderPlaced` and `OrderStatusChanged`, and so in the realtime pushes built from them.
- V8 numbers existing orders per restaurant by creation time and sets the counters.
- Tests: numbers are sequential and every response carries them (diner, staff list, staff detail). Two restaurants have independent sequences. 12 concurrent placements get 1 to 12 with no duplicates. A retry with the same key keeps its number and uses none. Both events carry the number, and the realtime pushes too. The backfill is correct with five orders across two restaurants, inserted out of time order. The end-to-end test checks the number in the response and on the kitchen push.

### 3. The CSV preview returns the parsed rows (DR-038)
- `rows` lists every data row in file order: row number, section, name, description, price in paise, veg, available, stock, `action` (`CREATE`, `UPDATE`, `UNCHANGED`, or null with errors) and the row's errors. `errors`, `summary` and the limits are unchanged.
- Tests: values and actions for a valid file; create, update and unchanged against an existing menu; rows with errors still appear with the values that could be read and their own errors (bad price and type, wrong field count, duplicate); a dish in another section shows its error on its row; the existing error list is unchanged.

### 4. Clearing a dish's type (DR-039)
- `PUT /api/v1/menu/items/{id}` takes `"clearVeg": true` to set the type back to not stated. `veg` absent or null still leaves it as it is. Both together get `400 VALIDATION_FAILED`.
- Tests: set, leave (absent, null, `clearVeg: false`), clear (and the diner menu shows it as not stated), set again, and the refused combination changes nothing.

### 5. Owner orders: time range and counts (DR-040)
- `GET /api/v1/orders` takes `from` (inclusive) and `to` (exclusive) as ISO-8601 instants, with the existing filters. New `GET /api/v1/orders/counts` returns the count per status for a range, every status listed. Ordering migration V8 adds an index on `(restaurant_id, created_at)`.
- Tests: the edges (inclusive start, exclusive end, a microsecond either side, open start, open end, no range); the range with the status filter; the counts, which match the range and agree with the list; empty, backward and malformed ranges are refused on both endpoints; another restaurant sees and counts only its own orders; kitchen and waiter may count; diners get 403; no token gets 401.

### Verification
- `./mvnw clean verify`: 465 tests (up from 442), all passing with no Docker, RabbitMQ or Redis. Exit code 0, counted from every module's `target/surefire-reports`; no module has failsafe reports.
- The container-tagged tests, run against the RabbitMQ and Redis installed in WSL: RabbitMQ event bus 3, Redis 5, gateway rate limit 1; all pass. `RealPostgresContainerTest` needs Docker and runs in GitHub Actions only, as before.
- The end-to-end test on the microservices stack passes, twice, with the new steps. No service logged an error. The stack was stopped afterwards.

### Found during verification, and the local repair
- On the first start after this upgrade, catalog sent its 8 `RestaurantNamed` announcements (migration V5) before identity had created its RabbitMQ queue, because the start script starts every service at once. The broker dropped them, so the local identity copy was empty. The limit is recorded in DR-036, with the general fix, which belongs in the platform layer and is not done here.
- Local repair: once the queue existed, the V5 statement was run again on the local catalog database. It added 8 more outbox rows; nothing was changed or deleted. Identity then held all 8 names.
- The order-number backfill was checked on the local ordering database: every order has a number, no restaurant has gaps, and each counter equals its highest number.

### Deviations from the brief
- None. `RestaurantNamed` joins the event list, and `orderNumber` is added to two existing events without a new version (DR-037).

## Phase 6.7: Four backend changes from the design review (approved 2026-12-23)

Requested by the owner after the design review, done in the order given. Each change stays inside its module, plus the shared event types.

### A. Orders refused for stock or availability name the items (DR-032)
- `409 INSUFFICIENT_STOCK` and `409 ITEMS_UNAVAILABLE` now carry `details.itemIds`: exactly the items catalog refused, which ordering used to drop.
- The IDs are stored with the refusal on the idempotency key (ordering migration V6, a nullable column), so a retry with the same key gets the same body, details included.
- Tests: only the item that ran short is named, and both when both ran short; switched-off and unknown items are named but available ones are not; the replay body equals the first, apart from the trace ID.

### B. Diners cut off by a QR rotation or table removal stop receiving live updates (DR-033)
- Realtime now checks every message to a diner connection against its local copy of the table's token generation, and closes a revoked one with a STOMP `ERROR` frame (`TABLE_ACCESS_REVOKED`) instead of delivering.
- When realtime processes `TableTokenRotated`, it closes the revoked diner connections at once, on every instance: an internal message goes through the existing broadcaster (the Redis fan-out in microservices mode) and is never sent to clients. Staff connections are not checked or touched.
- Tests: a diner subscribed before a rotation is closed when the event is processed, before any message, and gets nothing afterwards, table or menu; the same for a removal, with a late push; the delivery-time check alone (local copy changed, no close yet) also stops the message and closes the connection; the server drops the diner's subscriptions; a diner who signs in again with the new QR receives normally; staff keep receiving. The end-to-end test checks the close through the Redis fan-out.

### C. A table with an open session cannot be removed (DR-034)
- `DELETE /api/v1/tables/{id}` returns `409 TABLE_HAS_OPEN_SESSION` while the table has an open session. QR rotation stays allowed.
- Ordering publishes new `TableSessionOpened` and `TableSessionClosed` events (outbox). Catalog keeps a local copy (catalog migration V4) and checks it under the table's row lock. Catalog does not read ordering's data.
- Ordering migration V7 announces sessions that were already open at upgrade, through ordering's own outbox, so the copy starts complete. Its first version gave every session the same event ID (a volatile function in an uncorrelated subquery runs once); the test with two open sessions caught it before commit.
- The race is recorded in DR-034. A session that opens while its event is on its way does not block removal. Its diners then lose access, as on any removal, and staff can still settle its bill. A test reproduces that case.
- Tests: removal refused with an open session, and allowed after the bill is paid or staff close an empty session; rotation allowed; another restaurant's owner gets 404, not 409, and the session state is not revealed; events applied once, and a late "opened" never undoes a close; the migration announces existing sessions with distinct event IDs. The end-to-end test checks both the refusal and the later removal across services.

### D. Split changes are pushed live (DR-035)
- A split change writes `BillSplitChanged` to the outbox in the same transaction, with the bill, session and table IDs, the new version, and the split as the bill endpoint shows it (mode, ways, total, shares, who shares each line). The per-viewer `me` flags are left out; a client finds its share by its diner ID.
- Realtime pushes it to the table topic as `BILL_SPLIT_CHANGED`. The consumer is idempotent like the others.
- Tests: another diner and a waiter at the table receive it, with the same shares the bill endpoint returned; a diner at another table does not; a stale write still returns `409 SPLIT_CHANGED`, writes no event and pushes nothing; a redelivered event is pushed once. The end-to-end test checks the push through RabbitMQ.

### Verification
- `./mvnw clean verify`: 442 tests (up from 425), all passing with no Docker, RabbitMQ or Redis.
- The container-tagged tests, run against the RabbitMQ and Redis installed in WSL: RabbitMQ event bus 3, Redis 5, gateway rate limit 1; all pass. `RealPostgresContainerTest` needs Docker and runs in GitHub Actions only, as before.
- The end-to-end test on the microservices stack passes, with the new steps.

### Housekeeping
- The local microservices ordering database had V7 applied in its first form (it announced nothing; no sessions were open). After the fix, its stored Flyway checksum was updated from the old file's value (checked first) to the new one, as for the approved Phase 6 repair. No data changed.

### Deviations from the brief
- None. The two new events (`TableSessionOpened`, `TableSessionClosed`) and `BillSplitChanged` join the event list.

## Phase 6.6: Staff reactivation (approved 2026-12-23)

Requested by the owner after Phase 6.5. Before it, the owner could deactivate staff, but nothing turned them back on, and re-inviting the same email failed only when the link was accepted (`EMAIL_TAKEN`, because emails are unique across all restaurants).

### Built
- **`POST /api/v1/staff/{staffId}/reactivate`** (owner only, like deactivate; DR-031):
  - The staff member is looked up only within the owner's restaurant; any other ID gets the same `404 STAFF_NOT_FOUND` as deactivate. The owner account gets `409 CANNOT_REACTIVATE`.
  - An active member gets `409 STAFF_ALREADY_ACTIVE`. The row is locked during the change, so two concurrent reactivations cannot both succeed.
  - Reactivation sets the account active again: same account, email, role and password. Refresh tokens revoked at deactivation stay revoked, so the person signs in fresh.
- **Invite rule:** inviting an email that belongs to a deactivated member of the same restaurant is refused at invite time with `409 STAFF_DEACTIVATED`, telling the owner to reactivate instead. No invitation is stored and no email is sent.
- **Staff list:** it already returned active and deactivated members with an `active` flag; a test now covers it, and its API description says so.
- **Tests:** `./mvnw clean verify` runs 425 tests (up from 417), all passing with no Docker, RabbitMQ or Redis. The 8 new tests cover:
  - the owner can reactivate, and kitchen and waiter get 403;
  - tenant isolation, with the same not-found error as deactivate;
  - the owner account cannot be targeted;
  - reactivating an active member, and reactivating twice, gives 409;
  - a deactivated member cannot sign in, and after reactivation signs in with the old password;
  - old refresh tokens still fail after reactivation, while a fresh sign-in's work;
  - inviting a deactivated member's email (in any letter case) gives the new 409, with no invitation and no email;
  - the list shows both states.
- Changes are confined to the identity module, plus the new test and docs.

### Decisions
- DR-031 in `docs/DESIGN.md`.

### Deviations from the brief
- None.

## Phase 6.5: Menu import from CSV, and demo data (approved 2026-12-23)

Requested by the owner after the Phase 6 review, before Phase 7.

### Built
- **Bulk menu import (DR-030):**
  - `POST /api/v1/menu/import/preview` and `POST /api/v1/menu/import` take a UTF-8 CSV file as the request body. Owner only; 30 requests per restaurant per hour; at most 256 KiB and 500 rows (chosen defaults).
  - Columns: `section, name, description, price, veg, available`, and optionally `stock` (format in the README).
  - The preview lists every error with its spreadsheet row, column, code and message, plus what the import would do (sections to create, dishes to create, update or leave unchanged).
  - The import validates again and saves the whole file in one transaction, or nothing: `400 MENU_IMPORT_INVALID` with every error while any remains.
  - Missing sections are created. Dishes are matched by section and name, ignoring case, and updated in place, so re-importing the same file changes nothing.
  - CSV is parsed by a small RFC 4180 parser in standard Java; no new library.
- **`veg` on menu items:** a new optional column (migration `V3__menu_item_veg.sql`; null when not stated). The import requires it; the item API can set it and shows it, and the diner menu shows it.
- **Demo data:** `scripts/demo-data.sh` creates **Café Aroma** with a sample menu (`scripts/demo/cafe-aroma-menu.csv`, 17 dishes in 5 sections) and 8 tables through the public API, and prints each table's QR link.
  - It refuses any host other than localhost, so it cannot reach a hosted deployment, and it is not part of the application or its image.
  - It is safe to run again. Run twice against the microservices stack through the gateway (2026-12-23): the first run created 17 dishes and 8 tables; the second signed in and left all 17 dishes unchanged.
- **Tests:** `./mvnw clean verify` runs 417 tests (up from 371), all passing with no Docker, RabbitMQ or Redis. New:
  - **CSV parser:** 6 unit tests (quotes, line breaks in quotes, BOM, malformed input, the record limit).
  - **Import over HTTP:** 40 tests.
    - Each validation rule: 21 cases.
    - Header and file-level errors, and a file with many errors listed in row order.
    - Nothing saved while any error remains.
    - A database failure injected partway through the save rolls everything back.
    - Re-import is a no-op; a changed file updates in place and adds dishes; stock is kept without a stock column.
    - Roles; size, row and rate limits; tenant isolation.
- The microservices e2e test still passes against the stack running this code.

### Decisions
- DR-030 in `docs/DESIGN.md`. Main points:
  - The preview and the import are stateless: the same file is sent twice.
  - A dish name already used in another section is an error, not a move, because names are unique across a menu since Phase 2.
  - An empty `stock` means not tracked; a file without a `stock` column leaves existing stock alone.
  - Error rows are spreadsheet rows (1 is the header; 0 is the whole file).

### Deviations from the brief (approved)
1. **A new `veg` field** on menu items, which the CSV format needed. It is optional everywhere except the import.
2. **"Match by section + name":** names are already unique per restaurant, so a matching name in a different section is reported as an error instead of being treated as a new dish (which the database would refuse) or moved.

### Housekeeping
- An architecture test caught a comment in the Phase 6 review's new migrations (ordering `V5`, realtime `V2`) that read as a reference to the `catalog.` schema. The comment was reworded before that commit. These migrations had already been applied to the local microservices databases, so I updated their stored checksums the way `flyway repair` does, after checking that the recomputed old checksum matched the stored one. No data was changed.
- **File permissions on `/mnt/c`:** this project lives on a Windows drive, where Linux file modes are not enforced. So the mode 600 given to `.env.microservices` and `logs/demo-owner-password` has no effect: who can read them depends on the Windows folder's permissions. The README now says so. Moving the project into the WSL filesystem (e.g. `~/TableTap`) would make the modes effective.

## Owner review of Phase 6 (2026-12-23)

Phase 6 was approved, with deviations 1–7 below and DR-020 to DR-028. RabbitMQ 3.9 from Ubuntu's packages stays (deviation 2). These changes were requested; all are done and tested.

1. **Rate limits no longer fail open (replaces deviation 6; DR-025):**
   - While Redis is unavailable, the services enforce the same limits per instance, in memory, using combined mode's `InMemoryRateLimiter`. The gateway does the same for its per-IP limit, with a bounded map of in-memory buckets.
   - After a failed Redis call, Redis is not tried again for 5 s, so requests during an outage do not each wait for the 1 s timeout. The first successful call switches back to Redis.
   - Tested with Redis down (no Docker):
     - the service limiter refuses past the capacity, with a retry-after;
     - it retries Redis only after the interval (controlled clock);
     - the gateway answers 429 past its limit.
   - Tested against a real Redis: the limiter moves back to Redis after an outage.
2. **QR rotation by event (replaces deviation 7; DR-029, DR-011 updated):**
   - Catalog writes `TableTokenRotated` to its outbox when a table's code is rotated or the table is removed.
   - Ordering and realtime each keep a local `table_token_generations` table, and check diners against it without calling catalog. Realtime no longer depends on catalog at all. Joining a table session still reads the table from catalog once.
   - Tested:
     - rotation and removal block the diner once the event is processed, in ordering and in realtime;
     - each refuses on its local copy alone;
     - a late, older event never restores access;
     - in microservices mode, the e2e test rotates the code through the gateway and the diner is refused once ordering has the event from RabbitMQ.
   - The window between rotation and processing has not been measured.
3. **End-to-end test waits for readiness:**
   - The 20 s WebSocket connect wait is gone; the client uses its usual 5 s.
   - Before running, the test waits until every service and the gateway answer UP on `/actuator/health/readiness`.
4. **Gateway error format proven against common's (DR-027):**
   - `GatewayErrorFormatTest` compares gateway errors with common's own `ApiError` and `ErrorCodes`. `common` is on the gateway's test classpath only, with no transitive dependencies, and a test property gives common's run-mode check a mode.
   - The test checks:
     - same fields, in the same order, and nothing else;
     - a code common defines;
     - the same status-to-code mapping;
     - the same trace ID form, and the trace ID in `X-Trace-Id`.
   - It applies to the 404, 401, 429 and 503 the running gateway writes.
   - It found two differences, now fixed:
     - The gateway's trace ID was Netty's short request ID and was not sent in `X-Trace-Id`. It is now a 32-character hex ID, as in the services.
     - Other 4xx errors were all `BAD_REQUEST`. They now use common's mapping, so a 405 is `METHOD_NOT_ALLOWED`.
5. **Service-to-service auth (DR-021):** the shared-token trade-off is recorded, with per-service credentials as a planned future upgrade (client-credentials scopes or per-caller secrets, caller authorisation and audit, rotation one service at a time).

## Owner review of Phases 3–5 (2026-12-23)

Phases 3–5 were approved, including U1–U23 and DR-011 to DR-018, with these changes. All are done and tested.

1. **Bill split concurrency (replaces "last change wins" in U20):** optimistic concurrency.
   - Every split change must send the `version` it was based on (`splitVersion` in the bill).
   - A change based on an older version gets `409 SPLIT_CHANGED`, with the current split (mode, ways, shared items, version, shares) in the error's `details`.
   - The version is checked under the session's row lock, so two changes based on the same version can never both succeed.
   - Tested: a stale change is refused with the current split; of two simultaneous edits (diner and waiter), exactly one succeeds, and the other receives the winner's split.
2. **Serve ready orders on payment (extends U19):** `POST /api/v1/table-sessions/{id}/bill/paid` with `{"serveReadyOrders": true}` marks the table's READY orders SERVED in the same transaction.
   - Each such order's history records the paying waiter or owner, with the reason "Served when the bill was paid", and an `OrderStatusChanged` event is emitted.
   - PLACED, ACCEPTED and PREPARING orders still block payment, and then nothing is served: the whole action rolls back.
   - Without the option, READY orders block payment, and the message names the option.
   - Tested: payment with the option; refusal without it; each blocking state.
3. **Phase 7 requirement (recorded here; see the Phase 7 notes below):** staff WebSocket connections end with the 15-minute access token.

Confirmations requested in the review:

- **(a) Stuck placements:** a scheduled job exists. `AbandonedPlacementSweeper` runs every 60 s (`tabletap.ordering.sweep-interval-ms`). It releases the stock of placements left PENDING for longer than `abandon-after` (5 min) and marks their keys ABANDONED; a retry is not needed.
  - New tests: a stuck placement is still held at 4 minutes and released after 5, using a controlled clock rather than back-dated rows; and the job is registered with Spring's scheduler at a 1-minute fixed delay.
- **(b) Timing tests:** first fixed with sleeps (event counting) and a wait for real token expiry. Both are now redone without fixed sleeps:
  - **Billing events:** waited for with Awaitility, and a duplicate is ruled out with Awaitility's `during` (the count must hold steady).
  - **Token expiry:** the application clock in tests is a `MutableClock` (real time plus an offset). The test moves it two minutes forward instead of waiting. It proves delivery to a second connection that is still valid, then uses Awaitility's `during` to check that the expired connection never receives the message.
  - **Subscription readiness:** the fixed 300 ms "let the subscription settle" sleeps in the realtime tests are replaced by waiting until the broker's subscription registry holds the subscription.
  - **Other negative checks** ("this table hears nothing") now first wait for a positive signal on another connection, then use Awaitility's `during`.

**Follow-up (approved with DR-019):** the three remaining fixed sleeps in earlier phases' tests are gone, and the test tree now has no `Thread.sleep`:
- the OTP resend cooldown test moves the controlled clock past the cooldown;
- the duplicate-email and the reject/cancel-release tests use Awaitility's `during`;
- the expired-code test calls the email consumer directly, so it has decided before the assertion.

**Error format addition:** `ApiError` gains an optional `details` field, omitted from the JSON unless set. It is used only for `SPLIT_CHANGED`; every other error is unchanged (`error`, `message`, `traceId`).

## Notes for Phase 7 (frontend)

- **Reconnect on token refresh:** a WebSocket connection stops receiving messages when its access token expires (DR-014). Staff access tokens last 15 minutes and diner tokens 3 hours. Every screen must therefore:
  1. refresh the access token before it expires;
  2. reconnect the WebSocket with the new token and resubscribe;
  3. after every reconnect, including network drops, re-fetch current state over REST: open orders for the kitchen, open orders, calls and bills for waiters, and the session and bill for diners.
  - Messages are not replayed (DR-015), so step 3 is what guarantees the kitchen never misses an order.
  - Pushes carry `eventId`; ignore ones already seen.
- **Bill split edits:** send `version` with every change. On `409 SPLIT_CHANGED`, show `details` (the current split) and let the diner decide again.

## Decisions made while unattended (Phases 3–5, night of 2026-12-22)

The owner approved working through Phases 3, 4 and 5 without stopping, on these terms: record each question that would normally be asked, together with the choice and the reasoning. Each item below was decided following CLAUDE.md and is open to review.

### Phase 3

**U1. How does a diner join the table session?**
- Options: an explicit `POST /api/v1/diner/session` after sign-in, or identity opening and joining the session while verifying the code.
- Chosen: the explicit endpoint, which is repeatable.
- Why: identity would otherwise have to call ordering, a new cross-module dependency. Hard rule 6 prefers ordering to own its sessions. The frontend calls join once after sign-in.

**U2. How are diner tokens revoked when the QR token is rotated?**
- Options: a synchronous generation check per call, or an event-driven revocation.
- Chosen: the synchronous check; diner tokens carry a `tgen` claim (DR-011).
- Why: the owner required rotation to stop ordering "even with a valid 3-hour token", and an event would leave a window where it doesn't. Changes made to earlier phases for this:
  - catalog: `tables.token_generation` (migration V2), `TableRef.tokenGeneration` and `TableDirectory.findById`;
  - identity: puts `tgen` in diner tokens;
  - common: `AuthenticatedUser` now carries `tableGeneration` and `tokenId`.

**U3. What does "cannot order once the session is closed" mean if the table later has a new session?**
- Chosen: a diner token joins exactly one session. After it closes, that token can't order or join the next session; the diner signs in again.
- Why: otherwise a token from an earlier party could order onto the next party's bill, which is exactly what the instruction guards against.

**U4. Where does the cart live?**
- Chosen: on the client. The placed order carries its lines.
- Why: the brief's data model has no cart table, and a server cart would add state without adding a rule. The server validates the whole cart at placement.

**U5. How does a session close before billing exists?**
- Chosen: waiters and owners can close a session only if nothing in it is billable (every order, if any, was rejected or cancelled). Otherwise the answer is `409 SESSION_HAS_ORDERS`. Sessions with orders close when their bill is paid (Phase 5).
- Why: the brief closes a session when its bill is paid, and this keeps that the only way to close one with billable orders.

**U6. Who may make each order transition?**
- Kitchen: ACCEPTED, PREPARING, READY and REJECTED.
- Waiter: SERVED and CANCELLED.
- Diner: CANCELLED, on their own orders only.
- Owner: anything valid.
- Why: this follows the roles table in the brief. The brief doesn't say who cancels, so diners (their own orders) and floor staff can; the kitchen rejects instead.

**U7. How is stock released after REJECTED or CANCELLED?**
- Chosen: catalog consumes `OrderStatusChanged`, rather than ordering calling catalog synchronously (DR-013).
- Why: it is reliable through the outbox and idempotent.

**U8. What exactly are the idempotency semantics?**
- Chosen (DR-012):
  - Replays return `201` with `Idempotent-Replayed: true`.
  - Rejections are remembered per key.
  - A concurrent duplicate gets `409 ORDER_IN_PROGRESS`.
  - Unfinished placements are taken over after 30 s and abandoned (stock released) after 5 min. Both delays are configurable.
- Why: the brief's rule ("a repeat request with the same key returns the original result") applied to every outcome. The takeover and abandon timings are design choices, not measurements.

**U9. Should catalog reservations join the caller's transaction?**
- Chosen: no. Reservations always run in their own transaction (`REQUIRES_NEW`).
- Why: they are another service's operation. Joining would let a stock rejection mark ordering's transaction rollback-only, and would behave differently from microservices mode.

**U10. How should the dependency cycle found at startup be resolved?**
- The cycle: event bus → handlers → stock service → outbox → relay → event bus.
- Chosen: the in-memory bus now looks its handlers up after the context is built (still failing startup if one is misconfigured), instead of in its constructor.
- Why: handlers will often depend on services that publish events, so the bus is the right place to fix it.

**U11. Can every diner at a table see all of the table's orders?**
- Chosen: yes. Each order is marked `placedByMe`.
- Why: the party shares one bill and one session (and the by-items split in Phase 5 needs it). Only the diner who placed an order can cancel it.

### Phase 4

**U12. How does a WebSocket client authenticate?**
- Options: the token in the query string, a cookie, a one-time ticket, or a header on the STOMP CONNECT frame.
- Chosen: a header on the CONNECT frame (DR-014).
- Why:
  - A query string leaks into logs.
  - The API has no cookies by design (DR-003).
  - A ticket adds state and a round trip.
- Note: the JWT decoder's default clock-skew tolerance (60 s) applies at CONNECT, as it does for REST.

**U13. Which topics exist?**
- Chosen: the three in `RealtimeTopic` (kitchen, waiters, table), plus a restaurant-wide `menu` topic.
- Why: when an item sells out, diners currently browsing should see it live ("availability" in the brief). The menu topic carries no private data, so every role at the restaurant may listen.

**U14. What happens when a connection's token expires?**
- Chosen: messages stop at expiry; the client reconnects with a refreshed token.
- Why: otherwise a deactivated staff member, or a diner whose session closed, would keep receiving updates for as long as the socket stayed open.

**U15. How should repeated and concurrent calls behave, and how should they be limited?**
- Chosen (DR-016): one open call per session, repeats return it; 3 new calls per table per 10 minutes. Both are configurable.
- Why: the limit is per table, as in the brief. The value is a design choice, not a measurement.

**U16. Where do waiter calls live?**
- Chosen: in the ordering module (`ordering.waiter_calls`).
- Why: the brief lists call-waiter requests under ordering's responsibilities and `waiter_calls` in its data model. Realtime only pushes.

**U17. Is a new event needed for acknowledgements?**
- Chosen: yes, `WaiterCallAcknowledged`.
- Why: other waiters' alerts must clear and the table must learn someone is coming. The brief's event list is a minimum set.

Also in Phase 4: the in-memory broadcaster now looks up its deliveries on first use, for the same reason as U10. Without this, the WebSocket delivery was missing, because it was created after the broadcaster.

### Phase 5

**U18. Is the bill frozen when it is requested?**
- Chosen: no. It stays live until paid; diners may still order (DR-017).
- Why: one source of truth, and a late dessert simply appears on the bill. Freezing would need re-requests and stale-total handling.

**U19. When can a bill be marked paid?**
- Chosen: only when every order is served, rejected or cancelled (`ORDERS_IN_PROGRESS` otherwise). *Changed in review: READY orders can be served as part of the payment (`serveReadyOrders`).*
- Why: an order still cooking could otherwise be paid for and then cancelled, or left off the record. The waiter serves or cancels it first.

**U20. Who sets the split, and how are diners identified?**
- Chosen: any diner at the table, a waiter or the owner, with the last change winning. Diners are "Diner n" in join order. *Changed in review: optimistic concurrency with a split version instead of last change wins.*
- Why: the brief says "split equally or by items" without an owner. Showing emails would expose other diners' personal data (organisation PII rule).

**U21. How are leftover paise handled?**
- Chosen: one each to the first shares, or to the earliest-joined sharer of an item (DR-018).
- Why: exact totals in integer paise, and the same amounts on every screen.

**U22. Must a diner request the bill before it can be paid?**
- Chosen: no. The waiter can mark it paid directly (a table may just walk to the counter).
- Why: the brief only requires the waiter to mark it paid. Repeating "paid" is safe and returns the paid bill.

**U23. What is the range for an equal split?**
- Chosen: 2–50 ways, independent of the number of signed-in diners.
- Why: not everyone at a table signs in. 50 is a sanity bound (a chosen value).



## Phase 6: Microservices mode (approved 2026-12-23, with the changes under "Owner review of Phase 6" above)

### Built
- **Six services from the same modules:**
  - `apps/identity-service`, `catalog-service`, `ordering-service`, `realtime-service` and `notification-service` (ports 8081–8085). Each has its own PostgreSQL database (`tabletap_<module>`) and runs the same module code as combined mode.
  - `apps/gateway` (port 8080) is the one public entry point.
  - Switching mode is configuration only: the `microservices` profile plus `tabletap-microservices.yml`. Business code is unchanged, apart from the catalog outage handling in ordering described below.
- **Catalog over HTTP (DR-020, DR-021, DR-022):**
  - Catalog's interfaces moved to `modules/catalog-api`, which also holds the HTTP contract. `modules/catalog-client` implements those interfaces with a `RestClient` HTTP interface.
  - Catalog serves `/internal/v1/catalog/**`, protected by a shared service token (`X-Internal-Token`, compared as SHA-256 digests). The gateway strips that header from client requests.
  - Resilience4j provides connect and read timeouts, retry only on transient failures, and a circuit breaker. An unreachable catalog becomes `503 SERVICE_UNAVAILABLE` with `Retry-After`.
  - Ordering releases the idempotency key on a catalog outage, so a retry with the same key can proceed. A lost reservation response is recovered by the existing takeover rule.
- **RabbitMQ (DR-023):**
  - One topic exchange with routing key `<Type>.v<N>`.
  - One durable queue per consumer, each with its own dead-letter queue.
  - Publisher confirms are on. A failed delivery is retried with exponential backoff (4 attempts), then dead-lettered.
  - The outbox relay treats a broker outage as "try later" (`EventBusUnavailableException`): it does not count attempts, so an outage of any length never parks events.
- **Redis (DR-024, DR-025, DR-026):**
  - **Cache:** keys carry a per-restaurant generation, so invalidation is one `INCR`.
  - **Rate limits:** Bucket4j with Lettuce; buckets are shared across instances and fail open (replaced in the owner review by per-instance limits in memory).
  - **Live updates:** fanned out across realtime instances by pub/sub, with local delivery if publishing fails. Subscription retries in the background, so realtime starts even when Redis is down.
- **Tokens (DR-027):**
  - Services verify JWTs against identity's JWKS.
  - The gateway also checks signature, expiry and audience, and rate-limits per client IP. Authorisation stays in the services.
- **Health (DR-028):** readiness depends on PostgreSQL only. RabbitMQ and Redis outages degrade the services (the outbox holds events; cache, limits and fan-out fall back) instead of taking them out of rotation.
- **WSL scripts:**
  - `scripts/install-deps.sh` (sudo, run by the owner) installs PostgreSQL 18 from the PostgreSQL apt repository, plus RabbitMQ and Redis from Ubuntu. It creates one database role, five databases, and a RabbitMQ vhost and user (no management UI access).
  - `start-microservices.sh` and `stop-microservices.sh` build once, start the six services in the background with the Maven wrapper, write `logs/<service>.log`, wait for readiness, and stop gracefully.
  - Configuration comes from `.env.microservices` (gitignored); `.env.microservices.example` is committed.
- **Optional Docker:** `docker-compose.microservices.yml` with `docker/service.Dockerfile`. CI validates it with `docker compose config`; nothing Docker-related runs locally.
- **Architecture rules:**
  - Clients may depend only on their module's API.
  - `platform/*` may depend on no module.
  - Each rule is checked against a fixture that breaks it.
- **Tests:** `./mvnw clean verify` runs 362 tests (up from 286 at the end of Phase 5), all passing with no Docker, RabbitMQ or Redis running. New:
  - **Catalog client:** 8 tests against a stub HTTP server (timeouts, retries, circuit breaker, 404).
  - **Combined-app tests:** the internal catalog API and its token (4); ordering during a catalog outage (4: unreachable, lost response, release failure, retry with the same key).
  - **Outbox:** an outage never parks events.
  - **RabbitMQ topology:** 3 tests.
  - **Redis and RabbitMQ unavailable:** 5 tests showing the degraded behaviour.
  - **Gateway routing:** 20 tests (routes, header stripping, token checks, error format).
  - **Service startup:** one test per service with RabbitMQ and Redis down. Sign-up still succeeds and its event waits in the outbox.
- **Run against the real dependencies on this machine (2026-12-23):**
  - The `containers` tests passed against RabbitMQ 3.9.27 and Redis 6.0.16 installed in WSL (`TABLETAP_TEST_*_URI`): RabbitMQ 3, Redis 4, gateway rate limit 1. In CI they run against RabbitMQ 4.1 and Redis 8 in Testcontainers.
  - `scripts/start-microservices.sh` started all six services.
  - The `microservices-e2e` test passed through the gateway: owner sign-up, the restaurant created in catalog from the event, menu and table, the kitchen screen over WebSocket, diner sign-in with the code from the notification log, order, kitchen states pushed live, bill and payment.
  - The first e2e run failed: the kitchen screen's STOMP connection did not complete within the test client's fixed 5 s wait. The next run passed unchanged. The likely cause is the first connection to a cold realtime service (first JWKS fetch); this is an inference, since no refusal was recorded. The e2e test then waited up to 20 s for that connection, and the next run passed. (Replaced in the owner review by waiting for every service to be ready.)
  - The stack stopped cleanly with `scripts/stop-microservices.sh`.

### Decisions
- DR-020 to DR-028 in `docs/DESIGN.md`.

### Deviations from the brief (approved; 6 and 7 replaced in the owner review)
1. **Jaeger is not installed yet:** it comes with tracing in Phase 8 and will be added to `install-deps.sh` then.
2. **Older broker versions in WSL:**
   - RabbitMQ (3.9.27) and Redis (6.0.16) come from Ubuntu 22.04's packages, older than CI's RabbitMQ 4.1 and Redis 8; PostgreSQL 18 comes from the PostgreSQL apt repository.
   - The code uses no feature newer than those versions, and the tests passed against both sets.
   - RabbitMQ 3.9 no longer gets upstream support; installing RabbitMQ's own apt repository would bring 4.x, at the cost of a longer setup script.
3. **Resilience4j without its Spring Boot starter:** the core modules are configured in code (DR-022). The starter is configured through annotations and properties, and was not needed.
4. **The gateway does not depend on `common`:** `common` is Servlet-based and the gateway is reactive. Its small JSON error writer duplicates the error format.
5. **Internal service token (DR-021):** a shared secret, not per-service credentials or mTLS. Acceptable for a local demo; a real deployment would use per-service identities.
6. **Rate limits fail open (DR-025):** when Redis is down, OTP, login and call-waiter requests are not limited, rather than refused.
7. **One extra HTTP call per diner request:** in microservices mode, each diner request to ordering, and each diner WebSocket connection or subscription in realtime, makes one HTTP call to catalog. The call confirms the table still exists and its QR token has not been rotated since sign-in. In combined mode the same check is an in-process call. Caching it would delay token revocation, so it is not cached for now.

## Phase 5: Billing (approved 2026-12-23, with the changes under "Owner review" above)

### Built
- **Bill (DR-017):**
  - Live from the session's billable orders: lines with who ordered them, the total, orders still in progress, and the shares.
  - Diners ask for the bill (`BillRequested`, alerting the waiters once) and choose a split. Waiters and owners see the bill, list bills (filtered to requested or by status) and can also set the split.
- **Splits (DR-018):** whole table, equal (2–50 ways), or by items with shared lines; leftover paise go deterministically to the first shares.
- **Paid at the counter:** waiters and owners only; there is no payment integration.
  - Requires every order to be served, rejected or cancelled.
  - Records the total and the shares, closes the session (which withdraws open waiter calls) and emits `BillPaid`.
  - Repeating it is safe.
  - After payment, the diners' tokens can't order or change the split; they can still see the paid bill.
- **Live:** `BILL_REQUESTED` and `BILL_PAID` are pushed to the waiters and the table.
- **Tests:** 279 in total, all passing without Docker. New:
  - Split unit tests, including a randomised check that shares always add up to the total.
  - Billing over HTTP: full flow; repeated parallel payment; payment waits for orders in progress and leaves out void orders; nothing to bill; invalid splits; staff split and list; roles; tenant isolation; an order racing the payment.
  - A realtime test for the bill pushes.
- **Test reliability:** the first full Phase 5 run had two timing failures in tests, not in the product. The billing test counted events before the outbox relay had delivered them, so it now waits for them. The expiry test had a 1–2 s token window that a loaded run could overrun, so it now waits until the actual expiry plus a margin, and also fails if a push is ever duplicated. The full suite then passed twice in a row.

### Decisions
- DR-017 and DR-018 in `docs/DESIGN.md`, plus U18–U23 above.

### Deviations from the brief
- None. The brief's `bills` and `bill_shares` tables are joined by `bill_item_assignments`, which stores who shares which item for by-item splits.

## Phase 4: Realtime (approved 2026-12-23)

### Built
- **WebSocket:**
  - STOMP at `/ws`. JWT on the CONNECT frame (DR-014).
  - Topics `/topic/restaurants/{rid}/kitchen`, `/waiters`, `/tables/{tableId}` and `/menu`, authorised per role, table and restaurant. A diner also needs the table's current QR generation.
  - Clients cannot send. Messages stop at token expiry.
  - Heartbeats every 10 s (a chosen value). Frames are limited to 16 KiB.
- **Pushes (DR-015):**
  - Order placed and order status changed go to the kitchen, the waiters and the order's table.
  - Waiter called and acknowledged go to the waiters and the table.
  - Item availability goes to the menu topic.
  - Each push carries `type`, `eventId`, `occurredAt` and `data`.
  - Consumers are idempotent (`realtime.processed_events`).
- **Call waiter (DR-016):** diners call (optional note, up to 100 characters); waiters and owners list and acknowledge.
  - At most one open call per session; simultaneous taps are serialised.
  - Rate-limited per table.
  - Closing the session withdraws its open calls.
- **Tests:** 261 in total, all passing without Docker. New:
  - Realtime, over real WebSocket connections: live delivery to the kitchen, waiters and table; another table hears nothing; availability on the menu topic; a duplicate pushed once; missing or invalid token refused; the subscription matrix; a rotated QR refused; expiry; SEND refused.
  - Waiter calls: the full round trip live; repeat and simultaneous calls; the rate limit; roles; tenant isolation; closed or revoked tables.
  - Unit tests for the topic rules.

### Decisions
- DR-014 to DR-016 in `docs/DESIGN.md`, plus U12–U17 above.

### Deviations from the brief
- None. `spring-boot-starter-websocket` is the brief's "Spring WebSocket with STOMP".
- The event set gains `WaiterCallAcknowledged`; the brief's list is a minimum.

## Phase 3: Ordering core (approved 2026-12-23)

### Built
- **Table sessions:**
  - Diners join the table's open session, and the first diner opens it. A partial unique index allows only one open session per table, and parallel first joins get the same session.
  - Each diner token is bound to one session (U3) and to the table's QR generation (U2, DR-011).
  - Staff can list and view sessions. Waiters and owners can close a session that has nothing to pay for (U5).
- **Orders:**
  - Diners place a cart (up to 30 lines, 1–20 each, optional notes) with a required `Idempotency-Key`.
  - Names and prices are copied at placement, so later menu edits don't change an order.
  - Stock is reserved atomically through catalog, and placement is idempotent end to end (DR-012), with takeover and a sweeper for interrupted placements.
- **State machine:** the brief's transitions only, with roles per transition (U6). Every transition is stored with actor, role, reason and time. Concurrent changes are applied one at a time (row lock), so only one wins.
- **Events:** `OrderPlaced` and `OrderStatusChanged`, through ordering's outbox. Catalog releases stock on REJECTED and CANCELLED (DR-013).
- **Queries:**
  - Staff: orders, filterable by status (repeatable) and session, oldest first, paginated; order detail with history.
  - Diners: their session and all of its orders, marked `placedByMe`.
- **Tests:** 242 in total, all passing without Docker. New:
  - Sessions: shared, parallel joins, not joined, closed (the owner's case), rotated (the owner's case), table removed, close rules, roles.
  - Placement: prices fixed, key required, replay, key reused with a different body, parallel duplicates, 16 diners racing for 5 portions, remembered rejections, unavailable and foreign items, validation, takeover after a crash, sweeper.
  - Lifecycle: full flow with history and events, invalid transitions, role matrix, reject and cancel releasing stock, a diner can't cancel others' orders or after PREPARING, parallel transitions, a reject/cancel race releasing once, the kitchen list, table visibility.
  - Tenant isolation for orders, sessions and diners.
  - Unit tests: the state machine, exhaustively, and the request fingerprint.

### Decisions
- DR-011 to DR-013 in `docs/DESIGN.md`, plus U1–U11 above.

### Deviations from the brief
- None in scope. The earlier modules changed as listed in U2, U9 and U10. The new endpoints are listed in the README.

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
