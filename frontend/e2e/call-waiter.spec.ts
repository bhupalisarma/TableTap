import { expect, test } from "@playwright/test";
import { acceptInvite, api, demoOwnerToken, newDemoTable, runId, signInDiner } from "./support";

/** A diner calls a waiter; the waiter's screen shows the call; the waiter acknowledges it; the diner is told. */
test("diner calls a waiter, the waiter acknowledges, the diner sees a waiter is coming", async ({ browser, request }) => {
  const owner = await demoOwnerToken(request);
  const table = await newDemoTable(request, owner, "E2E call");
  const waiterEmail = `e2e-call-waiter-${runId}@cafe-aroma.test`;
  await api(request, owner, "POST", "/api/v1/staff/invitations", { email: waiterEmail, role: "WAITER" });
  const waiter = await acceptInvite(browser, waiterEmail, "E2E Call Waiter", "Accept and open tables");
  await expect(waiter).toHaveURL(/\/waiter$/);

  const diner = await signInDiner(browser, table.qrToken, `e2e-caller-${runId}@example.test`);
  await diner.getByRole("button", { name: "Call waiter" }).click();
  await expect(diner).toHaveURL(/\/orders$/);
  await expect(diner.getByText("A waiter has been called.")).toBeVisible();

  // The call appears live on the waiter's screen, for this table.
  const calls = waiter.getByRole("region", { name: "Waiter calls" });
  const call = calls.locator("> *").filter({ hasText: table.label });
  await expect(call).toBeVisible();
  await call.getByRole("button", { name: "On my way" }).click();
  await expect(call).toHaveCount(0);

  await expect(diner.getByText("A waiter is coming to your table.")).toBeVisible();
});
