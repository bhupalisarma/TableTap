import type { SessionResponse } from "./types";
import { apiUrl } from "./config";

/**
 * Staff tokens (DR-041). The access token (15 minutes) lives only in memory. The refresh token is kept in
 * sessionStorage, so a reload in the same tab stays signed in, while closing the tab ends it. It is rotated
 * on every refresh, and the backend revokes the whole login if an old one is replayed.
 */
const REFRESH_KEY = "tabletap.staff.refreshToken";
/** Refresh this long before the access token expires. */
const REFRESH_MARGIN_MS = 60_000;

let accessToken: string | null = null;
let refreshTimer: ReturnType<typeof setTimeout> | null = null;
let inFlight: Promise<boolean> | null = null;
const tokenListeners = new Set<() => void>();
const signOutListeners = new Set<() => void>();

function storage(): Storage | null {
  try {
    return typeof sessionStorage === "undefined" ? null : sessionStorage;
  } catch {
    return null;
  }
}

function schedule(expiresInSeconds: number) {
  if (refreshTimer) {
    clearTimeout(refreshTimer);
  }
  const delay = Math.max(5_000, expiresInSeconds * 1000 - REFRESH_MARGIN_MS);
  refreshTimer = setTimeout(() => void staffAuth.refresh(), delay);
}

export const staffAuth = {
  accessToken(): string | null {
    return accessToken;
  },

  hasRefreshToken(): boolean {
    return !!storage()?.getItem(REFRESH_KEY);
  },

  /** After sign-in, sign-up, invitation accept or refresh. */
  start(session: SessionResponse) {
    accessToken = session.accessToken;
    storage()?.setItem(REFRESH_KEY, session.refreshToken);
    schedule(session.expiresIn);
    tokenListeners.forEach((l) => l());
  },

  /** Rotates the refresh token for a new access token. One refresh at a time; false if signed out. */
  refresh(): Promise<boolean> {
    if (inFlight) {
      return inFlight;
    }
    const refreshToken = storage()?.getItem(REFRESH_KEY);
    if (!refreshToken) {
      return Promise.resolve(false);
    }
    inFlight = (async () => {
      try {
        const response = await fetch(apiUrl("/api/v1/auth/refresh"), {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ refreshToken }),
        });
        if (!response.ok) {
          // A network error is not a sign-out; a refused token is.
          if (response.status === 401 || response.status === 400) {
            staffAuth.clear();
          }
          return false;
        }
        staffAuth.start((await response.json()) as SessionResponse);
        return true;
      } catch {
        return false;
      } finally {
        inFlight = null;
      }
    })();
    return inFlight;
  },

  /** Forgets both tokens (sign-out, or a refresh token the server refused). */
  clear() {
    const hadSession = accessToken !== null || staffAuth.hasRefreshToken();
    accessToken = null;
    storage()?.removeItem(REFRESH_KEY);
    if (refreshTimer) {
      clearTimeout(refreshTimer);
      refreshTimer = null;
    }
    if (hadSession) {
      signOutListeners.forEach((l) => l());
    }
  },

  /** Revokes the refresh token on the server, then forgets both tokens. */
  async logout() {
    const refreshToken = storage()?.getItem(REFRESH_KEY);
    staffAuth.clear();
    if (refreshToken) {
      try {
        await fetch(apiUrl("/api/v1/auth/logout"), {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ refreshToken }),
        });
      } catch {
        // Signed out locally either way; the refresh token expires on its own.
      }
    }
  },

  /** Called after every new access token (realtime reconnects with it). */
  onToken(listener: () => void): () => void {
    tokenListeners.add(listener);
    return () => tokenListeners.delete(listener);
  },

  onSignOut(listener: () => void): () => void {
    signOutListeners.add(listener);
    return () => signOutListeners.delete(listener);
  },
};
