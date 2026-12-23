/** The API origin: empty in development (same origin, through the Vite proxy), VITE_API_URL when deployed. */
export const API_ORIGIN: string = (import.meta.env?.VITE_API_URL ?? "").replace(/\/$/, "");

export function apiUrl(path: string): string {
  return API_ORIGIN + path;
}

/** The STOMP endpoint, ws(s)://<api origin>/ws. */
export function webSocketUrl(): string {
  const base = API_ORIGIN || window.location.origin;
  return base.replace(/^http/, "ws") + "/ws";
}
