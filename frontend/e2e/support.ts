import { expect, type APIRequestContext, type Browser, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";

declare const process: { env: Record<string, string | undefined> };

/**
 * Codes and invite links come from the app's log, where the local profile's console email sender prints them
 * (the same way the backend's end-to-end test reads them). There is no test-only route in the app.
 */
const APP_LOG = process.env.TABLETAP_E2E_APP_LOG ?? "../logs/combined.log";
const OWNER_EMAIL = process.env.DEMO_OWNER_EMAIL ?? "owner@cafe-aroma.test";
const OWNER_PASSWORD_FILE = process.env.TABLETAP_E2E_OWNER_PASSWORD_FILE ?? "../logs/demo-owner-password";

/** A suffix that keeps each run's emails and names apart. */
export const runId = Date.now().toString(36);

function emailAfter(email: string): string | null {
  let log: string;
  try {
    log = readFileSync(APP_LOG, "utf8");
  } catch {
    throw new Error(`Cannot read the app log at ${APP_LOG}; set TABLETAP_E2E_APP_LOG`);
  }
  const at = log.lastIndexOf(`To: ${email}`);
  return at < 0 ? null : log.slice(at, at + 4000);
}

async function fromLog(email: string, pattern: RegExp): Promise<string> {
  let found: string | null = null;
  await expect.poll(() => {
    found = emailAfter(email)?.match(pattern)?.[1] ?? null;
    return found;
  }, { message: `an email to ${email} in the app log`, timeout: 20_000 }).not.toBeNull();
  return found!;
}

export const codeFor = (email: string) => fromLog(email, /code is (\d{6})/);
export const inviteTokenFor = (email: string) => fromLog(email, /\/invite#([A-Za-z0-9_-]+)/);

/** The demo owner's access token. The password is read from its file and never printed. */
export async function demoOwnerToken(request: APIRequestContext): Promise<string> {
  const password = process.env.DEMO_OWNER_PASSWORD ?? readFileSync(OWNER_PASSWORD_FILE, "utf8").trim();
  const response = await request.post("/api/v1/auth/login", { data: { email: OWNER_EMAIL, password } });
  expect(response.status(), "the demo owner signs in (run scripts/demo-data.sh first)").toBe(200);
  return (await response.json()).accessToken as string;
}

export async function api<T>(request: APIRequestContext, token: string, method: "GET" | "POST", path: string,
  data?: unknown): Promise<T> {
  const response = await request.fetch(path, { method, data, headers: { Authorization: `Bearer ${token}` } });
  expect(response.ok(), `${method} ${path} → ${response.status()}`).toBe(true);
  return (await response.json()) as T;
}

/** Accepts a staff invitation in a fresh browser, as the invited person would, and returns their page. */
export async function acceptInvite(browser: Browser, email: string, name: string, button: string): Promise<Page> {
  const token = await inviteTokenFor(email);
  const page = await (await browser.newContext({ timezoneId: "Asia/Kolkata" })).newPage();
  await page.goto(`/invite#${token}`);
  await page.getByLabel("Your name").fill(name);
  await page.getByLabel("Choose a password").fill(`e2e-${runId}-${Math.random().toString(36).slice(2)}`);
  await page.getByRole("button", { name: button }).click();
  return page;
}
