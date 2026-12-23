import { useState, type FormEvent } from "react";
import { Link, Navigate, useNavigate } from "react-router";
import { FormError, Field, StaffSplit } from "../../components/StaffSplit";
import { api } from "../../lib/api";
import { useAuth } from "../../lib/auth";
import { ApiError, messageFor } from "../../lib/errors";
import { homeFor } from "../../lib/roles";
import type { SessionResponse } from "../../lib/types";

/** staff/02-owner-sign-up.html: creates the restaurant and signs the owner in. */
export function SignUp() {
  const { user, signIn } = useAuth();
  const navigate = useNavigate();
  const [restaurantName, setRestaurantName] = useState("");
  const [displayName, setDisplayName] = useState("");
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
      const session = await api<SessionResponse>("/api/v1/auth/signup", {
        method: "POST", auth: "none",
        body: { email: email.trim(), password, displayName: displayName.trim(), restaurantName: restaurantName.trim() },
      });
      signIn(session);
      navigate(homeFor(session.user.role), { replace: true });
    } catch (err) {
      // The API's validation message names the field (e.g. the password length); it is plain English.
      setError(err instanceof ApiError && err.code === "VALIDATION_FAILED" ? passwordOrFieldMessage(err) : messageFor(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <StaffSplit kicker="FOR RESTAURANT OWNERS" headline="Set up your restaurant in a few minutes."
      footnote="Add your menu and tables next, then invite your kitchen and waiters.">
      <form onSubmit={submit} style={{ width: "100%", maxWidth: 380, display: "flex", flexDirection: "column", gap: 10 }}>
        <h1 className="display" style={{ margin: "0 0 6px", fontSize: 40, lineHeight: 1.05 }}>Create your restaurant</h1>
        <p style={{ margin: "0 0 18px", fontSize: 14, color: "#6F5F54" }}>
          You'll be the owner. You can invite staff once you're in.
        </p>
        <Field id="signup-restaurant" label="Restaurant name" value={restaurantName} onChange={setRestaurantName}
          first required maxLength={120} autoComplete="organization" />
        <Field id="signup-name" label="Your name" value={displayName} onChange={setDisplayName}
          placeholder="Name your staff will see" required maxLength={80} autoComplete="name" />
        <Field id="signup-email" label="Email" type="email" value={email} onChange={setEmail}
          placeholder="you@restaurant.com" required maxLength={254} autoComplete="username" />
        <Field id="signup-password" label="Password" type="password" value={password} onChange={setPassword}
          help="10 to 64 characters. Use one you don't use anywhere else." required autoComplete="new-password" />
        <FormError message={error} />
        <button type="submit" className="btn btn-primary btn-desktop" style={{ marginTop: 18 }} disabled={busy}>
          Create account
        </button>
        <p style={{ margin: "18px 0 0", fontSize: 13, color: "#6F5F54", textAlign: "center" }}>
          Already have an account? <Link to="/login" style={{ fontWeight: 500 }}>Sign in</Link>
        </p>
      </form>
    </StaffSplit>
  );
}

/** Validation failures at sign-up: the password rules are the usual cause, so say them plainly. */
export function passwordOrFieldMessage(error: ApiError): string {
  if (/password/i.test(error.message)) {
    return "The password must be 10 to 64 characters.";
  }
  if (/email/i.test(error.message)) {
    return "Enter a valid email address.";
  }
  return "Check the fields and try again.";
}
