import { Link } from "react-router";
import { ClockIcon, LinkBrokenIcon, MailIcon } from "../../components/icons";
import { ProblemScreen } from "../../components/ProblemScreen";

/** problems/08-invite-expired.html (410 INVITATION_EXPIRED). */
export function InviteExpired({ restaurantName }: { restaurantName: string | null }) {
  return (
    <ProblemScreen icon={<ClockIcon />} title="This invite has expired" headerRight={restaurantName ?? undefined}
      actions={
        <p style={{ margin: "18px 0 0", textAlign: "center", fontSize: 13, color: "#6F5F54" }}>
          Already joined? <Link to="/login" style={{ fontWeight: 500 }}>Sign in</Link>
        </p>
      }>
      Invite links last 72 hours. Ask the owner to invite you again.
    </ProblemScreen>
  );
}

/** problems/09-invite-used-or-cancelled.html (404 INVITATION_INVALID). */
export function InviteInvalid() {
  return (
    <ProblemScreen icon={<LinkBrokenIcon />} title="This invite link doesn't work"
      actions={<Link to="/login" className="btn btn-primary btn-block">Sign in</Link>}>
      It may have been used already, or the owner cancelled it. If you've joined, sign in. Otherwise, ask the owner
      for a new invite.
    </ProblemScreen>
  );
}

/** problems/10-email-already-used.html (409 EMAIL_TAKEN at accept). */
export function EmailAlreadyUsed({ restaurantName }: { restaurantName: string | null }) {
  return (
    <ProblemScreen icon={<MailIcon />} title="This email already has a TableTap account">
      It's used at another restaurant, so it can't join {restaurantName ?? "this restaurant"}. Ask the owner to invite
      a different email.
    </ProblemScreen>
  );
}
