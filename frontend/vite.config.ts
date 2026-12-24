import { defineConfig } from "vitest/config";
import react from "@vitejs/plugin-react";

// In development the API and the WebSocket are proxied to the combined app (default http://localhost:8080),
// so the browser talks to one origin. A deployed build does the same for /api through Vercel's rewrite, and opens
// the WebSocket at VITE_WS_URL on the backend directly (DR-052).
// Node's process, declared here: @types/node is not part of the approved stack.
declare const process: { env: Record<string, string | undefined> };
const backend = process.env.TABLETAP_BACKEND ?? "http://localhost:8080";

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    strictPort: true,
    // File change events do not reach WSL from a Windows drive (/mnt/c), so poll for changes.
    watch: { usePolling: true, interval: 300 },
    proxy: {
      "/api": { target: backend, changeOrigin: false },
      "/ws": { target: backend.replace(/^http/, "ws"), ws: true, changeOrigin: false },
    },
  },
  test: { include: ["src/**/*.test.ts"] },
});
