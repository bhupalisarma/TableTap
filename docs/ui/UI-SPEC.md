# TableTap UI spec

This file goes with the screens in `docs/ui/screens/`. The screens show the layout, spacing, colours and wording. This file adds what the screens can't show: the design rules, which screen is used when, and the backend behaviour each screen depends on.

Rules for using it:
- Build what the screens show. Don't add features, fields or text they don't have.
- The screens use sample data (Café Aroma, Table 4, ₹740). The app shows real data from the API.
- Every backend detail below comes from the code as it was at commit `32e193a`, corrected by Claude Code's Phase 7 check. Items marked **(6.8)** were added in Phase 6.8: take their exact field names from the code. If the code disagrees with this file, the code wins: stop and report the difference instead of guessing.
- Routes marked *suggested* are not fixed by the backend. Use them unless there's a reason not to, and record it.

## 1. Design tokens

### Fonts
- **Display and dish names:** Cormorant Garamond, weights 500 and 600.
- **Everything else:** Inter, weights 400 and 500.

### Light colours (default)
| Use | Colour |
|---|---|
| Page background | `#FBF7F1` |
| Panel / soft fill | `#F3EBE1` |
| Table header fill | `#F8F2EA` |
| Main text | `#2B201A` |
| Secondary text | `#6F5F54` |
| Muted text | `#7A6A5E` |
| Sold-out text | `#7D6E63` (with line-through) |
| Borders | `#E2D6C8`, lighter `#EAE0D4` |
| Input border | `#DCCFBF` |
| Accent (terracotta) | `#B5543A` |
| Accent, dark | `#8E3F2B` |
| Veg | `#3F7D3A` (text on light fills `#2F5E2B`) |
| Success fill / border | `#E3EEDC` / `#C2D8B6` |
| Warning or error fill | `#FBEFEA`, badge fill `#F6E3DA` |
| Primary button | `#2B201A` fill, `#FBF7F1` text |

### Dark colours
Used by the kitchen display (dark by default, with a light-mode switch) and the diner menu's dark version. The diner menu follows the phone's setting (`prefers-color-scheme`); there is no switch on the diner screens (DR-043).

| Use | Colour |
|---|---|
| Page background | `#1D1714` |
| Card | `#2A221D` |
| Main text | `#F4EAE0` |
| Secondary text | `#B9A99C` |
| Muted text | `#A89888` |
| Borders | `#3A2F29`, lighter `#332A24` |
| Accent | `#E08A6F`, lighter `#EBA58E` |
| Veg | `#7DBA6F` |

### Shapes and sizes
- Buttons: fully rounded (pill). Main buttons are 56 px tall on phones, 44 to 48 px on desktop.
- Inputs: 12 px corner radius, 48 to 50 px tall.
- Cards: 16 to 18 px corner radius.
- Touch targets: at least 44 × 44 px.
- Money: the API sends paise. Show whole rupees as `₹240` and add paise only when there are any, like `₹246.67`.

## 2. Screens

| File | What it is | Who | Route |
|---|---|---|---|
| `diner/01-scan-and-sign-in.html` | Enter email after scanning | Diner | `/t/{tableToken}` (from the brief) |
| `diner/02-email-code.html` | Enter the 6-digit code | Diner | same flow |
| `diner/03-menu.html`, `03b-menu-dark.html` | Menu, light and dark | Diner | *suggested* `/t/{tableToken}/menu` |
| `diner/04-review-order.html` | Review and place order | Diner | *suggested* `…/order` |
| `diner/05-order-status.html` | All orders at the table, call waiter | Diner | *suggested* `…/orders` |
| `diner/06-bill-and-split.html` | Bill: whole table or equal split | Diner | *suggested* `…/bill` |
| `diner/07-split-by-items.html` | Bill: split by items | Diner | same screen, "By items" selected |
| `staff/01-staff-sign-in.html` | Sign in for owner, kitchen and waiters | Staff | *suggested* `/login` |
| `staff/02-owner-sign-up.html` | Create a restaurant | New owner | *suggested* `/signup` |
| `staff/03-accept-invite.html` | Set a password from an invite | Invited staff | `/invite#{token}` (from the code) |
| `staff/04-kitchen-display.html` | Kitchen board, tablet | KITCHEN | *suggested* `/kitchen` |
| `staff/05-waiter-tables.html` | Calls and table grid, phone | WAITER | *suggested* `/waiter` |
| `staff/06-table-detail-and-payment.html` | One table: serve, bill, mark paid | WAITER | *suggested* `/waiter/tables/{id}` |
| `owner/01-orders.html` | All orders, view only | OWNER | *suggested* `/owner/orders` |
| `owner/02-menu.html` | Menu table, availability | OWNER | *suggested* `/owner/menu` |
| `owner/03-add-or-edit-dish.html` | Dish form | OWNER | *suggested* `/owner/menu/{id}` |
| `owner/04-csv-import.html` | CSV preview with errors | OWNER | *suggested* `/owner/menu/import` |
| `owner/05-import-done.html` | Import finished | OWNER | same flow |
| `owner/06-tables-and-qr-codes.html` | Tables, QR codes | OWNER | *suggested* `/owner/tables` |
| `owner/07-staff.html` | Staff and invites | OWNER | *suggested* `/owner/staff` |
| `problems/*` | Error and end states (section 4) | — | shown in place of the normal screen |

