import { describe, expect, it } from "vitest";
import { apiUrl, resolveWebSocketUrl } from "./config";

describe("backend addresses", () => {
  it("calls the API on the page's own origin, so the refresh cookie stays first-party", () => {
    expect(apiUrl("/api/v1/auth/refresh")).toBe("/api/v1/auth/refresh");
  });

  it("connects the WebSocket to VITE_WS_URL when it is set", () => {
    expect(resolveWebSocketUrl("wss://api.example.com/ws/", "https://app.example.com"))
      .toBe("wss://api.example.com/ws");
  });

  it("falls back to the page's origin in development", () => {
    expect(resolveWebSocketUrl(undefined, "http://localhost:5173")).toBe("ws://localhost:5173/ws");
    expect(resolveWebSocketUrl("  ", "https://app.example.com")).toBe("wss://app.example.com/ws");
  });
});
