import { useMutation } from "@tanstack/react-query";
import { Link, useNavigate } from "react-router";
import { ConnectionBanner } from "../../components/ConnectionBanner";
import { Quiet } from "../../components/Quiet";
import { api } from "../../lib/api";
import { useAuth } from "../../lib/auth";
import { ago, TILE_LABEL, tableTiles } from "../../lib/board";
import { messageFor } from "../../lib/errors";
import { formatPaise } from "../../lib/money";
import { useNow, useRestaurant } from "../../lib/useStaffData";
import { useWaiterData, useWaiterLive } from "./waiterData";

const BellIcon = () => (
  <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="#E9A98F" strokeWidth="1.5" strokeLinecap="round"
    strokeLinejoin="round" aria-hidden="true"><path d="M6 16V11a6 6 0 0 1 12 0v5l1.5 2h-15z" /><path d="M10 20a2 2 0 0 0 4 0" /></svg>
);
const ReceiptIcon = () => (
  <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="#B5543A" strokeWidth="1.5" strokeLinecap="round"
    strokeLinejoin="round" aria-hidden="true"><path d="M6 3h12v18l-3-2-3 2-3-2-3 2z" /><path d="M9 8h6M9 12h6" /></svg>
);

/** staff/05-waiter-tables.html: waiter calls and bill requests on top, then every table's state. */
export function WaiterTables() {
  const { signOut } = useAuth();
  const navigate = useNavigate();
  const restaurant = useRestaurant();
  const now = useNow(10_000);
  const data = useWaiterData();
  const refresh = useWaiterLive();

  const acknowledge = useMutation({
    mutationFn: (callId: string) => api(`/api/v1/waiter-calls/${callId}/acknowledge`, { method: "POST" }),
    onSettled: refresh,
  });

  const loading = data.tables.isPending || data.sessions.isPending || data.orders.isPending
    || data.calls.isPending || data.bills.isPending;
  const failed = [data.tables, data.sessions, data.orders, data.calls, data.bills].find((q) => q.isError);
  const tiles = loading || failed ? [] : tableTiles(data.tables.data ?? [], data.sessions.data ?? [], data.orders.data ?? [],
    data.calls.data ?? [], data.bills.data ?? []);
  const calls = [...(data.calls.data ?? [])].sort((a, b) => a.createdAt.localeCompare(b.createdAt));
  const billAsks = (data.bills.data ?? []).filter((b) => b.requestedAt)
    .sort((a, b) => (a.requestedAt ?? "").localeCompare(b.requestedAt ?? ""));

  return (
    <div className="w-page">
      <div style={{ paddingTop: 24, display: "flex", justifyContent: "space-between", alignItems: "baseline" }}>
        <h1 className="display" style={{ margin: 0, fontSize: 36 }}>Tables</h1>
        <span style={{ display: "flex", flexDirection: "column", alignItems: "flex-end", gap: 2 }}>
          <span style={{ fontSize: 12, color: "#6F5F54" }}>{restaurant.data ? `${restaurant.data.name} · Waiter` : "Waiter"}</span>
          <button type="button" className="w-signout" onClick={async () => {
            await signOut();
            navigate("/login", { replace: true });
          }}>Sign out</button>
        </span>
      </div>
      <ConnectionBanner style={{ margin: "16px 0 0" }} />
      {acknowledge.isError && <p role="alert" className="d-alert" style={{ margin: "16px 0 0" }}>{messageFor(acknowledge.error)}</p>}
      {(calls.length > 0 || billAsks.length > 0) && (
        <section aria-label="Waiter calls" style={{ marginTop: 16, display: "flex", flexDirection: "column", gap: 10 }}>
          {calls.map((c) => (
            <div key={c.id} className="w-alert w-alert-call">
              <BellIcon />
              <div style={{ flex: 1 }}>
                <p className="w-alert-title">{c.tableLabel} is calling</p>
                <p className="w-alert-when" style={{ color: "#D9C9B8" }}>{ago(c.createdAt, now)}</p>
              </div>
              <button type="button" className="w-act w-act-call" disabled={acknowledge.isPending && acknowledge.variables === c.id}
                onClick={() => acknowledge.mutate(c.id)}>On my way</button>
            </div>
          ))}
          {billAsks.map((b) => (
            <div key={b.billId} className="w-alert w-alert-bill">
              <ReceiptIcon />
              <div style={{ flex: 1 }}>
                <p className="w-alert-title">{b.tableLabel} asked for the bill</p>
                <p className="w-alert-when" style={{ color: "#6F5F54" }}>{ago(b.requestedAt!, now)}</p>
              </div>
              <Link to={`/waiter/tables/${b.tableId}`} className="w-act w-act-outline">Open</Link>
            </div>
          ))}
        </section>
      )}
      {loading ? <Quiet /> : failed ? (
        <p role="alert" className="d-alert" style={{ margin: "20px 0 0" }}>{messageFor(failed.error)}</p>
      ) : tiles.length === 0 ? (
        <p style={{ margin: "20px 0 0", fontSize: 14, color: "#6F5F54" }}>No tables yet.</p>
      ) : (
        <div className="w-grid">
          {tiles.map((t) => t.state === "free" ? (
            <div key={t.table.id} className="w-tile free"><span>{t.table.label}</span><span>Free</span></div>
          ) : (
            <Link key={t.table.id} to={`/waiter/tables/${t.table.id}`}
              className={`w-tile${t.state === "calling" ? " calling" : t.state === "ready" ? " ready" : ""}`}>
              <span>{t.table.label}</span>
              <span>{TILE_LABEL[t.state]} · {formatPaise(t.totalPaise)}</span>
            </Link>
          ))}
        </div>
      )}
    </div>
  );
}
