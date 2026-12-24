# Deploying TableTap (combined mode)

The hosted setup, as the brief says (DR-051 to DR-056 explain the choices):

| Part | Where | What runs there |
|---|---|---|
| Backend | Render, free web service, Docker | The combined app (every module in one process), built by Render from the repo's `Dockerfile` |
| Database | Neon, free plan | PostgreSQL, one schema per module, created and migrated by the app at startup |
| Frontend | Vercel | The static React build from `frontend/`. Vercel also forwards `/api/*` to Render |

```
Browser ── https://<app>.vercel.app ──► Vercel ── static files (SPA)
   │                                       └── /api/*  ──► Render (combined app) ──► Neon
   └── wss://<backend>.onrender.com/ws ───────────────────► Render (WebSocket, direct)
```

The API goes through the frontend's own domain, so the staff refresh-token cookie is first-party (DR-051). Vercel does not proxy WebSocket connections, so live updates connect to Render directly, with the access token (DR-052).

**Nothing in this file is a secret.** Every value below is an example of the format. Real values go only into the Render and Vercel dashboards, never into the repo.

Provider facts quoted here were taken from the providers' documentation on 2026-12-24 (Phases 9a and 9a.1), and may have changed since:
- [Render free instances](https://render.com/docs/free)
- [Render web services](https://render.com/docs/web-services)
- [Neon plans](https://neon.com/docs/introduction/plans)
- [Neon connection pooling](https://neon.com/docs/connect/connection-pooling)
- [Vercel rewrites](https://vercel.com/docs/rewrites) (including its `routes` transform that sets a request header)
- [Vercel project configuration](https://vercel.com/docs/project-configuration/vercel-json)
- [Neon scale to zero](https://neon.com/docs/introduction/scale-to-zero)
- [Vercel limits](https://vercel.com/docs/limits)

They are not measurements of this app.

## 1. Environment variables

### Render (backend)

The app refuses to start if any required variable is missing or unsafe, and names every problem in one message (`ProductionSettingsCheck`, DR-053).

| Variable | Secret | Required | What it is for | Example format |
|---|---|---|---|---|
| `SPRING_PROFILES_ACTIVE` | no | set by the image | `combined,prod`. The `Dockerfile` sets it; don't override it | `combined,prod` |
| `DB_URL` | no¹ | yes | Neon's **direct** (not `-pooler`) host, as JDBC, with SSL required | `jdbc:postgresql://ep-cool-name-123456.eu-central-1.aws.neon.tech/tabletap?sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory&channelBinding=require` |
| `DB_USERNAME` | no | yes | Neon role | `tabletap_owner` |
| `DB_PASSWORD` | **yes** | yes | Neon role's password | (from the Neon console) |
| `DB_POOL_SIZE` | no | no | Most database connections the app opens; default `5`. None stay open while the app is idle (DR-055) | `5` |
| `JWT_PRIVATE_KEY` | **yes** | yes | Signs access tokens. RSA, at least 2048 bits, PKCS#8 PEM. One line with literal `\n` is accepted | `-----BEGIN PRIVATE KEY-----\nMIIEv...\n-----END PRIVATE KEY-----` |
| `OTP_HMAC_SECRET` | **yes** | yes | Keys the hashes of diner sign-in codes; at least 32 characters | 64 random characters |
| `METRICS_TOKEN` | **yes** | yes | Bearer token for `/actuator/prometheus` (DR-047); at least 32 characters | 64 random characters |
| `FRONTEND_ORIGIN` | no | yes | The Vercel site's origin, exact, `https://`, no path. Allowed by CORS and for the WebSocket handshake | `https://tabletap.vercel.app` |
| `FRONTEND_BASE_URL` | no | yes | The Vercel site's URL, used in invitation links and table QR codes, `https://` | `https://tabletap.vercel.app` |
| `EMAIL_FROM` | no | yes | Sender of sign-in codes and invitations, a verified sender at the email provider | `TableTap <no-reply@example.com>` |
| `SPRING_MAIL_HOST` | no | yes | SMTP server of the transactional email service | `smtp.example.com` |
| `SPRING_MAIL_PORT` | no | yes | SMTP port (STARTTLS) | `587` |
| `SPRING_MAIL_USERNAME` | no¹ | yes | SMTP user | `apikey` |
| `SPRING_MAIL_PASSWORD` | **yes** | yes | SMTP password or API key | (from the email provider) |
| `TABLETAP_PROCESSEDEVENTS_RETENTION` | no | no | Duplicate-event memory (DR-049); default `7d`, at least `1d` | `7d` |
| `TABLETAP_OUTBOX_POLL_INTERVAL` | no | no | The outbox's fallback check (DR-055); default `10m`. It touches the database only when there is something to retry | `10m` |
| `TRUSTED_PROXY_SECRET` | **yes** | no; **leave unset** until step 6 | Proves a request came through Vercel, so the visitor's address can be taken from a forwarded header (DR-056). At least 32 characters, the same value as on Vercel | 64 random characters |
| `TRUSTED_PROXY_CLIENT_IP_HEADER` | no | no | The forwarded header holding the visitor's address; default `X-Real-IP`. Change only if step 6 shows another header | `X-Real-IP` |
| `PORT` | no | set by Render | Port the app listens on; Render sets it (default 10000) | (leave to Render) |

¹ Not a secret by itself, but treat it as confidential: with the password it gives access.

Do **not** set any of these on Render:
- `SERVER_ADDRESS`: Render needs the app to listen on all interfaces (0.0.0.0).
- `TRACING_EXPORT_ENABLED`: no trace collector is hosted, so the check refuses `true`.
- Anything that switches on development helpers (`TABLETAP_IDENTITY_DEVSECRETS`, a `console` email sender, API docs): the check refuses them.

Generate the secrets on your own machine, and paste them only into Render:

```bash
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 | awk 'NF {printf "%s\\n", $0}'   # JWT_PRIVATE_KEY, one line
openssl rand -base64 48 | tr -d '\n'; echo                                                   # OTP_HMAC_SECRET
openssl rand -base64 48 | tr -d '\n'; echo                                                   # METRICS_TOKEN
openssl rand -hex 32                                                                         # TRUSTED_PROXY_SECRET (step 6)
```

Changing `JWT_PRIVATE_KEY` signs everyone out. Changing `OTP_HMAC_SECRET` invalidates sign-in codes that are still pending; they last 5 minutes anyway.

### Vercel (frontend)

| Variable | Secret | Required | What it is for | Example format |
|---|---|---|---|---|
| `VITE_WS_URL` | no | yes | The backend's WebSocket endpoint, `wss://`, the same host as the `/api` route. Read at build time | `wss://tabletap-api.onrender.com/ws` |
| `TRUSTED_PROXY_SECRET` | **yes** | no; **leave unset** until step 6 | Sent to Render in `X-TableTap-Proxy-Secret` on every `/api` request (DR-056). The same value as on Render | 64 random characters |

`frontend/vercel.json` forwards `/api/(.*)` to Render with a `routes` entry. That entry sets `X-TableTap-Proxy-Secret` from `$TRUSTED_PROXY_SECRET`, which Vercel's documentation describes for exactly this purpose. Until the variable is set, Vercel sends the literal text `$TRUSTED_PROXY_SECRET`, which the backend can never accept: the backend refuses a secret starting with `$`, so the feature stays off.

The backend's address for `/api` cannot be an environment variable: Vercel substitutes variables only in a transform's value, not in a destination (DR-052). It is written once in `frontend/vercel.json`, replacing `REPLACE-WITH-RENDER-SERVICE`. The Vercel build (`npm run build:vercel`) runs `tools/check-deploy-config.mjs` first. That check fails the build if:
- the placeholder is still there;
- `VITE_WS_URL` is missing or not `wss://`;
- the two point at different hosts.

The frontend has no secrets: everything in a Vite build is public.

## 2. Deployment steps, in order

Each step lists what to check before going on. Nothing here has been run yet. Phase 9a prepared the code and these steps only.

### Step 1: Neon database
1. Create a Neon project in the region nearest the Render region, and a database `tabletap`.
2. **Compute size:** set the compute to a fixed 0.25 CU (minimum and maximum). The free plan allows autoscaling up to 2 CU, and a larger compute uses the monthly compute hours faster (section 4).
3. Copy the **direct** connection details, not the `-pooler` host:
   - Neon's documentation says to use a direct connection for schema migrations.
   - Its pooled connections (PgBouncer, transaction mode) do not support session-level advisory locks, which Flyway uses.
   - The app keeps its own small pool, so it needs no second pool in front.
4. Write the JDBC URL as in the table above.

**Check:** connect once with `psql` using the same host, user and `sslmode=verify-full`. It must connect over SSL. Neon rejects connections without SSL, and the app refuses a `DB_URL` that does not require it.

**If `verify-full` fails from Java:** the URL's `sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory` makes the driver check Neon's certificate against Java's own trusted roots. If that is refused, use `sslmode=require`, which encrypts but does not verify the host. It is still accepted by the app's check. Record which one is used.

### Step 2: Database migrations (optional dry run)
The app runs every module's Flyway migrations at each startup, before it takes traffic (`ModuleMigrator`). Nothing has to be run by hand.

To see them succeed against Neon before the first deploy, run the app once from your machine against a **Neon development branch** (not the main branch):

```bash
./mvnw -q -DskipTests -pl apps/combined -am package
SPRING_PROFILES_ACTIVE=combined,local SERVER_ADDRESS=127.0.0.1 \
DB_URL='jdbc:postgresql://<branch host>/tabletap?sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory' \
DB_USERNAME=<role> DB_PASSWORD=<password> \
java -jar apps/combined/target/tabletap.jar
```

**Check:** the log shows each schema migrated:
- `identity`, `catalog`, `ordering`, `realtime`, `notification`;
- for each, `Successfully applied` or `Schema ... is up to date`.

Stop it with Ctrl+C, then delete the branch, or keep it for development. Never load demo data into Neon: `scripts/demo-data.sh` refuses any host other than localhost.

### Step 3: Render web service
1. New Web Service from the GitHub repository, language **Docker**, Dockerfile path `./Dockerfile` (the repo root), instance type **Free**.
2. Add every Render variable from section 1. `FRONTEND_ORIGIN` and `FRONTEND_BASE_URL` need the Vercel URL. If it is not known yet, use the expected `https://<project>.vercel.app`, and correct it after step 4.
3. Health check path: `/actuator/health/readiness`. Render's documentation describes health checks for zero-downtime deploys; the free-tier page neither lists nor excludes them. If the setting is offered, use this path.
4. Deploy.

**Checks** (`<backend>` is the service's `onrender.com` host):
- The deploy log ends with the app started. A configuration problem instead stops it with `The production configuration is incomplete or unsafe` and the list of variables.
- `curl -s https://<backend>/actuator/health/readiness` answers `{"status":"UP"}`.
- `curl -s https://<backend>/keepalive` answers `ok`.
- `curl -s -o /dev/null -w '%{http_code}\n' https://<backend>/v3/api-docs` answers `404`: API docs are off in production.
- `curl -s -H "Authorization: Bearer $METRICS_TOKEN" https://<backend>/actuator/prometheus | head -3` shows metrics; without the header it answers `401`.
- The log lines are JSON and contain no sign-in codes.

**Startup time:** on one core of a developer laptop, the app was ready in about 20 s (Phase 9a). Render's free instance has 0.1 CPU, and its startup time there has not been measured. Expect it to be much slower. Render also needs about a minute to wake a sleeping free service.

### Step 4: Vercel project
1. Edit `frontend/vercel.json`: replace `REPLACE-WITH-RENDER-SERVICE.onrender.com` in the `/api` route with the Render host from step 3. Commit it. (Done: the route points at `tabletap-itny.onrender.com`.)
2. New Vercel project from the repository.
   - Root Directory: `frontend`.
   - Framework, install and build commands and the output directory come from `vercel.json` (`vite`, `npm ci`, `npm run build:vercel`, `dist`).
3. Add `VITE_WS_URL=wss://<backend>/ws`.
4. Deploy. If the Vercel URL differs from what step 3 used, update `FRONTEND_ORIGIN` and `FRONTEND_BASE_URL` on Render; that redeploys the backend.

**Checks** (`<app>` is the Vercel URL):
- **The build passed its deploy-settings check:** `Deployment settings: /api goes to the same backend as VITE_WS_URL` is in the build log.
- **Deep links work:** `https://<app>/login` and `https://<app>/t/anything` load the app, not a 404. The second shows the table-not-found screen.
- **The API answers through Vercel, uncached:**
  - `curl -sI https://<app>/api/v1/public/tables/x` answers from the backend, with `Cache-Control` containing `no-store`.
  - Query strings arrive: as the owner, open the orders screen and change the time range. That request carries query parameters, and the list must change.
  - Vercel honours the backend's cache headers on proxied requests. The backend sends `no-store` on every API response, which `KeepAliveTest` checks.
- **The cookie arrives through the rewrite:** sign up as an owner in the browser. Then, in the developer tools:
  - `tabletap_refresh` is under the Vercel domain, with HttpOnly, Secure, SameSite Strict and Path `/api/v1/auth`;
  - reloading the page stays signed in;
  - signing out removes the cookie.

  Vercel's documentation does not say whether `Set-Cookie` passes through to external origins unchanged, so this is the check that proves it.
- **Live updates:** open the kitchen display and place an order from a table's QR link on a phone. The order appears without a reload, which proves the WebSocket reaches Render directly.
- **Email:** the owner invites a staff member. The email arrives, and its link opens `https://<app>/invite?...`.

### Step 5: Keep-alive ping
Render's free service sleeps after 15 minutes without inbound traffic, and takes about a minute to wake. Since Phase 9a.1 the app leaves the database alone while idle (DR-055), so a 24-hour ping keeps Render awake without keeping Neon awake (section 4).

To keep it awake:
- Use any HTTP cron or uptime service to send `GET https://<backend>/keepalive` every 10 minutes.
- The answer is the 2 bytes `ok`, with no token and no database access (DR-054), so monitors that limit response size accept it.
- Ping Render directly, not through Vercel.

**Checks:**
- After an hour of pings, the Render dashboard shows the service never went to sleep.
- **Neon sleeps between uses:** after about 10 quiet minutes, the Neon console shows the compute as idle (suspended), and it wakes on the next sign-in.
- After a day, Neon's usage page shows compute time roughly matching the hours the app was used, not 24 hours.

### Step 6: Trusted client addresses (after the first deploy; DR-056)
Per-IP rate limits (sign-up, login, diner codes) use the address the backend sees. Behind Vercel that is likely Vercel's address, shared by all visitors. The backend can take the visitor's address from a forwarded header instead, but only from requests carrying the shared secret, because anyone can call Render directly with a made-up header.

1. **Look at the real headers first, with the feature still off:**
   - On Render, set `LOGGING_LEVEL_COM_TABLETAP_COMMON_WEB=DEBUG`. This redeploys.
   - From your own machine, send one request through Vercel with a forged header: `curl -s -o /dev/null -H 'X-Real-IP: 203.0.113.9' https://<app>/api/v1/public/tables/x`.
   - In Render's log, find the line `Client address: seen=..., X-Real-IP=..., X-Forwarded-For=..., proxy secret ...`.
   - **Continue only if** `X-Real-IP` shows your real public address, not `203.0.113.9`. That means Vercel replaced the forged value.
   - If it shows `203.0.113.9`, try the same with `X-Forwarded-For`. If no header is set by Vercel alone, stop here: per-IP limits stay on the address the backend sees, and the per-email limits still apply.
2. Generate one secret (`openssl rand -hex 32`). Set it as `TRUSTED_PROXY_SECRET` on Vercel, then redeploy the frontend. Set the same value on Render, which redeploys the backend. If another header passed step 1, also set `TRUSTED_PROXY_CLIENT_IP_HEADER` on Render.
3. **Check:**
   - Repeat the curl through Vercel. The log line shows `proxy secret valid` and `used=<your address>`.
   - Call Render directly with a forged header and a wrong secret: `curl -s -o /dev/null -H 'X-Real-IP: 203.0.113.9' -H 'X-TableTap-Proxy-Secret: wrong' https://<backend>/api/v1/public/tables/x`. The log shows `proxy secret invalid` and `used=` an address that is not `203.0.113.9`.
4. Remove `LOGGING_LEVEL_COM_TABLETAP_COMMON_WEB` again. The debug line contains visitors' addresses, which are personal data.

To switch the feature off, delete `TRUSTED_PROXY_SECRET` on Render. Rotate it by changing it on both sides; requests in between fall back to the address the backend sees.

## 3. After deploying
- **Migrations:** every deploy, or restart, runs the new migrations before the app takes traffic. A failed migration stops the startup, and the previous version keeps serving if health checks are on. Migrations are only ever added, never edited (`MigrationBoundaryTest`).
- **Rotating a secret:** change it in Render, which redeploys. See section 1 for what each change ends.
- **Logs:** Render's log view; each line is JSON with a `traceId`, which error responses also return.

## 4. Free-tier limits that affect this app

The limits come from the providers' documentation on 2026-12-24. The estimates are arithmetic on them, not measurements.

### Neon compute hours with a 24-hour keep-alive (DR-055)
- **Budget:** the free plan includes 100 CU-hours per project per month, which is 400 hours of the smallest compute (0.25 CU). A compute that never sleeps would need about 186. Neon suspends a compute after 5 minutes of inactivity, which cannot be changed on the free plan, and wakes it in a few hundred milliseconds.
- **What the app does while idle (combined mode, since Phase 9a.1): it does not touch the database at all.**

  | Job | When it touches the database |
  |---|---|
  | Outbox relay | Right after a commit that wrote an event. Its fallback check (every 10 minutes) queries only if an event was written since its last run, a run left events unpublished, or the app has just started. Left-over events are retried after 1 s, 2 s, 4 s and so on, up to 10 minutes |
  | Abandoned-placement sweep | Every minute, but only within 7 minutes (abandon-after 5 minutes, plus two sweeps) of the last order placement or of the app's start |
  | Processed-events clean-up | Hourly, but only if events were handled since its last run |
  | Published-outbox clean-up | Only during relay runs that happen anyway |
  | Connection pool | Keeps no connection open: an unused one closes after one minute |
  | Render's health check (`/actuator/health/readiness`) and the keep-alive ping (`/keepalive`) | Never |

  `IdleDatabaseTest` proves the idle behaviour. With every database connection counted and the timers shortened, an idle app took no connection while the health check and keep-alive were called repeatedly. After activity, every job did its work, including delivering an event whose immediate relay had failed, and then the app went quiet again.
- **Estimate:** Neon is awake while the app is used, then for about 7 more minutes of sweeps and Neon's own 5 minutes before suspending. One short extra wake follows at the next hourly clean-up. Each burst of use therefore costs its own length plus roughly 15–20 minutes of compute.
  - A demo used a few hours a day stays far inside 400 hours.
  - A restaurant busy without breaks for 12 hours a day would use about 12.3 h × 31 ≈ 380 hours, close to the limit.
  - Check Neon's usage page after the first week (step 5).
- **If the limit is reached,** Neon suspends the compute until the next month, and the app answers with errors until then. Upgrading the plan, or pausing the keep-alive so Render also sleeps, are the remedies.

### Client addresses behind Vercel (DR-056)
- **Off by default:** until step 6, per-IP rate limits see the address the backend sees, likely Vercel's, so visitors share them. Per-email limits still apply.
- **Step 6** switches on trusted addresses after the real headers have been checked.
