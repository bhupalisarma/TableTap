import { describe, expect, it } from "vitest";
import committed from "../../vercel.json";
import { checkDeployConfig } from "./vercelConfig";

const secretHeader = {
  type: "request.headers", op: "set", target: { key: "X-TableTap-Proxy-Secret" },
  args: "$TRUSTED_PROXY_SECRET", env: ["TRUSTED_PROXY_SECRET"],
};

const ready = (host: string, transforms: object[] = [secretHeader]) => ({
  routes: [{ src: "/api/(.*)", dest: `https://${host}/api/$1`, transforms }],
  rewrites: [{ source: "/(.*)", destination: "/index.html" }],
});

describe("Vercel deployment settings", () => {
  it("the committed vercel.json routes /api, with the secret header, to the Render service", () => {
    expect(committed.routes.map((r) => r.src)).toEqual(["/api/(.*)"]);
    expect(committed.rewrites.map((r) => r.source)).toEqual(["/(.*)"]);
    expect(checkDeployConfig(committed, { VITE_WS_URL: "wss://tabletap-itny.onrender.com/ws" })).toEqual([]);
    expect(checkDeployConfig(committed, { VITE_WS_URL: "wss://x.onrender.com/ws" }))
      .toEqual([expect.stringContaining("different backends")]);
  });

  it("refuses the placeholder host", () => {
    expect(checkDeployConfig(ready("REPLACE-WITH-RENDER-SERVICE.onrender.com"), { VITE_WS_URL: "wss://x.onrender.com/ws" }))
      .toEqual(expect.arrayContaining([expect.stringContaining("REPLACE-WITH-RENDER-SERVICE")]));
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

  it("refuses an /api route without the secret header, a second /api rewrite, and plain-http backends", () => {
    const ws = { VITE_WS_URL: "wss://a.onrender.com/ws" };
    expect(checkDeployConfig(ready("a.onrender.com", []), ws))
      .toEqual([expect.stringContaining("X-TableTap-Proxy-Secret")]);
    const doubled = ready("a.onrender.com");
    doubled.rewrites.unshift({ source: "/api/:path*", destination: "https://a.onrender.com/api/:path*" });
    expect(checkDeployConfig(doubled, ws)).toEqual([expect.stringContaining("routes only")]);
    const http = ready("a.onrender.com");
    http.routes[0].dest = "http://a.onrender.com/api/$1";
    expect(checkDeployConfig(http, ws)).toEqual([expect.stringContaining("must go to https://")]);
  });
});
