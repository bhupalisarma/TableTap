import { expect, test } from "@playwright/test";
import { runId } from "./support";

/**
 * The staff refresh token is an HttpOnly cookie (DR-051): no script can read it, a reload stays signed in by
 * trading it for a new access token, and signing out clears it.
 */
test("a reload keeps staff signed in through the HttpOnly cookie, and signing out ends it", async ({ page, context }) => {
  await page.goto("/signup");
  await page.getByLabel("Restaurant name").fill(`E2E Cookie Cafe ${runId}`);
  await page.getByLabel("Your name").fill("E2E Owner");
  await page.getByLabel("Email").fill(`e2e-cookie-${runId}@example.test`);
  await page.getByLabel("Password").fill(`e2e-${runId}-${Math.random().toString(36).slice(2)}`);
  await page.getByRole("button", { name: "Create account" }).click();
  await expect(page.getByRole("heading", { name: "Orders" })).toBeVisible();

  const cookie = (await context.cookies()).find((c) => c.name === "tabletap_refresh");
  expect(cookie).toMatchObject({ httpOnly: true, secure: true, sameSite: "Strict", path: "/api/v1/auth" });
  expect(await page.evaluate(() => document.cookie)).not.toContain("tabletap_refresh");
  expect(await page.evaluate(() => JSON.stringify({ ...sessionStorage }) + JSON.stringify({ ...localStorage })))
    .not.toContain(cookie!.value);

  // A reload loses the in-memory access token; the cookie gets a new one (with the CSRF header)
  const refreshed = page.waitForRequest((r) => r.url().endsWith("/api/v1/auth/refresh"));
  await page.reload();
  expect((await refreshed).headers()["x-requested-with"]).toBe("XMLHttpRequest");
  await expect(page.getByRole("heading", { name: "Orders" })).toBeVisible();
  const rotated = (await context.cookies()).find((c) => c.name === "tabletap_refresh");
  expect(rotated?.value).toBeTruthy();
  expect(rotated?.value).not.toBe(cookie!.value);

  await page.getByRole("button", { name: "Sign out" }).click();
  await expect.poll(async () => (await context.cookies()).some((c) => c.name === "tabletap_refresh")).toBe(false);
  await page.goto("/owner/orders");
  await expect(page.getByRole("heading", { name: "Orders" })).not.toBeVisible();
  await expect(page).not.toHaveURL(/\/owner\/orders$/);
});
