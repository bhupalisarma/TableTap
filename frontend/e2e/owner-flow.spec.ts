import { expect, test } from "@playwright/test";
import { runId } from "./support";

declare const Buffer: { from(text: string): Uint8Array };

const HEADER = "section,name,description,price,veg,available,stock\n";
const csv = (price: string) => ({
  name: "menu.csv",
  mimeType: "text/csv",
  buffer: Buffer.from(`${HEADER}Mains,Thali,"Rice, dal, two curries",${price},yes,yes,\nDrinks,Lassi,Sweet,90,yes,yes,10\n`),
});

/** A new owner signs up, imports a menu (a file with an error, then the fixed file), adds a table and invites staff. */
test("owner signs up, imports a menu after fixing it, adds a table and invites staff", async ({ page }) => {
  const email = `e2e-owner-${runId}@example.test`;
  await page.goto("/signup");
  await page.getByLabel("Restaurant name").fill(`E2E Bistro ${runId}`);
  await page.getByLabel("Your name").fill("E2E Owner");
  await page.getByLabel("Email").fill(email);
  await page.getByLabel("Password").fill(`e2e-${runId}-${Math.random().toString(36).slice(2)}`);
  await page.getByRole("button", { name: "Create account" }).click();
  await expect(page).toHaveURL(/\/owner\/orders$/);
  await expect(page.getByRole("heading", { name: "Orders" })).toBeVisible();

  // CSV import: the first file has a bad price, so nothing can be imported until it is fixed.
  await page.getByRole("link", { name: "Menu", exact: true }).click();
  await page.getByRole("link", { name: /Import CSV/ }).click();
  await page.getByLabel("CSV file").setInputFiles(csv("lots"));
  await expect(page.getByText("2 rows · 1 ready · 1 need fixing")).toBeVisible();
  await expect(page.getByRole("button", { name: "Import 2 dishes" })).toBeDisabled();
  await expect(page.getByText("Fix row 2 in your file, then choose it again.")).toBeVisible();
  await page.getByLabel("CSV file").setInputFiles(csv("240"));
  await expect(page.getByText("2 rows · 2 ready")).toBeVisible();
  await page.getByRole("button", { name: "Import 2 dishes" }).click();
  await expect(page.getByRole("heading", { name: "Menu imported" })).toBeVisible();
  await page.getByRole("link", { name: "Go to menu" }).click();
  await expect(page.getByText("Thali")).toBeVisible();

  // Edit a dish: details, stock and the switch are saved in one request (DR-044).
  await page.getByRole("link", { name: "Edit Thali" }).click();
  await page.getByLabel("Price (₹)").fill("260");
  await page.getByLabel(/^Stock/).fill("5");
  const saved = page.waitForResponse((r) => /\/api\/v1\/menu\/items\/[^/]+\/full$/.test(r.url()) && r.request().method() === "PUT");
  await page.getByRole("button", { name: "Save changes" }).click();
  expect((await saved).status()).toBe(200);
  const thali = page.getByRole("row").filter({ hasText: "Thali" });
  await expect(thali).toContainText("₹260");
  await expect(thali).toContainText("5 left");

  // A table, with its QR code from the backend.
  await page.getByRole("link", { name: "Tables and QR codes" }).click();
  await page.getByRole("button", { name: "Add table" }).click();
  await page.getByLabel("New table").fill("Table 1");
  await page.getByRole("button", { name: "Add", exact: true }).click();
  await expect(page.getByRole("img", { name: "QR code for Table 1", exact: true })).toBeVisible();

  // A waiter invite.
  await page.getByRole("link", { name: "Staff" }).click();
  const invitee = `e2e-invitee-${runId}@example.test`;
  await page.getByLabel("Email").fill(invitee);
  await page.getByRole("button", { name: "Waiter" }).click();
  await page.getByRole("button", { name: "Send invite" }).click();
  await expect(page.getByText(`Invite sent to ${invitee}.`)).toBeVisible();
  await expect(page.getByRole("row").filter({ hasText: invitee })).toContainText("Invited, not joined yet");
});
