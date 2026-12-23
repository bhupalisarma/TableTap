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
];