`screens/index.html` links to every screen.

## 3. Behaviour by area

### Staff sign-in and routing
- `POST /api/v1/auth/login` returns `user.role`. The frontend routes by role: OWNER to the owner orders screen, KITCHEN to the kitchen display, WAITER to the waiter tables screen.
- After a page reload, `GET /api/v1/staff/me` returns the same user.
- There is no forgot-password feature. Don't show a link for one.
- Every staff and owner screen has **Sign out**, which calls `logout`.
- The access token lasts 15 minutes; use the refresh token to keep the session.

### Owner orders
- View only. **(6.8)** Filter by a time range ("today" computed in the browser's time zone) and status; use the per-status counts the API returns for the filter tabs.

### Owner sign-up
- `POST …/signup` needs `email` (valid, ≤254), `password` (10 to 64 characters, ≤72 bytes UTF-8), `displayName` (≤80, the "Your name" field) and `restaurantName` (≤120). All are required.
- Sign-up signs the owner in straight away. It's rate-limited per IP.

### Invites
- The email link is `{frontendBaseUrl}/invite#{token}`. Read the token from the `#` part.
- Preview and accept: `POST …/invitations/preview` and `POST …/invitations/accept`. Accept signs the person in.
- Accept needs `displayName` (the "Your name" field), the same rules as sign-up.
- **(6.8)** The preview returns `restaurantName`, used in "Join Café Aroma…". The expired and email-taken errors carry it in `details`.
- **410 `INVITATION_EXPIRED`:** show `problems/08-invite-expired.html`. Links last 72 hours.
- **404 `INVITATION_INVALID`:** used, revoked or unknown. Show `problems/09-invite-used-or-cancelled.html`.
- **`EMAIL_TAKEN` at accept:** the email belongs to staff at another restaurant. Show `problems/10-email-already-used.html`.

### Staff management (owner)
- The staff list returns active and deactivated members with an `active` flag.
- **Deactivate:** `POST /api/v1/staff/{id}/deactivate`. The owner account returns `409 CANNOT_DEACTIVATE`.
- **Reactivate:** `POST /api/v1/staff/{id}/reactivate`. Returns `409 STAFF_ALREADY_ACTIVE` or `409 CANNOT_REACTIVATE` (owner).
- **Invite:** owner only, roles KITCHEN or WAITER. Inviting a deactivated member's email returns `409 STAFF_DEACTIVATED`: tell the owner to reactivate them instead.
- **Resend:** invite the same email again. That cancels the old link and sends a new one.
- **Revoke:** `DELETE /api/v1/staff/invitations/{id}`, only while pending, otherwise `409 INVITATION_NOT_PENDING`.
- Invitations can show as expired in the list (field `status`).

### Diner sign-in (email code)
- The code is 6 digits and lasts 5 minutes.
- **Wrong code:** show the inline error on `problems/02-wrong-code.html`.
- **400 `OTP_LOCKED`** (5 wrong tries) or **400 `OTP_EXPIRED`:** show `problems/03-code-expired-or-locked.html`. Requesting a new code replaces the old one.
- **429 `OTP_COOLDOWN`** with `Retry-After`: a new code can't be sent for up to 60 seconds after the last one. Grey out the button and count down from `Retry-After`.
- **429 `RATE_LIMITED`:** limit of 5 codes per email per hour and 20 per IP per hour. Show a plain "Too many tries, try again later" message in the same style.

### Menu
- **(6.8)** Editing a dish can set its type back to "Not stated" (cleared). Use the way the code defines for clearing.
- **Saving the dish form (Phase 8):** `PUT /api/v1/menu/items/{id}/full` saves the details, the type, the availability switch and the stock in one request and one transaction, all or nothing (DR-044). Send `clearVeg: true` for "Not stated" on a typed dish, never with `veg`. Send `updateStock: true` with `stock` only when the owner changed the stock field (`stock: null` stops tracking), so portions reserved while the form was open are kept. A new dish is still `POST /api/v1/menu/items`.
- `veg` is optional. When it's empty, show no label: don't default to Veg.
- Sold-out dishes stay visible, greyed and struck through, and can't be added.
- Only availability changes are pushed live (menu topic, `ItemAvailabilityChanged`). Price, name, description and new dishes show the next time the menu loads.
- The UI lets only the owner change availability (owner menu screen and dish form). The API also allows kitchen staff, but the kitchen screen has no control for it.

### Placing an order
- Send an idempotency key with each order.
- **409 `INSUFFICIENT_STOCK`** or **409 `ITEMS_UNAVAILABLE`:** `details.itemIds` lists the refused items. Show `problems/04-not-enough-left.html` and name those items.
- The order goes to the kitchen as Placed.
- **Notes are per dish line**, not per order. Each line on the review screen has "Add a note for the kitchen"; the kitchen ticket shows the note under that dish.
- **(6.8)** Orders have a per-restaurant number ("Order 12"). Show it wherever the screens show one.

### Order status and kitchen
- States: `PLACED → ACCEPTED → PREPARING → READY → SERVED`. The kitchen can only reject an order while it is `PLACED`. The API accepts an optional `reason`; the UI doesn't send one.
- **Kitchen board columns:** New (Placed: Accept, Reject); Preparing holds Accepted orders (tagged "Accepted", button "Start preparing") and Preparing orders (button "Mark ready"); Ready.
- Orders carry no table label: take it from the list of table sessions.
- Rejected and cancelled orders are not on the bill. A rejected order shows `problems/05-order-rejected.html` in its card.
- For another diner's rejected or cancelled order, the "placed by" is unknown: show no "placed by" line on that card.
- **Call waiter:** rate-limited, `429 RATE_LIMITED` with `Retry-After`. Disable the button and say when it can be used again.
- "A waiter is coming to your table" is not restored after a reload (only open calls can be fetched). That's accepted.
- Order status changes, waiter calls, call acknowledgements, bill requests and bill paid are all pushed live to the table topic.

### Bill and split
- **Modes:** `NONE` ("Whole table": one share labelled "Whole table"); `EQUAL` (`ways` from 2 to 50, shares labelled "Share 1…N", not tied to diners); by items.
- **Split by items:** each order line starts with the diner who ordered it. Ticking more diners on a line shares it equally (`sharedBy: [{ orderItemId, dinerIds[] }]`). No per-unit quantities.
- **Labels:** diners have no names. Use the labels the API returns ("Diner 1", "Diner 2"…), and add "(you)" where the `me` flag is set.
- **Version:** every split change sends the `version` last seen. **409 `SPLIT_CHANGED`** returns the current split in `details` (mode, ways, sharedBy, version, shares); show it.
- **Endpoints:** diners use `PUT /api/v1/diner/bill/split`; staff use `PUT /api/v1/table-sessions/{id}/bill/split`.
- Split changes are pushed live (`BillSplitChanged`, table topic only). The payload has the split but no diners, lines or status, and no `me` flags: match shares on `dinerId` against the bill you already have.

### Waiter: serving and payment
- **Mark paid:** `POST /api/v1/table-sessions/{sessionId}/bill/paid` with optional `{ "serveReadyOrders": true }`.
  - If any order is Placed, Accepted or Preparing: **409 `ORDERS_IN_PROGRESS`**.
  - If there are Ready orders and the flag is false or missing: the same 409. The tick box "Also mark the ready orders as served" sends the flag.
  - `409 NOTHING_TO_BILL` (no billable orders) and `409 TABLE_SESSION_CLOSED` (already closed): plain messages.
  - A repeat call returns the paid bill with `Idempotent-Replayed: true`: treat it as success.
- Paying closes the table session.

### End of the visit
- After `BillPaid`, show `problems/07-bill-paid-table-closed.html`. The old diner token can still read its bill (read only).
- **409 `TABLE_SESSION_CLOSED`:** same screen. Scanning the QR again and signing in starts a new session.

### Access revoked (QR rotated or table removed)
- **403 `TABLE_ACCESS_REVOKED`** on any diner request, or a STOMP `ERROR` frame with `TABLE_ACCESS_REVOKED`: show `problems/01-qr-code-not-working.html`.

### CSV menu import (owner)
- **Preview:** `POST /api/v1/menu/import/preview`. Saves nothing and returns `{ valid, errors[], summary }`, and **(6.8)** the parsed rows with their action (create or update) for the preview table. Each error has `row`, `column`, `code` and `message`. Row 1 is the header; row 0 means the whole file.
- **Import:** `POST /api/v1/menu/import` with **the same file again**. Keep the file after preview so it can be sent on confirm.
  - **400 `MENU_IMPORT_INVALID`:** errors in `details.errors`.
  - **409 `MENU_CHANGED`:** nothing saved; tell the owner to try again.
- **Columns:** section, name, description, price (rupees), veg (yes/no), available (yes/no), stock (optional).
- **Limits:** 256 KiB, 500 rows, 30 previews or imports per restaurant per hour.
- **Sample file:** the API doesn't serve one. Ship `scripts/demo/cafe-aroma-menu.csv` as a static file for "Download sample CSV".
- **Dish already in another section:** reported as a row error; the import doesn't move dishes.

### Tables and QR codes (owner)
- Rotating a code stops the old QR working. It's allowed while diners are seated.
- **Removing a table:** `DELETE /api/v1/tables/{id}`. **409 `TABLE_HAS_OPEN_SESSION`** while a session is open. The screen only offers Remove on free tables and says "Settle the bill to remove this table" on seated ones.
- QR images come from the backend (ZXing) and need the access token: fetch each one and show it from memory. Don't generate QR codes in the frontend.
- Free/Seated isn't pushed live: refresh the table list when the screen opens and after actions.

## 4. Problem screens

| Screen | Shown when |
|---|---|
| `problems/01-qr-code-not-working.html` | `TABLE_ACCESS_REVOKED` (rotated or removed QR), or `404 TABLE_NOT_FOUND` (unknown table token) |
| `problems/02-wrong-code.html` | The diner enters a wrong code |
| `problems/03-code-expired-or-locked.html` | `OTP_EXPIRED`, `OTP_LOCKED`; countdown from `OTP_COOLDOWN` |
| `problems/04-not-enough-left.html` | `INSUFFICIENT_STOCK`, `ITEMS_UNAVAILABLE` |
| `problems/05-order-rejected.html` | An order becomes `REJECTED` |
| `problems/06-connection-lost.html` | The WebSocket drops; show the banner while reconnecting |
| `problems/07-bill-paid-table-closed.html` | `BillPaid`, `TABLE_SESSION_CLOSED` |
| `problems/08-invite-expired.html` | `INVITATION_EXPIRED` |
| `problems/09-invite-used-or-cancelled.html` | `INVITATION_INVALID` |
| `problems/10-email-already-used.html` | `EMAIL_TAKEN` at invite accept |

## 5. Realtime
- STOMP over WebSocket at `/ws`. Diners may subscribe to their own table's topic and the restaurant's menu topic.
- On reconnect, and after a token refresh, re-subscribe and re-fetch the open orders and the bill so nothing missed while offline is lost.
- While reconnecting, show the connection-lost banner. Hide it once connected again.

## 6. Not drawn, keep simple
These aren't in the screens. Build them plainly in the same style, without extra features:
- Loading states (a quiet placeholder, no spinners covering the page)
- Empty states (no orders yet, no tables yet, no staff yet)
- The kitchen display's light mode (the switch exists; use the light colours)
- The "Add dish" form (same as the edit form, empty, titled "Add dish")
- Owner screens on a phone (the layout already wraps; check it's usable)
