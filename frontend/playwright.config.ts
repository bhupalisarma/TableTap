import { defineConfig, devices } from "@playwright/test";

// End-to-end flows against a running combined app and the Vite dev server (README: frontend). They need the
// Café Aroma demo data (scripts/demo-data.sh) and the app's log, where the local profile prints emails.
// Node's process, declared here: @types/node is not part of the approved stack.
declare const process: { env: Record<string, string | undefined> };

export default defineConfig({
  testDir: "e2e",
  timeout: 120_000,
  expect: { timeout: 15_000 },
  fullyParallel: false,
  workers: 1,
  retries: 0,
  reporter: [["list"]],
  use: {
    baseURL: process.env.TABLETAP_E2E_URL ?? "http://localhost:5173",
    timezoneId: "Asia/Kolkata",
    trace: "retain-on-failure",
  },
  projects: [{ name: "chromium", use: { ...devices["Desktop Chrome"] } }],
});
