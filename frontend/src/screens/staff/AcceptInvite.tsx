import { useQuery } from "@tanstack/react-query";
import { useState, type FormEvent } from "react";
import { useLocation, useNavigate } from "react-router";
import { Quiet } from "../../components/Quiet";
import { FormError, Field } from "../../components/StaffSplit";
import { api } from "../../lib/api";
import { useAuth } from "../../lib/auth";
import { ApiError, detailString, messageFor, problemFor } from "../../lib/errors";
import { homeFor } from "../../lib/roles";
import type { InvitationPreview, Role, SessionResponse } from "../../lib/types";
import { EmailAlreadyUsed, InviteExpired, InviteInvalid } from "../problems/InviteProblems";
import { passwordOrFieldMessage } from "./SignUp";

/** How the screen names each invited role. The design draws the kitchen version only. */
const ROLE_WORDS: Record<Exclude<Role, "OWNER">, { joinAs: string; button: string }> = {
  KITCHEN: { joinAs: "kitchen staff", button: "Accept and open kitchen" },
  WAITER: { joinAs: "a waiter", button: "Accept and open tables" },
};

/**
 * staff/03-accept-invite.html at /invite#{token} (the token is in the # part, so it never reaches a server log).
 * Problem screens: 08 expired, 09 used or cancelled, 10 email already used.
 */
export function AcceptInvite() {
  const location = useLocation();
  const navigate = useNavigate();
  const { signIn } = useAuth();
  const token = decodeURIComponent(location.hash.replace(/^#/, ""));
  const [displayName, setDisplayName] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [failure, setFailure] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);

  const preview = useQuery({
    queryKey: ["invitation", token],
    queryFn: () => api<InvitationPreview>("/api/v1/auth/invitations/preview",
      { method: "POST", auth: "none", body: { token } }),
    enabled: token.length > 0,
    retry: false,
    staleTime: Infinity,
  });

  const problemError = failure ?? preview.error;
  if (!token) {
    return <InviteInvalid />;
  }
  const problem = problemFor(problemError, "invite");
  if (problem === "invite-expired") {
    return <InviteExpired restaurantName={detailString(problemError, "restaurantName")} />;
  }
  if (problem === "invite-invalid") {
    return <InviteInvalid />;
  }
  if (problem === "email-already-used") {
    return <EmailAlreadyUsed restaurantName={detailString(problemError, "restaurantName")} />;
  }
  if (preview.isPending) {
    return <Quiet />;
  }
  if (!preview.data) {
    return <div className="phone"><FormError message={messageFor(preview.error)} /></div>;
  }
  const invitation = preview.data;
  const words = ROLE_WORDS[invitation.role === "WAITER" ? "WAITER" : "KITCHEN"];

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const session = await api<SessionResponse>("/api/v1/auth/invitations/accept", {
        method: "POST", auth: "none", body: { token, password, displayName: displayName.trim() },
      });
      signIn(session);
      navigate(homeFor(session.user.role), { replace: true });
    } catch (err) {
      if (problemFor(err, "invite")) {
        setFailure(err);
      } else {
        setError(err instanceof ApiError && err.code === "VALIDATION_FAILED" ? passwordOrFieldMessage(err) : messageFor(err));
      }
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="phone">
      <span className="brand" style={{ marginTop: 28, fontSize: 22 }}>TableTap</span>
      <p className="kicker" style={{ margin: "56px 0 0" }}>YOU'RE INVITED</p>
      <h1 className="display" style={{ margin: "8px 0 0", fontSize: 40, lineHeight: 1.08 }}>
        Join {invitation.restaurantName ?? "the team"} as {words.joinAs}
      </h1>
      <p style={{ margin: "12px 0 0", fontSize: 14, lineHeight: 1.6, color: "#6F5F54" }}>
        Invited by the owner. Set a password to finish joining. This link expires 72 hours after it was sent.
      </p>
      <form onSubmit={submit} style={{ margin: "32px 0 32px", display: "flex", flexDirection: "column", gap: 10 }}>
        <Field id="invite-email" label="Email" type="email" value={invitation.email} readOnly first />
        <Field id="invite-name" label="Your name" value={displayName} onChange={setDisplayName}
          placeholder="Name your team will see" required maxLength={80} autoComplete="name" />
        <Field id="invite-password" label="Choose a password" type="password" value={password} onChange={setPassword}
          help="Use a password you don't use anywhere else." required autoComplete="new-password" />
        <FormError message={error} />
        <button type="submit" className="btn btn-primary" style={{ marginTop: 18 }} disabled={busy}>{words.button}</button>
      </form>
    </div>
  );
}
