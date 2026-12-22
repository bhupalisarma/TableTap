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
