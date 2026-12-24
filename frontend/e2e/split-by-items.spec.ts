import { expect, test } from "@playwright/test";
import { byItemsTotals, demoOwnerToken, newDemoTable, runId, signInDiner } from "./support";

/**
 * Two diners at one table split the bill by items. One diner shares their espresso with the other; both
 * screens show the new shares, and the other diner's screen changes live, without a reload.
 */
test("two diners split by items, and a shared line updates the other diner's screen live", async ({ browser, request }) => {
  const owner = await demoOwnerToken(request);
  const table = await newDemoTable(request, owner, "E2E split");

  const asha = await signInDiner(browser, table.qrToken, `e2e-asha-${runId}@example.test`);
  const ben = await signInDiner(browser, table.qrToken, `e2e-ben-${runId}@example.test`);

  // Asha orders an espresso (₹120), Ben a cappuccino (₹180).
  for (const [page, dish, total] of [[asha, "Espresso", "₹120"], [ben, "Cappuccino", "₹180"]] as const) {
    await page.getByRole("button", { name: `Add ${dish}` }).click();
    await page.getByRole("link", { name: /View order/ }).click();
    await page.getByRole("button", { name: `Place order · ${total}` }).click();
    await expect(page).toHaveURL(/\/orders$/);
  }

  // Both open the bill; Asha chooses "By items". Each item starts with whoever ordered it.
  await asha.goto(`/t/${table.qrToken}/bill`);
  await ben.goto(`/t/${table.qrToken}/bill`);
  await expect(asha.getByText("₹300", { exact: true }).first()).toBeVisible();
  await asha.getByRole("radio", { name: "By items" }).click();
  await expect(ben.getByRole("radio", { name: "By items" }), "Ben's screen follows live").toHaveAttribute("aria-checked", "true");
  await expect.poll(() => byItemsTotals(asha)).toEqual({ "Diner 1 (you)": "₹120", "Diner 2": "₹180" });
  await expect.poll(() => byItemsTotals(ben)).toEqual({ "Diner 1": "₹120", "Diner 2 (you)": "₹180" });

  // Asha shares her espresso with Ben: ₹60 each.
  const espresso = asha.getByRole("group", { name: "Who had Espresso" });
  await espresso.getByRole("button", { name: "Diner 2" }).click();
  await expect(espresso.getByRole("button", { name: "Diner 2" })).toHaveAttribute("aria-pressed", "true");
  await expect.poll(() => byItemsTotals(asha)).toEqual({ "Diner 1 (you)": "₹60", "Diner 2": "₹240" });

  // Ben's screen shows the change without a reload.
  const bensEspresso = ben.getByRole("group", { name: "Who had Espresso" });
  await expect(bensEspresso.getByRole("button", { name: "Diner 2 (you)" })).toHaveAttribute("aria-pressed", "true");
  await expect(bensEspresso.getByText("₹60 each")).toBeVisible();
  await expect.poll(() => byItemsTotals(ben)).toEqual({ "Diner 1": "₹60", "Diner 2 (you)": "₹240" });
});
