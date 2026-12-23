// The screens for the look check (tools/look-check.mjs), by part. Stubs answer the API with the designs'
// sample data: [method, path regex, status, body, headers?].

const err = (error, message, details) => ({ error, message, traceId: "look-check", ...(details ? { details } : {}) });
const TABLE = [["GET", /\/public\/tables\//, 200, { restaurantName: "Café Aroma", tableLabel: "Table 4" }]];
const OTP_SENT = (resend = 42) => ["POST", /\/diner\/otp$/, 202, { expiresInSeconds: 272, resendAfterSeconds: resend }];
const INVITE = ["POST", /\/invitations\/preview$/, 200,
  { email: "kitchen@cafearoma.example", role: "KITCHEN", expiresAt: "2026-12-26T10:00:00Z", restaurantName: "Café Aroma" }];

async function enterEmailAndSend(page) {
  await page.getByLabel("Your email").fill("you@example.com");
  await page.getByRole("button", { name: "Send code" }).click();
  await page.getByLabel("Digit 1").waitFor();
}

async function typeDigits(page, digits) {
  for (let i = 0; i < digits.length; i++) {
    await page.getByLabel(`Digit ${i + 1}`).fill(digits[i]);
  }
}

// ---- diner sample data (Café Aroma, Table 4) ----
const RID = "r-1", TID = "t-4";
const DINER_SESSION = {
  "tabletap.diner.look-check": JSON.stringify({ accessToken: "look", expiresAt: 4102444800000, restaurantId: RID,
    tableId: TID, tableLabel: "Table 4", restaurantName: "Café Aroma" }),
};
const item = (id, name, description, rupees, veg, available = true) =>
  ({ id, name, description, pricePaise: rupees * 100, available, veg });
const MENU = { restaurantName: "Café Aroma", version: 1, categories: [
  { id: "starters", name: "Starters", items: [
    item("paneer", "Paneer tikka", "Charred cottage cheese, mint chutney, pickled onion.", 240, true),
    item("kebab", "Hara bhara kebab", "Spinach and pea patties, crisp outside, soft within.", 210, true),
    item("c65", "Chicken 65", "Fiery fried chicken, curry leaves, green chilli.", 280, false, false),
    item("dahi", "Dahi puri", "Crisp shells, sweet curd, tamarind, sev.", 160, true)] },
  { id: "mains", name: "Mains", items: [item("dal", "Dal makhani", "Black lentils, slow cooked.", 260, true)] },
  { id: "breads", name: "Breads", items: [item("naan", "Garlic naan", "Tandoor bread, garlic butter.", 50, true)] },
  { id: "drinks", name: "Drinks", items: [item("chai", "Masala chai", "Spiced tea.", 60, true)] },
] };
const cart = (lines) => ({ "tabletap.cart.look-check": JSON.stringify(lines) });
const CART_ONE = cart([{ itemId: "paneer", name: "Paneer tikka", pricePaise: 24000, quantity: 1, note: "" }]);
const CART_TWO = cart([
  { itemId: "paneer", name: "Paneer tikka", pricePaise: 24000, quantity: 1, note: "Less spicy, no onion" },
  { itemId: "naan", name: "Garlic naan", pricePaise: 5000, quantity: 2, note: "" }]);
const SESSION = { id: "s-1", tableId: TID, tableLabel: "Table 4", status: "OPEN", openedAt: "2026-12-23T07:00:00Z",
  closedAt: null, diners: 3 };
const oi = (itemId, name, rupees, quantity) =>
  ({ itemId, name, unitPricePaise: rupees * 100, quantity, note: null, lineTotalPaise: rupees * 100 * quantity });
const order = (id, number, status, placedByMe, placedAt, items) => ({ id, number, sessionId: "s-1", status,
  totalPaise: items.reduce((n, i) => n + i.lineTotalPaise, 0), placedAt, updatedAt: placedAt, items, placedByMe,
  history: null });
const ORDER_12 = (status) => order("o-12", 12, status, true, "2026-12-23T08:09:00Z",
  [oi("paneer", "Paneer tikka", 240, 1), oi("naan", "Garlic naan", 50, 2)]);
const ORDER_7 = order("o-7", 7, "SERVED", false, "2026-12-23T07:10:00Z",
  [oi("c65", "Chicken 65", 280, 1), oi("chai", "Masala chai", 60, 2)]);
const DINERS = [{ id: "d1", label: "Diner 1", me: true }, { id: "d2", label: "Diner 2", me: false },
  { id: "d3", label: "Diner 3", me: false }];
const line = (orderItemId, orderId, name, rupees, quantity, orderedBy, sharedBy) => ({ orderItemId, orderId, name,
  quantity, unitPricePaise: rupees * 100, lineTotalPaise: rupees * 100 * quantity, orderedBy, sharedBy });
const BILL = (mode, extra) => ({ billId: "b-1", sessionId: "s-1", tableId: TID, tableLabel: "Table 4", status: "OPEN",
  requested: false, requestedAt: null, paidAt: null, totalPaise: 74000, ordersInProgress: 1, splitMode: mode,
  splitWays: null, splitVersion: 3, diners: DINERS, shares: [], ...extra,
  lines: [line(1, "o-12", "Paneer tikka", 240, 1, "d1", mode === "BY_ITEMS" ? ["d1"] : []),
    line(2, "o-12", "Garlic naan", 50, 2, "d1", mode === "BY_ITEMS" ? ["d1"] : []),
    line(3, "o-7", "Chicken 65", 280, 1, "d2", mode === "BY_ITEMS" ? ["d2"] : []),
    line(4, "o-7", "Masala chai", 60, 2, "d2", mode === "BY_ITEMS" ? ["d2", "d3"] : [])] });
const BILL_EQUAL = BILL("EQUAL", { splitWays: 3, shares: [
  { position: 1, label: "Share 1", dinerId: null, amountPaise: 24667, me: false },
  { position: 2, label: "Share 2", dinerId: null, amountPaise: 24667, me: false },
  { position: 3, label: "Share 3", dinerId: null, amountPaise: 24666, me: false }] });
const BILL_ITEMS = BILL("BY_ITEMS", { shares: [
  { position: 1, label: "Diner 1", dinerId: "d1", amountPaise: 34000, me: true },
  { position: 2, label: "Diner 2", dinerId: "d2", amountPaise: 34000, me: false },
  { position: 3, label: "Diner 3", dinerId: "d3", amountPaise: 6000, me: false }] });
const DINER_BASE = (orders, bill = BILL_EQUAL) => [
  ["POST", /\/diner\/session$/, 200, { session: SESSION, orders }],
  ["GET", /\/diner\/session$/, 200, { session: SESSION, orders }],
  ["GET", /\/diner\/waiter-calls\/open$/, 204],
  ["GET", /\/diner\/bill$/, 200, bill],
  ["GET", /\/menu$/, 200, MENU],
];
const TABLE_TOPIC = /\/tables\//;
const push = (type, data) => ({ type, eventId: `e-${type}`, occurredAt: "2026-12-23T08:10:00Z", data });

// ---- staff sample data ----
const staffUser = (role) => ({ id: `u-${role}`, email: `${role.toLowerCase()}@cafearoma.example`, displayName: role,
  role, active: true, restaurantId: RID, createdAt: "2026-12-01T00:00:00Z" });
const STAFF_SESSION = { "tabletap.staff.refreshToken": "look-check" };
const signedIn = (role) => [
  ["POST", /\/auth\/refresh$/, 200, { accessToken: "look", tokenType: "Bearer", expiresIn: 900, refreshToken: "look-check",
    user: staffUser(role) }],
  ["GET", /\/staff\/me$/, 200, staffUser(role)],
  ["GET", /\/restaurant$/, 200, { id: RID, name: "Café Aroma", createdAt: "2026-12-01T00:00:00Z" }],
];
const page = (items) => ({ items, page: 0, size: 200, totalItems: items.length, totalPages: 1 });
const LOOK_NOW = Date.now();
const minsAgo = (m) => new Date(LOOK_NOW - m * 60_000).toISOString();
const ko = (id, number, sessionId, status, placedMin, items, updatedMin = placedMin) => ({ id, number, sessionId, status,
  totalPaise: items.reduce((n, i) => n + i.lineTotalPaise, 0), placedAt: minsAgo(placedMin), updatedAt: minsAgo(updatedMin),
  items, placedByMe: null, history: null });
const ss = (id, tableId, label, openedMin = 52, diners = 3) => ({ id, tableId, tableLabel: label, status: "OPEN",
  openedAt: minsAgo(openedMin), closedAt: null, diners });
const KITCHEN_SESSIONS = [ss("s4", "t4", "Table 4"), ss("s9", "t9", "Table 9"), ss("s2", "t2", "Table 2"),
  ss("s6", "t6", "Table 6"), ss("s7", "t7", "Table 7")];
const KITCHEN_ORDERS = [
  ko("o12", 12, "s4", "PLACED", 1.2, [{ ...oi("paneer", "Paneer tikka", 240, 1), note: "less spicy, no onion" }, oi("naan", "Garlic naan", 50, 2)]),
  ko("o14", 14, "s9", "PLACED", 0.2, [oi("chai", "Masala chai", 60, 2)]),
  ko("o10", 10, "s2", "PREPARING", 9.2, [oi("bc", "Butter chicken", 380, 1), oi("naan", "Garlic naan", 50, 3), oi("dal", "Dal makhani", 260, 1)]),
  ko("o11", 11, "s2", "ACCEPTED", 2.2, [oi("kebab", "Hara bhara kebab", 210, 2)]),
  ko("o9", 9, "s6", "READY", 20, [oi("paneer", "Paneer tikka", 240, 2), oi("chai", "Masala chai", 60, 1)], 2.2),
  ko("o13", 13, "s7", "READY", 15, [oi("chai", "Masala chai", 60, 3)], 1.2),
];
const tbl = (id, label) => ({ id, label, createdAt: "2026-12-01T00:00:00Z", qrToken: null, qrUrl: null, tokenRotatedAt: null });
const WAITER_TABLES = [tbl("t2", "Table 2"), tbl("t4", "Table 4"), tbl("t6", "Table 6"), tbl("t7", "Table 7"),
  tbl("t9", "Table 9"), tbl("t1", "Table 1")];
const WAITER_ORDERS = [
  ko("o10", 10, "s2", "PREPARING", 9, [oi("bc", "Butter chicken", 380, 2), oi("naan", "Garlic naan", 50, 5)]),
  ko("o12", 12, "s4", "SERVED", 30, [oi("x", "Dishes", 740, 1)]),
  ko("o9", 9, "s6", "READY", 20, [oi("x", "Dishes", 540, 1)]),
  ko("o8", 8, "s7", "SERVED", 40, [oi("bc", "Butter chicken", 240, 2), oi("naan", "Garlic naan", 50, 4), oi("dal", "Dal makhani", 260, 1)]),
  ko("o13", 13, "s7", "READY", 15, [oi("chai", "Masala chai", 60, 3)]),
  ko("o14", 14, "s9", "PLACED", 1, [oi("chai", "Masala chai", 60, 2)]),
];
const WAITER_CALLS = [{ id: "c4", sessionId: "s4", tableId: "t4", tableLabel: "Table 4", note: null, status: "OPEN",
  createdAt: new Date(LOOK_NOW - 34_000).toISOString(), acknowledgedAt: null }];
const WAITER_BILLS = [{ billId: "b7", sessionId: "s7", tableId: "t7", tableLabel: "Table 7", status: "OPEN",
  requestedAt: minsAgo(2), totalPaise: 112000, paidAt: null, createdAt: minsAgo(3) }];
const WAITER_BASE = [
  ...signedIn("WAITER"),
  ["GET", /\/tables\?/, 200, page(WAITER_TABLES)],
  ["GET", /\/table-sessions\?status=OPEN/, 200, page(KITCHEN_SESSIONS)],
  ["GET", /\/orders\?from=/, 200, page(WAITER_ORDERS)],
  ["GET", /\/waiter-calls\?status=OPEN/, 200, page(WAITER_CALLS)],
  ["GET", /\/bills\?status=OPEN/, 200, page(WAITER_BILLS)],
];

// ---- owner sample data ----
const OWNER = signedIn("OWNER");
const at = (hhmm) => { // a time today in India (the look check runs in Asia/Kolkata)
  const [h, m] = hhmm.split(":").map(Number);
  return new Date(Date.UTC(2026, 11, 23, h - 5, m - 30)).toISOString();
};
const oo = (number, sessionId, status, time, items, rupees) => ({ id: `o${number}`, number, sessionId, status,
  totalPaise: rupees * 100, placedAt: at(time), updatedAt: at(time), placedByMe: null, history: null,
  items: items.map(([quantity, name]) => ({ itemId: name, name, unitPricePaise: 0, quantity, note: null, lineTotalPaise: 0 })) });
const OWNER_ORDERS = [
  oo(14, "s9", "PLACED", "13:42", [[2, "Masala chai"]], 120),
  oo(13, "s7", "READY", "13:40", [[3, "Masala chai"]], 180),
  oo(12, "s4", "PLACED", "13:39", [[1, "Paneer tikka"], [2, "Garlic naan"]], 340),
  oo(11, "s2", "ACCEPTED", "13:36", [[2, "Hara bhara kebab"]], 420),
  oo(10, "s2", "PREPARING", "13:33", [[1, "Butter chicken"], [3, "Garlic naan"], [1, "Dal makhani"]], 590),
  oo(9, "s6", "READY", "13:20", [[2, "Paneer tikka"], [1, "Masala chai"]], 540),
  oo(8, "s7", "SERVED", "12:51", [[2, "Butter chicken"], [4, "Garlic naan"], [1, "Dal makhani"]], 940),
  oo(7, "s4b", "SERVED", "12:40", [[1, "Chicken 65"], [2, "Masala chai"]], 400),
  oo(6, "s3", "REJECTED", "12:32", [[1, "Dahi puri"]], 160),
];
const OWNER_SESSIONS = [ss("s9", "t9", "Table 9"), ss("s7", "t7", "Table 7"), ss("s4", "t4", "Table 4"),
  ss("s4b", "t4", "Table 4"), ss("s2", "t2", "Table 2"), ss("s6", "t6", "Table 6"), ss("s3", "t3", "Table 3")];
const COUNTS = { from: null, to: null, total: 9, byStatus: { PLACED: 2, ACCEPTED: 1, PREPARING: 1, READY: 2, SERVED: 2,
  REJECTED: 1, CANCELLED: 0 } };
const cat = (id, name, position) => ({ id, name, position });
const CATEGORIES = [cat("starters", "Starters", 0), cat("mains", "Mains", 1), cat("breads", "Breads", 2), cat("drinks", "Drinks", 3)];
const ov = (id, categoryId, name, description, rupees, veg, available, stock, position = 0) => ({ id, categoryId, name,
  description, pricePaise: rupees * 100, position, available, stock, orderable: available && stock !== 0, veg,
  updatedAt: "2026-12-23T07:00:00Z" });
const fill = (categoryId, n) => Array.from({ length: n }, (_, i) =>
  ov(`${categoryId}-${i}`, categoryId, `${categoryId} ${i}`, null, 100, true, true, null, i));
const OWNER_ITEMS = [
  ov("paneer", "starters", "Paneer tikka", "Charred cottage cheese, mint chutney", 240, true, true, 18, 0),
  ov("kebab", "starters", "Hara bhara kebab", "Spinach and pea patties", 210, true, true, null, 1),
  ov("c65", "starters", "Chicken 65", "Fiery fried chicken, curry leaves", 280, false, false, 0, 2),
  ov("dahi", "starters", "Dahi puri", "Crisp shells, sweet curd, tamarind", 160, true, true, 6, 3),
  ...fill("mains", 6), ...fill("breads", 3), ...fill("drinks", 5),
];
const MENU_STUBS = [
  ["GET", /\/menu\/categories\?/, 200, page(CATEGORIES)],
  ["GET", /\/menu\/items\?/, 200, page(OWNER_ITEMS)],
];
const CSV_FILE = { name: "cafe-aroma-menu.csv", mimeType: "text/csv", buffer: Buffer.from("section,name\n") };
const prow = (row, name, section, rupees, veg, errors = [], action = "CREATE") => ({ row, section, name,
  description: null, pricePaise: rupees === null ? null : rupees * 100, veg, available: true, stock: null,
  action: errors.length ? null : action, errors });
const rerr = (row, column, message) => ({ row, column, code: "INVALID", message });
const PREVIEW_BAD = { valid: false, summary: { dishes: 5, sectionsToCreate: ["Desserts"], dishesToCreate: 2,
  dishesToUpdate: 1, dishesUnchanged: 0 },
  errors: [rerr(4, "price", "Price is missing"), rerr(6, "veg", "Type must be veg or non-veg")],
  rows: [prow(2, "Masala dosa", "Mains", 180, true), prow(3, "Filter coffee", "Drinks", 60, true, [], "UPDATE"),
    prow(4, "Mutton biryani", "Mains", null, false, [rerr(4, "price", "Price is missing")]),
    prow(5, "Gulab jamun", "Desserts", 90, true),
    prow(6, "Fish fry", "Starters", 260, null, [rerr(6, "veg", "Type must be veg or non-veg")])] };
const IMPORT_DONE = { dishes: 5, sectionsToCreate: ["Desserts"], dishesToCreate: 4, dishesToUpdate: 1, dishesUnchanged: 0 };
const PREVIEW_OK = { valid: true, errors: [], summary: IMPORT_DONE,
  rows: PREVIEW_BAD.rows.map((r) => ({ ...r, errors: [], action: "CREATE", pricePaise: r.pricePaise ?? 32000, veg: r.veg ?? false })) };
const OWNER_TABLES = [tbl("t1", "Table 1"), tbl("t2", "Table 2"), tbl("t3", "Table 3"), tbl("t4", "Table 4")];
let qrPng = null;
/** The design's own QR graphic as a PNG, so the pair compares like with like. */
const QR_PNG = async ({ browser, designRoot }) => {
  if (!qrPng) {
    const p = await browser.newPage({ viewport: { width: 400, height: 400 } });
    await p.goto(`file://${designRoot}/owner/06-tables-and-qr-codes.html`);
    qrPng = await p.locator('svg[aria-label="QR code for table 1"]').screenshot();
    await p.close();
  }
  return qrPng;
};
const member = (id, email, role, active) => ({ id, email, displayName: email, role, active, restaurantId: RID,
  createdAt: "2026-12-01T00:00:00Z" });

export const screens = [
  // ---- 7a ----
  { part: "7a", name: "staff-01-sign-in", design: "staff/01-staff-sign-in.html", path: "/login",
    steps: async (page) => { await page.getByLabel("Password").fill("password1"); await page.getByLabel("Password").blur(); } },
  { part: "7a", name: "staff-02-owner-sign-up", design: "staff/02-owner-sign-up.html", path: "/signup",
    steps: async (page) => { await page.getByLabel("Restaurant name").fill("Café Aroma"); await page.getByLabel("Restaurant name").blur(); } },
  { part: "7a", name: "staff-03-accept-invite", design: "staff/03-accept-invite.html", path: "/invite#look-check",
    stubs: [INVITE] },
  { part: "7a", name: "problems-08-invite-expired", design: "problems/08-invite-expired.html", path: "/invite#look-check",
    stubs: [["POST", /\/invitations\/preview$/, 410, err("INVITATION_EXPIRED", "expired", { restaurantName: "Café Aroma" })]] },
  { part: "7a", name: "problems-09-invite-used-or-cancelled", design: "problems/09-invite-used-or-cancelled.html",
    path: "/invite#look-check", stubs: [["POST", /\/invitations\/preview$/, 404, err("INVITATION_INVALID", "invalid")]] },
  { part: "7a", name: "problems-10-email-already-used", design: "problems/10-email-already-used.html",
    path: "/invite#look-check",
    stubs: [INVITE, ["POST", /\/invitations\/accept$/, 409, err("EMAIL_TAKEN", "taken", { restaurantName: "Café Aroma" })]],
    steps: async (page) => {
      await page.getByLabel("Your name").fill("Ravi");
      await page.getByLabel("Choose a password").fill("a-long-password");
      await page.getByRole("button", { name: "Accept and open kitchen" }).click();
      await page.getByText("This email already has a TableTap account").waitFor();
    } },
  { part: "7a", name: "diner-01-scan-and-sign-in", design: "diner/01-scan-and-sign-in.html", path: "/t/look-check",
    stubs: TABLE },
  { part: "7a", name: "diner-02-email-code", design: "diner/02-email-code.html", path: "/t/look-check",
    stubs: [...TABLE, OTP_SENT()],
    steps: async (page) => {
      await enterEmailAndSend(page);
      await typeDigits(page, "482");
    } },
  { part: "7a", name: "problems-01-qr-code-not-working", design: "problems/01-qr-code-not-working.html",
    path: "/t/look-check", stubs: [["GET", /\/public\/tables\//, 404, err("TABLE_NOT_FOUND", "not found")]] },
  { part: "7a", name: "problems-02-wrong-code", design: "problems/02-wrong-code.html", path: "/t/look-check",
    stubs: [...TABLE, OTP_SENT(), ["POST", /\/diner\/otp\/verify$/, 400, err("OTP_INVALID", "wrong")]],
    steps: async (page) => {
      await enterEmailAndSend(page);
      await typeDigits(page, "482917");
      await page.getByRole("button", { name: "Verify and see menu" }).click();
      await page.getByRole("alert").waitFor();
      await page.locator("body").click({ position: { x: 5, y: 5 } });
    } },
  { part: "7a", name: "problems-03-code-expired-or-locked", design: "problems/03-code-expired-or-locked.html",
    path: "/t/look-check",
    stubs: [...TABLE, OTP_SENT(38), ["POST", /\/diner\/otp\/verify$/, 400, err("OTP_EXPIRED", "expired")]],
    steps: async (page) => {
      await enterEmailAndSend(page);
      await typeDigits(page, "482917");
      await page.getByRole("button", { name: "Verify and see menu" }).click();
      await page.getByText("This code can't be used any more").waitFor();
    } },

  // ---- 7b ----
  { part: "7b", name: "diner-03-menu", design: "diner/03-menu.html", path: "/t/look-check/menu",
    session: { ...DINER_SESSION, ...CART_ONE }, stubs: DINER_BASE([]) },
  { part: "7b", name: "diner-03b-menu-dark", design: "diner/03b-menu-dark.html", path: "/t/look-check/menu",
    colorScheme: "dark", session: { ...DINER_SESSION, ...CART_ONE }, stubs: DINER_BASE([]) },
  { part: "7b", name: "diner-04-review-order", design: "diner/04-review-order.html", path: "/t/look-check/order",
    session: { ...DINER_SESSION, ...CART_TWO }, stubs: DINER_BASE([]) },
  { part: "7b", name: "diner-05-order-status", design: "diner/05-order-status.html", path: "/t/look-check/orders",
    session: DINER_SESSION, stubs: DINER_BASE([ORDER_12("PLACED"), ORDER_7]),
    pushes: [[TABLE_TOPIC, push("WAITER_CALL_ACKNOWLEDGED", { callId: "c-1", tableId: TID, tableLabel: "Table 4" })]] },
  { part: "7b", name: "diner-06-bill-and-split", design: "diner/06-bill-and-split.html", path: "/t/look-check/bill",
    session: DINER_SESSION, stubs: DINER_BASE([ORDER_12("PLACED"), ORDER_7], BILL_EQUAL) },
  { part: "7b", name: "diner-07-split-by-items", design: "diner/07-split-by-items.html", path: "/t/look-check/bill",
    session: DINER_SESSION, stubs: DINER_BASE([ORDER_12("PLACED"), ORDER_7], BILL_ITEMS) },
  { part: "7b", name: "problems-04-not-enough-left", design: "problems/04-not-enough-left.html",
    path: "/t/look-check/order", session: { ...DINER_SESSION, ...CART_TWO },
    stubs: [...DINER_BASE([]), ["POST", /\/diner\/orders$/, 409,
      err("INSUFFICIENT_STOCK", "not enough", { itemIds: ["naan"] })]],
    steps: async (page) => {
      await page.getByRole("button", { name: /Place order/ }).click();
      await page.getByRole("alert").waitFor();
    } },
  { part: "7b", name: "problems-05-order-rejected", design: "problems/05-order-rejected.html",
    path: "/t/look-check/orders", session: DINER_SESSION, stubs: DINER_BASE([ORDER_12("REJECTED"), ORDER_7]) },
  { part: "7b", name: "problems-06-connection-lost", design: "problems/06-connection-lost.html",
    path: "/t/look-check/orders", session: DINER_SESSION, ws: "drop", wait: 1200,
    stubs: DINER_BASE([ORDER_12("PLACED"), ORDER_7]) },
  { part: "7b", name: "problems-07-bill-paid-table-closed", design: "problems/07-bill-paid-table-closed.html",
    path: "/t/look-check/orders", session: DINER_SESSION, stubs: DINER_BASE([ORDER_12("SERVED"), ORDER_7]),
    pushes: [[TABLE_TOPIC, push("BILL_PAID", { billId: "b-1", tableId: TID, tableLabel: "Table 4", totalPaise: 74000 })]],
    steps: async (page) => { await page.getByText("Bill paid. Thanks for coming!").waitFor(); } },

  // ---- 7c ----
  { part: "7c", name: "staff-04-kitchen-display", design: "staff/04-kitchen-display.html", path: "/kitchen",
    session: STAFF_SESSION, stubs: [...signedIn("KITCHEN"),
      ["GET", /\/orders\?status=PLACED/, 200, page(KITCHEN_ORDERS)],
      ["GET", /\/table-sessions\?status=OPEN/, 200, page(KITCHEN_SESSIONS)]] },
  { part: "7c", name: "staff-04-kitchen-display-light", design: "staff/04-kitchen-display.html", path: "/kitchen",
    session: STAFF_SESSION, stubs: [...signedIn("KITCHEN"),
      ["GET", /\/orders\?status=PLACED/, 200, page(KITCHEN_ORDERS)],
      ["GET", /\/table-sessions\?status=OPEN/, 200, page(KITCHEN_SESSIONS)]],
    steps: async (page) => { await page.getByRole("button", { name: "Light mode" }).click(); await page.mouse.move(0, 0); } },
  { part: "7c", name: "staff-05-waiter-tables", design: "staff/05-waiter-tables.html", path: "/waiter",
    session: STAFF_SESSION, stubs: WAITER_BASE },
  { part: "7c", name: "staff-06-table-detail-and-payment", design: "staff/06-table-detail-and-payment.html",
    path: "/waiter/tables/t7", session: STAFF_SESSION, stubs: [...WAITER_BASE,
      ["GET", /\/table-sessions\/s7$/, 200, { session: ss("s7", "t7", "Table 7"), orders: WAITER_ORDERS.filter((o) => o.sessionId === "s7") }],
      ["GET", /\/table-sessions\/s7\/bill$/, 200, { ...BILL("EQUAL", {}), billId: "b7", sessionId: "s7", tableId: "t7",
        tableLabel: "Table 7", requested: true, totalPaise: 112000, splitWays: 3, shares: [
          { position: 1, label: "Share 1", dinerId: null, amountPaise: 37334, me: false },
          { position: 2, label: "Share 2", dinerId: null, amountPaise: 37333, me: false },
          { position: 3, label: "Share 3", dinerId: null, amountPaise: 37333, me: false }] }]] },

  // ---- 7d ----
  { part: "7d", name: "owner-01-orders", design: "owner/01-orders.html", path: "/owner/orders", session: STAFF_SESSION,
    stubs: [...OWNER, ["GET", /\/orders\/counts\?/, 200, COUNTS], ["GET", /\/orders\?from=/, 200, page(OWNER_ORDERS)],
      ["GET", /\/table-sessions\?size=/, 200, page(OWNER_SESSIONS)]] },
  { part: "7d", name: "owner-02-menu", design: "owner/02-menu.html", path: "/owner/menu", session: STAFF_SESSION,
    stubs: [...OWNER, ...MENU_STUBS] },
  { part: "7d", name: "owner-03-add-or-edit-dish", design: "owner/03-add-or-edit-dish.html", path: "/owner/menu/paneer",
    session: STAFF_SESSION, stubs: [...OWNER, ...MENU_STUBS, ["GET", /\/menu\/items\/paneer$/, 200, OWNER_ITEMS[0]]] },
  { part: "7d", name: "owner-04-csv-import", design: "owner/04-csv-import.html", path: "/owner/menu/import",
    session: STAFF_SESSION, stubs: [...OWNER, ["POST", /\/menu\/import\/preview$/, 200, PREVIEW_BAD]],
    steps: async (page) => {
      await page.locator("#csv-file").setInputFiles(CSV_FILE);
      await page.getByText("need fixing").waitFor();
    } },
  { part: "7d", name: "owner-05-import-done", design: "owner/05-import-done.html", path: "/owner/menu/import",
    session: STAFF_SESSION, stubs: [...OWNER, ["POST", /\/menu\/import\/preview$/, 200, PREVIEW_OK],
      ["POST", /\/menu\/import$/, 200, IMPORT_DONE]],
    steps: async (page) => {
      await page.locator("#csv-file").setInputFiles(CSV_FILE);
      await page.getByRole("button", { name: "Import 5 dishes" }).click();
      await page.getByText("Menu imported").waitFor();
    } },
  { part: "7d", name: "owner-06-tables-and-qr-codes", design: "owner/06-tables-and-qr-codes.html", path: "/owner/tables",
    session: STAFF_SESSION, stubs: [...OWNER, ["GET", /\/tables\?/, 200, page(OWNER_TABLES)],
      ["GET", /\/table-sessions\?status=OPEN/, 200, page([ss("s2", "t2", "Table 2"), ss("s4", "t4", "Table 4")])],
      ["GET", /\/qr\.png/, 200, QR_PNG]],
    steps: async (page) => {
      await page.getByRole("img", { name: "QR code for Table 1", exact: true }).waitFor({ timeout: 10000 });
      await page.getByRole("article").filter({ hasText: "Table 3" }).getByRole("button", { name: "Rotate code" }).click();
      await page.mouse.move(0, 0);
    } },
  { part: "7d", name: "owner-07-staff", design: "owner/07-staff.html", path: "/owner/staff", session: STAFF_SESSION,
    stubs: [...OWNER,
      ["GET", /\/staff\?size=/, 200, page([member("u-OWNER", "owner@cafearoma.example", "OWNER", true),
        member("k", "kitchen@cafearoma.example", "KITCHEN", true), member("r", "ravi@cafearoma.example", "WAITER", true),
        member("s", "sam@cafearoma.example", "WAITER", false)])],
      ["GET", /\/staff\/invitations\?/, 200, page([{ id: "i1", email: "meera@cafearoma.example", role: "WAITER",
        status: "PENDING", createdAt: "2026-12-22T10:00:00Z", expiresAt: "2026-12-25T10:00:00Z" }])]] },
];
