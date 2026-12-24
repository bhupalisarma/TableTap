/**
 * Where the browser reaches the backend (DR-052).
 *
 * The API is always on the page's own origin: through the Vite proxy in development, and through Vercel's
 * `/api/*` rewrite to Render when deployed. That keeps the refresh-token cookie first-party (DR-051).
 */
export function apiUrl(path: string): string {
  return path;
}

/**
 * The STOMP endpoint. Vercel does not proxy WebSocket connections, so a deployed build connects to Render
 * directly at VITE_WS_URL (for example wss://tabletap-api.onrender.com/ws), authorised with the access token.
 * Without it (development), the page's own origin is used, through the Vite proxy.
 */
export function webSocketUrl(): string {
  return resolveWebSocketUrl(import.meta.env?.VITE_WS_URL, window.location.origin);
}

export function resolveWebSocketUrl(configured: string | undefined, pageOrigin: string): string {
  const url = configured?.trim();
  if (url) {
    return url.replace(/\/$/, "");
  }
  return pageOrigin.replace(/^http/, "ws") + "/ws";
}
