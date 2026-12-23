import { useState, type FormEvent } from "react";
import { Link, Navigate, useNavigate } from "react-router";
import { FormError, Field, StaffSplit } from "../../components/StaffSplit";
import { api } from "../../lib/api";
import { useAuth } from "../../lib/auth";
import { messageFor } from "../../lib/errors";
import { homeFor } from "../../lib/roles";
import type { SessionResponse } from "../../lib/types";

/** staff/01-staff-sign-in.html: one sign-in for owners, kitchen and waiters; routed by role. */
export function SignIn() {
  const { user, signIn } = useAuth();
  const navigate = useNavigate();
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  if (user) {
    return <Navigate to={homeFor(user.role)} replace />;
  }

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const session = await api<SessionResponse>("/api/v1/auth/login", {
        method: "POST", auth: "none", body: { email: email.trim(), password },
      });
      signIn(session);
      navigate(homeFor(session.user.role), { replace: true });
    } catch (err) {
      setError(messageFor(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <StaffSplit kicker="FOR RESTAURANT TEAMS" headline="Every table's orders, live, in one calm place."
      footnote="Owners, kitchen and waiters sign in here. Diners scan the QR code at their table.">
      <form onSubmit={submit} style={{ width: "100%", maxWidth: 380, display: "flex", flexDirection: "column", gap: 10 }}>
        <h1 className="display" style={{ margin: "0 0 6px", fontSize: 40, lineHeight: 1.05 }}>Sign in</h1>
        <p style={{ margin: "0 0 18px", fontSize: 14, color: "#6F5F54" }}>
          You'll go straight to your screen: kitchen, waiter or owner.
        </p>
        <Field id="staff-email" label="Email" type="email" value={email} onChange={setEmail}
          placeholder="you@restaurant.com" first autoComplete="username" required />
        <Field id="staff-password" label="Password" type="password" value={password} onChange={setPassword}
          autoComplete="current-password" required />
        <FormError message={error} />
        <button type="submit" className="btn btn-primary btn-desktop" style={{ marginTop: 18 }} disabled={busy}>
          Sign in
        </button>
        <p style={{ margin: "18px 0 0", fontSize: 13, color: "#6F5F54", textAlign: "center" }}>
          New restaurant? <Link to="/signup" style={{ fontWeight: 500 }}>Create an owner account</Link>
        </p>
      </form>
    </StaffSplit>
  );
}
