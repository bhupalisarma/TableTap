// Run before a Vercel build (package.json "build:vercel"): fails the build if vercel.json's /api rewrite and
// VITE_WS_URL are missing, still the placeholder, or point at different backends (DR-052).
// Node 24 runs the TypeScript checker directly (type stripping).
import { readFileSync } from "node:fs";
import { checkDeployConfig } from "../src/deploy/vercelConfig.ts";

const vercel = JSON.parse(readFileSync(new URL("../vercel.json", import.meta.url), "utf8"));
const problems = checkDeployConfig(vercel, { VITE_WS_URL: process.env.VITE_WS_URL });
if (problems.length > 0) {
  console.error("Deployment settings are not ready:\n" + problems.map((p) => "  - " + p).join("\n"));
  process.exit(1);
}
console.log("Deployment settings: /api goes to the same backend as VITE_WS_URL.");
