import { describe, expect, it } from "vitest";
import committed from "../../vercel.json";
import { checkDeployConfig } from "./vercelConfig";

const ready = (host: string) => ({
  rewrites: [
    { source: "/api/:path*", destination: `https://${host}/api/:path*` },
    { source: "/(.*)", destination: "/index.html" },
  ],
});

describe("Vercel deployment settings", () => {
  it("the committed vercel.json proxies /api before the SPA fallback, and still has the placeholder host", () => {
    expect(committed.rewrites.map((r) => r.source)).toEqual(["/api/:path*", "/(.*)"]);
    expect(checkDeployConfig(committed, { VITE_WS_URL: "wss://x.onrender.com/ws" }))
      .toEqual([expect.stringContaining("REPLACE-WITH-RENDER-SERVICE")]);
  });

  it("accepts a backend host that matches VITE_WS_URL", () => {
    expect(checkDeployConfig(ready("tabletap-api.onrender.com"), { VITE_WS_URL: "wss://tabletap-api.onrender.com/ws" }))
      .toEqual([]);
  });

  it("refuses a missing or mismatched WebSocket address", () => {
    expect(checkDeployConfig(ready("a.onrender.com"), {})).toEqual([expect.stringContaining("VITE_WS_URL is not set")]);
    expect(checkDeployConfig(ready("a.onrender.com"), { VITE_WS_URL: "wss://b.onrender.com/ws" }))
      .toEqual([expect.stringContaining("different backends")]);
    expect(checkDeployConfig(ready("a.onrender.com"), { VITE_WS_URL: "ws://a.onrender.com/ws" }))
      .toEqual([expect.stringContaining("must be wss://")]);
  });

  it("refuses a fallback listed before /api, and plain-http backends", () => {
    const reversed = { rewrites: [...ready("a.onrender.com").rewrites].reverse() };
    expect(checkDeployConfig(reversed, { VITE_WS_URL: "wss://a.onrender.com/ws" }))
      .toEqual([expect.stringContaining("must come before")]);
    const http = { rewrites: [{ source: "/api/:path*", destination: "http://a.onrender.com/api/:path*" },
      { source: "/(.*)", destination: "/index.html" }] };
    expect(checkDeployConfig(http, { VITE_WS_URL: "wss://a.onrender.com/ws" }))
      .toEqual([expect.stringContaining("must go to https://")]);
  });
});
