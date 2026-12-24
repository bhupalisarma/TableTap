import type { SessionResponse } from "./types";
import { apiUrl } from "./config";

/**
 * Staff tokens (DR-041, DR-051). The access token (15 minutes) lives only in memory and is sent as a Bearer
 * header. The refresh token is an HttpOnly cookie the backend sets on sign-in and rotates on every refresh:
 * no script, this one included, can read it. Refresh and logout carry X-Requested-With, which the backend
 * requires against cross-site requests.
 *
 * localStorage keeps only a hint that a sign-in happened, so pages don't try a refresh for diners or
 * signed-out visitors. It is not a secret: without the cookie it is worth nothing.
 */
const SIGNED_IN_HINT = "tabletap.staff.signedIn";
/** Refresh this long before the access token expires. */
const REFRESH_MARGIN_MS = 60_000;
/** Tabs share the cookie, so they refresh one at a time (a parallel refresh would look like token theft). */
const REFRESH_LOCK = "tabletap.staff.refresh";
const CSRF_HEADER = { "X-Requested-With": "XMLHttpRequest" };

let accessToken: string | null = null;
let refreshTimer: ReturnType<typeof setTimeout> | null = null;
let inFlight: Promise<boolean> | null = null;
const tokenListeners = new Set<() => void>();
const signOutListeners = new Set<() => void>();

function storage(): Storage | null {
  try {
    return typeof localStorage === "undefined" ? null : localStorage;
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

/** Runs one refresh at a time across this browser's tabs (Web Locks), or directly where unsupported. */
function acrossTabs<T>(task: () => Promise<T>): Promise<T> {
  const locks = typeof navigator === "undefined" ? undefined : navigator.locks;
  return locks ? locks.request(REFRESH_LOCK, task) : task();
}

export const staffAuth = {
  accessToken(): string | null {
    return accessToken;
  },

  /** True if this browser signed in before; only then is a refresh worth trying. */
  maybeSignedIn(): boolean {
    return storage()?.getItem(SIGNED_IN_HINT) === "1";
  },

  /** After sign-in, sign-up, invitation accept or refresh. */
  start(session: SessionResponse) {
    accessToken = session.accessToken;
    storage()?.setItem(SIGNED_IN_HINT, "1");
    schedule(session.expiresIn);
    tokenListeners.forEach((l) => l());
  },

  /** Trades the refresh cookie for a new access token. One refresh at a time; false if signed out. */
  refresh(): Promise<boolean> {
    if (inFlight) {
      return inFlight;
    }
    inFlight = (async () => {
      try {
        const response = await acrossTabs(() => fetch(apiUrl("/api/v1/auth/refresh"), {
          method: "POST",
          credentials: "same-origin",
          headers: CSRF_HEADER,
        }));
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
    const hadSession = accessToken !== null || staffAuth.maybeSignedIn();
    accessToken = null;
    storage()?.removeItem(SIGNED_IN_HINT);
    if (refreshTimer) {
      clearTimeout(refreshTimer);
      refreshTimer = null;
    }
    if (hadSession) {
      signOutListeners.forEach((l) => l());
    }
  },

  /** Revokes the refresh token on the server (which also clears the cookie), then forgets the access token. */
  async logout() {
    staffAuth.clear();
    try {
      await fetch(apiUrl("/api/v1/auth/logout"), { method: "POST", credentials: "same-origin", headers: CSRF_HEADER });
    } catch {
      // Signed out locally either way; the refresh token expires on its own.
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
