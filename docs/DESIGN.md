# TableTap system design

**Status:** in progress. The decision log grows phase by phase; the remaining sections are written in Phase 8, with load-test results recorded only from real runs.

## Contents
1. Requirements and non-functional targets (Phase 8)
2. Capacity estimates (Phase 8)
3. Architecture diagram (Phase 8)
4. Data ownership per service (Phase 8)
5. Scaling approach (Phase 8)
6. Consistency model: outbox, idempotency (Phase 8)
7. Failure modes and how each was tested (Phase 8)
8. Load-test results (Phase 8)
9. [Decision log](#9-decision-log)

## 9. Decision log

Each record states the choice, the alternative, why, and what it costs. Records are added when a decision is made and are not rewritten later; a reversal gets a new record that points back.

### DR-001: Refresh tokens in the JSON body, not cookies (Phase 1)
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
  - On every diner ordering call, ordering asks catalog (`TableDirectory.findById`) whether the table still exists and is on that generation; if not, it answers `403 TABLE_ACCESS_REVOKED`.
  - Each diner token (its `jti`) joins exactly one table session. Once that session closes, the token cannot order or join another session (`409 TABLE_SESSION_CLOSED`); the diner signs in again.
- **Alternative:**
  - A catalog event (`TableTokenRotated`) that ordering consumes to revoke memberships. This is eventually consistent, so there is a window after rotation in which old tokens still work.
  - Or short-lived diner tokens with refresh.
- **Why:** the owner's instruction was explicit: rotation and session close must stop ordering even with an unexpired 3-hour token. A synchronous check is exact. Ordering already depends on catalog synchronously for stock (DR-007), so this adds no new failure mode. Binding a token to one session stops a token from an earlier party being used on the next party's bill.
- **Cost:**
  - One extra catalog lookup per diner call (an in-process primary-key query in combined mode; an HTTP call in microservices mode, which Phase 6 protects with timeouts and a circuit breaker).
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

