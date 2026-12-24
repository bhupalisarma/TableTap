import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from "react";
import { api } from "./api";
import { staffAuth } from "./staffAuth";
import type { SessionResponse, StaffView } from "./types";

type Status = "loading" | "signed-in" | "signed-out";

interface AuthState {
  user: StaffView | null;
  status: Status;
  /** After login, sign-up or accepting an invitation. */
  signIn(session: SessionResponse): void;
  signOut(): Promise<void>;
}

const AuthContext = createContext<AuthState | null>(null);

/**
 * Staff sign-in state. After a reload the access token is gone (it is only kept in memory): the refresh-token
 * cookie gets a new one, then GET /api/v1/staff/me restores the user (UI-SPEC 3).
 */
export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<StaffView | null>(null);
  const [status, setStatus] = useState<Status>(() =>
    staffAuth.accessToken() || staffAuth.maybeSignedIn() ? "loading" : "signed-out");

  useEffect(() => {
    let cancelled = false;
    if (status === "loading") {
      (async () => {
        const haveToken = staffAuth.accessToken() !== null || (await staffAuth.refresh());
        if (!haveToken) {
          if (!cancelled) setStatus("signed-out");
          return;
        }
        try {
          const me = await api<StaffView>("/api/v1/staff/me");
          if (!cancelled) {
            setUser(me);
            setStatus("signed-in");
          }
        } catch {
          if (!cancelled) setStatus("signed-out");
        }
      })();
    }
    return () => {
      cancelled = true;
    };
    // Runs once on start.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => staffAuth.onSignOut(() => {
    setUser(null);
    setStatus("signed-out");
  }), []);

  const signIn = useCallback((session: SessionResponse) => {
    staffAuth.start(session);
    setUser(session.user);
    setStatus("signed-in");
  }, []);

  const signOut = useCallback(async () => {
    await staffAuth.logout();
    setUser(null);
    setStatus("signed-out");
  }, []);

  const value = useMemo(() => ({ user, status, signIn, signOut }), [user, status, signIn, signOut]);
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthState {
  const state = useContext(AuthContext);
  if (!state) {
    throw new Error("useAuth outside AuthProvider");
  }
  return state;
}
