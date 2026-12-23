import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { Quiet } from "../../components/Quiet";
import { api } from "../../lib/api";
import { useAuth } from "../../lib/auth";
import { messageFor } from "../../lib/errors";
import type { InvitationView, Page, Role, StaffView } from "../../lib/types";

const ROLE_LABEL: Record<Role, string> = { OWNER: "Owner", KITCHEN: "Kitchen", WAITER: "Waiter" };
const MUTED = "#7A6A5E";

/**
 * owner/07-staff.html: invite kitchen staff and waiters; the team (active and deactivated) and the invites not
 * accepted yet (pending or expired) in one table.
 */
export function OwnerStaff() {
  const { user } = useAuth();
  const queryClient = useQueryClient();
  const staff = useQuery({
    queryKey: ["owner", "staff", "members"],
    queryFn: async () => (await api<Page<StaffView>>("/api/v1/staff?size=200")).items,
  });
  const invitations = useQuery({
    queryKey: ["owner", "staff", "invitations"],
    queryFn: async () => (await api<Page<InvitationView>>("/api/v1/staff/invitations?size=200")).items,
  });
  const [email, setEmail] = useState("");
  const [role, setRole] = useState<"KITCHEN" | "WAITER">("KITCHEN");
  const [formError, setFormError] = useState<string | null>(null);
  const [sent, setSent] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const refresh = () => void queryClient.invalidateQueries({ queryKey: ["owner", "staff"] });
  const invite = useMutation({
    mutationFn: (body: { email: string; role: Role }) => api<InvitationView>("/api/v1/staff/invitations", { method: "POST", body }),
    onSettled: refresh,
  });
  const action = useMutation({
    mutationFn: ({ path, method }: { key: string; path: string; method: "POST" | "DELETE" }) => api(path, { method }),
    onSuccess: () => setError(null),
    onError: (e) => setError(messageFor(e)),
    onSettled: refresh,
  });
  const busy = (key: string) => action.isPending && action.variables?.key === key;

  // Pending and expired invites only: accepted ones are on the team, revoked ones are gone. The newest per email.
  const members = staff.data ?? [];
  const open = (invitations.data ?? [])
    .filter((i) => i.status === "PENDING" || i.status === "EXPIRED")
    .filter((i) => !members.some((m) => m.email.toLowerCase() === i.email.toLowerCase()))
    .filter((i, n, all) => all.findIndex((j) => j.email.toLowerCase() === i.email.toLowerCase()) === n);

  return (
    <div className="o-page">
      <div>
        <h1 className="o-h1">Staff</h1>
        <p className="o-sub">Invite your kitchen and waiters. They set their own password from the email.</p>
      </div>
      <form style={{ display: "flex", flexWrap: "wrap", alignItems: "flex-end", gap: 12, padding: 18, borderRadius: 16, background: "#F3EBE1" }}
        onSubmit={(e) => {
          e.preventDefault();
          setFormError(null);
          setSent(null);
          invite.mutate({ email: email.trim(), role }, {
            onSuccess: (created) => {
              setSent(`Invite sent to ${created.email}.`);
              setEmail("");
            },
            onError: (err) => setFormError(messageFor(err)),
          });
        }}>
        <div style={{ flex: "1 1 280px", display: "flex", flexDirection: "column", gap: 8 }}>
          <label htmlFor="staff-email" style={{ fontSize: 13, fontWeight: 500 }}>Email</label>
          <input id="staff-email" type="email" required placeholder="name@example.com" value={email} maxLength={254}
            autoComplete="off" onChange={(e) => setEmail(e.target.value)}
            style={{ height: 46, boxSizing: "border-box", padding: "0 14px", borderRadius: 12, border: "1px solid #DCCFBF", background: "#FFFFFF", fontSize: 14, color: "#2B201A" }} />
        </div>
        <fieldset style={{ border: "none", margin: 0, padding: 0, display: "flex", flexDirection: "column", gap: 8 }}>
          <legend style={{ fontSize: 13, fontWeight: 500, padding: 0, marginBottom: 8 }}>Role</legend>
          <div style={{ display: "flex", gap: 6 }}>
            {(["KITCHEN", "WAITER"] as const).map((r) => (
              <button key={r} type="button" aria-pressed={role === r} onClick={() => setRole(r)} className="o-toggle"
                style={role === r ? { height: 46, padding: "0 16px", border: "1px solid #B5543A", background: "#FFFFFF", color: "#8E3F2B", fontWeight: 500 }
                  : { height: 46, padding: "0 16px" }}>{ROLE_LABEL[r]}</button>
            ))}
          </div>
        </fieldset>
        <button type="submit" className="o-btn" style={{ height: 46, padding: "0 20px" }} disabled={invite.isPending}>Send invite</button>
      </form>
      {formError && <p role="alert" className="o-alert">{formError}</p>}
      {sent && <p role="status" className="o-ok">{sent}</p>}
      {error && <p role="alert" className="o-alert">{error}</p>}
      {staff.isPending || invitations.isPending ? <Quiet /> : staff.isError || invitations.isError ? (
        <p role="alert" className="o-alert">{messageFor(staff.error ?? invitations.error)}</p>
      ) : (
        <div style={{ overflowX: "auto" }}>
          <table className="t" style={{ minWidth: 640 }}>
            <thead><tr>
              <th scope="col" style={{ width: "38%" }}>Email</th>
              <th scope="col" style={{ width: "16%" }}>Role</th>
              <th scope="col" style={{ width: "24%" }}>Status</th>
              <th scope="col" style={{ width: "22%" }}><span className="sr-only">Actions</span></th>
            </tr></thead>
            <tbody>
              {members.filter((m) => m.active).map((m) => {
                const me = m.id === user?.id;
                const muted = m.active ? undefined : { color: MUTED };
                return (
                  <tr key={m.id}>
                    <th scope="row" style={{ fontWeight: m.active ? 500 : 400, ...muted }}>{m.email}</th>
                    <td style={muted}>{ROLE_LABEL[m.role]}</td>
                    <td style={{ color: m.active ? "#2F5E2B" : MUTED }}>{m.active ? (me ? "Active · you" : "Active") : "Deactivated"}</td>
                    <td style={{ textAlign: "right" }}>
                      {m.role !== "OWNER" && (m.active ? (
                        <button type="button" className="o-small warn" disabled={busy(m.id)}
                          onClick={() => action.mutate({ key: m.id, path: `/api/v1/staff/${m.id}/deactivate`, method: "POST" })}>Deactivate</button>
                      ) : (
                        <button type="button" className="o-small" disabled={busy(m.id)}
                          onClick={() => action.mutate({ key: m.id, path: `/api/v1/staff/${m.id}/reactivate`, method: "POST" })}>Reactivate</button>
                      ))}
                    </td>
                  </tr>
                );
              })}
              {open.map((i) => (
                <tr key={i.id}>
                  <th scope="row" style={{ fontWeight: 500 }}>{i.email}</th>
                  <td>{ROLE_LABEL[i.role]}</td>
                  <td style={{ color: "#6F5F54" }}>{i.status === "EXPIRED" ? "Invite expired" : "Invited, not joined yet"}</td>
                  <td style={{ textAlign: "right", whiteSpace: "nowrap" }}>
                    <button type="button" className="o-small" disabled={busy(i.id)} onClick={() => {
                      setSent(null);
                      invite.mutate({ email: i.email, role: i.role }, {
                        onSuccess: () => { setError(null); setSent(`Invite sent again to ${i.email}.`); },
                        onError: (err) => setError(messageFor(err)),
                      });
                    }}>Resend</button>{" "}
                    {i.status === "PENDING" && (
                      <button type="button" className="o-small warn" disabled={busy(i.id)}
                        onClick={() => action.mutate({ key: i.id, path: `/api/v1/staff/invitations/${i.id}`, method: "DELETE" })}>Revoke</button>
                    )}
                  </td>
                </tr>
              ))}
              {members.filter((m) => !m.active).map((m) => {
                const me = m.id === user?.id;
                const muted = m.active ? undefined : { color: MUTED };
                return (
                  <tr key={m.id}>
                    <th scope="row" style={{ fontWeight: m.active ? 500 : 400, ...muted }}>{m.email}</th>
                    <td style={muted}>{ROLE_LABEL[m.role]}</td>
                    <td style={{ color: m.active ? "#2F5E2B" : MUTED }}>{m.active ? (me ? "Active · you" : "Active") : "Deactivated"}</td>
                    <td style={{ textAlign: "right" }}>
                      {m.role !== "OWNER" && (m.active ? (
                        <button type="button" className="o-small warn" disabled={busy(m.id)}
                          onClick={() => action.mutate({ key: m.id, path: `/api/v1/staff/${m.id}/deactivate`, method: "POST" })}>Deactivate</button>
                      ) : (
                        <button type="button" className="o-small" disabled={busy(m.id)}
                          onClick={() => action.mutate({ key: m.id, path: `/api/v1/staff/${m.id}/reactivate`, method: "POST" })}>Reactivate</button>
                      ))}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}
