import { devices, expect, test } from "@playwright/test";
import { acceptInvite, api, codeFor, demoOwnerToken, runId } from "./support";

/**
 * The main flow on the Café Aroma demo data: a diner signs in and orders; the kitchen accepts, starts and
 * readies it; the waiter serves it; the diner splits the bill and asks for it; the waiter marks it paid.
 * The kitchen and waiter accounts are invited for this run, and a new table keeps it apart from other runs.
 */
test("diner orders, kitchen prepares, waiter serves, diner splits, waiter marks paid", async ({ browser, request }) => {
  const owner = await demoOwnerToken(request);
  const table = await api<{ label: string; qrToken: string }>(request, owner, "POST", "/api/v1/tables", { label: `E2E ${runId}` });
  const kitchenEmail = `e2e-kitchen-${runId}@cafe-aroma.test`;
  const waiterEmail = `e2e-waiter-${runId}@cafe-aroma.test`;
  await api(request, owner, "POST", "/api/v1/staff/invitations", { email: kitchenEmail, role: "KITCHEN" });
  await api(request, owner, "POST", "/api/v1/staff/invitations", { email: waiterEmail, role: "WAITER" });

  // Staff accept their invites and land on their screens.
  const kitchen = await acceptInvite(browser, kitchenEmail, "E2E Kitchen", "Accept and open kitchen");
  await expect(kitchen).toHaveURL(/\/kitchen$/);
  const waiter = await acceptInvite(browser, waiterEmail, "E2E Waiter", "Accept and open tables");
  await expect(waiter).toHaveURL(/\/waiter$/);

  // The diner scans the table's QR and signs in with the emailed code.
  const diner = await (await browser.newContext({ ...devices["iPhone 13"], timezoneId: "Asia/Kolkata" })).newPage();
  const dinerEmail = `e2e-diner-${runId}@example.test`;
  await diner.goto(`/t/${table.qrToken}`);
  await diner.getByLabel("Your email").fill(dinerEmail);
  await diner.getByRole("button", { name: "Send code" }).click();
  await expect(diner.getByRole("heading", { name: "Check your email" })).toBeVisible();
  const code = await codeFor(dinerEmail);
  for (let i = 0; i < 6; i++) {
    await diner.getByLabel(`Digit ${i + 1}`).fill(code[i]);
  }
  await diner.getByRole("button", { name: "Verify and see menu" }).click();
  await expect(diner).toHaveURL(/\/menu$/);

  // Order an espresso and a cappuccino (₹120 + ₹180).
  await diner.getByRole("button", { name: "Add Espresso" }).click();
  await diner.getByRole("button", { name: "Add Cappuccino" }).click();
  await expect(diner.getByText("2 items · ₹300")).toBeVisible();
  await diner.getByRole("link", { name: /View order/ }).click();
  await diner.getByRole("button", { name: "Place order · ₹300" }).click();
  await expect(diner).toHaveURL(/\/orders$/);

  // The order appears live on the kitchen display and moves through its steps.
  const ticket = kitchen.getByRole("article").filter({ hasText: table.label });
  await ticket.getByRole("button", { name: "Accept" }).click();
  await ticket.getByRole("button", { name: "Start preparing" }).click();
  await ticket.getByRole("button", { name: "Mark ready" }).click();
  await expect(ticket.getByRole("button")).toHaveCount(0);
  await expect(diner.getByText("Ready", { exact: true }).first()).toBeVisible();

  // The waiter sees the table ready to serve and serves it.
  const tile = waiter.getByRole("link").filter({ hasText: table.label });
  await expect(tile).toContainText("Ready to serve");
  await tile.click();
  await waiter.getByRole("button", { name: "Mark served" }).click();
  await expect(waiter.getByRole("button", { name: "Mark served" })).toHaveCount(0);

  // The diner splits the bill equally two ways and asks for it.
  await diner.goto(`/t/${table.qrToken}/bill`);
  await diner.getByRole("radio", { name: "Equally" }).click();
  await expect(diner.getByRole("radio", { name: "Equally" })).toHaveAttribute("aria-checked", "true");
  await expect(diner.getByText("₹150").first()).toBeVisible();
  await diner.getByRole("button", { name: "Ask waiter for the bill" }).click();
  await expect(diner.getByRole("button", { name: "The waiter has been asked" })).toBeVisible();

  // The waiter sees the split and marks the bill paid; the diner's visit ends.
  await waiter.getByRole("link", { name: "Back to tables" }).click();
  await expect(waiter.getByText(table.label).first()).toBeVisible();
  await waiter.getByRole("link").filter({ hasText: table.label }).first().click();
  await expect(waiter.getByText(/Split equally, 2 ways/)).toBeVisible();
  await waiter.getByRole("button", { name: "Mark paid · ₹300" }).click();
  await expect(waiter).toHaveURL(/\/waiter$/);
  await expect(diner.getByText("Bill paid. Thanks for coming!")).toBeVisible();
});
