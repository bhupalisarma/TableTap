import { useEffect, type ReactNode } from "react";
import { Navigate, useLocation } from "react-router";
import { useAuth } from "../lib/auth";
import { realtime } from "../lib/realtime";
import { destinationFor } from "../lib/roles";
import { staffAuth } from "../lib/staffAuth";
import { Quiet } from "./Quiet";

/**
 * A staff area: signed-in staff whose role may open this path. Others go to sign in, or to their own screen.
 * Also keeps the realtime connection open with the staff token, restarting it after each token refresh.
 */
export function RequireStaff({ children }: { children: ReactNode }) {
  const { user, status } = useAuth();
  const location = useLocation();

  useEffect(() => {
    if (!user) {
      return;
    }
    realtime.start(`staff:${user.id}`, () => staffAuth.accessToken());
    const stopListening = staffAuth.onToken(() => realtime.restart());
    return () => {
      stopListening();
      realtime.stop();
    };
  }, [user]);

  if (status === "loading") {
    return <Quiet />;
  }
  if (!user) {
    return <Navigate to="/login" replace />;
  }
  const destination = destinationFor(user.role, location.pathname);
  if (destination !== location.pathname) {
    return <Navigate to={destination} replace />;
  }
  return <>{children}</>;
}
