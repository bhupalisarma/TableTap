import { useMutation, useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { Link, useNavigate, useParams } from "react-router";
import { BackIcon } from "../../components/icons";
import { ConnectionBanner } from "../../components/ConnectionBanner";
import { Quiet } from "../../components/Quiet";
import { api } from "../../lib/api";
import { seatedLine, serveReadyLabel, TILE_LABEL, tableTiles } from "../../lib/board";
import { messageFor } from "../../lib/errors";
import { formatPaise } from "../../lib/money";
import { itemsSummary, STATUS_LABEL } from "../../lib/orders";
import type { BillView, OrderStatus, SessionDetailView } from "../../lib/types";
import { useNow } from "../../lib/useStaffData";
import { useWaiterData, useWaiterLive } from "./waiterData";

function badgeClass(status: OrderStatus): string {
  if (status === "SERVED" || status === "READY") {
    return "d-status d-status-served";
  }
  if (status === "REJECTED" || status === "CANCELLED") {
    return "d-status d-status-off";
  }
  return "d-status d-status-active";
}

/** The split as one line under the bill total, e.g. "Split equally, 3 ways: ₹373.34 · ₹373.33 · ₹373.33". */
function splitLine(bill: BillView): string | null {
  if (bill.splitMode === "EQUAL") {
    return `Split equally, ${bill.splitWays} ways: ${bill.shares.map((s) => formatPaise(s.amountPaise)).join(" · ")}`;
  }
  if (bill.splitMode === "BY_ITEMS") {
    return `Split by items: ${bill.shares.map((s) => `${s.label} ${formatPaise(s.amountPaise)}`).join(" · ")}`;
  }
  return null;
}

/** staff/06-table-detail-and-payment.html: one table's orders, serving, the bill and marking it paid. */
export function TableDetail() {
  const { tableId = "" } = useParams();
  const navigate = useNavigate();
  const now = useNow();
  const data = useWaiterData();
  const refresh = useWaiterLive();
  const [serveReady, setServeReady] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const tiles = data.tables.data && data.sessions.data && data.orders.data && data.calls.data && data.bills.data
    ? tableTiles(data.tables.data, data.sessions.data, data.orders.data, data.calls.data, data.bills.data) : null;
  const tile = tiles?.find((t) => t.table.id === tableId);
  const sessionId = tile?.session?.id ?? null;

  const detail = useQuery({
    queryKey: ["waiter", "session", sessionId],
    queryFn: () => api<SessionDetailView>(`/api/v1/table-sessions/${sessionId}`),
    enabled: !!sessionId,
  });
  const bill = useQuery({
    queryKey: ["waiter", "bill", sessionId],
    queryFn: () => api<BillView>(`/api/v1/table-sessions/${sessionId}/bill`),
    enabled: !!sessionId,
  });

  const serve = useMutation({
    mutationFn: (orderId: string) => api(`/api/v1/orders/${orderId}/status`, { method: "POST", body: { status: "SERVED" } }),
    onSuccess: () => setError(null),
    onError: (e) => setError(messageFor(e)),
    onSettled: refresh,
  });
  const paid = useMutation({
    mutationFn: (serveReadyOrders: boolean) => api<BillView>(`/api/v1/table-sessions/${sessionId}/bill/paid`,
      { method: "POST", body: { serveReadyOrders } }),
    // A repeat answers 200 with Idempotent-Replayed: true, the same as the first time.
    onSuccess: () => {
      refresh();
      navigate("/waiter", { replace: true });
    },
    onError: (e) => {
      setError(messageFor(e));
      refresh();
    },
  });

  const back = <Link to="/waiter" aria-label="Back to tables" className="d-back"><BackIcon /></Link>;
  if (!tiles) {
    return <div className="w-page" style={{ padding: 0 }}><div className="d-head" style={{ padding: "20px 20px 0" }}>{back}</div><Quiet /></div>;
  }
  if (!tile || !tile.session) {
    return (
      <div className="w-page">
        <div className="d-head" style={{ padding: "20px 0 0" }}>{back}</div>
        <h1 className="d-h1" style={{ marginTop: 10, lineHeight: 1 }}>{tile?.table.label ?? "Table"}</h1>
        <p className="d-sub">{tile ? "This table is free." : "This table doesn't exist any more."}</p>
      </div>
    );
  }

  const orders = [...(detail.data?.orders ?? [])].sort((a, b) => a.placedAt.localeCompare(b.placedAt));
  const ready = orders.filter((o) => o.status === "READY").length;
  const total = bill.data?.totalPaise ?? tile.totalPaise;
  const split = bill.data ? splitLine(bill.data) : null;

  return (
    <div className="diner-page" style={{ background: "#FBF7F1" }}>
      <div className="diner-content">
        <div className="d-head" style={{ padding: "20px 20px 0" }}>
          {back}
          {tile.state !== "seated" && tile.state !== "served" && (
            <span className={tile.state === "ready" ? "d-status d-status-served" : "d-status d-status-active"}>{TILE_LABEL[tile.state]}</span>
          )}
        </div>
        <div style={{ padding: "10px 20px 0" }}>
          <h1 className="d-h1" style={{ lineHeight: 1 }}>{tile.table.label}</h1>
          <p className="d-sub">{seatedLine(tile.session, now)}</p>
        </div>
        <ConnectionBanner style={{ margin: "18px 20px 0" }} />
        {error && <p role="alert" className="d-alert" style={{ margin: "18px 20px 0" }}>{error}</p>}
        {detail.isPending ? <Quiet /> : (
          <section style={{ margin: "18px 20px 0", borderTop: "1px solid #EAE0D4" }}>
            {orders.length === 0 && <p style={{ margin: "14px 0 0", fontSize: 13, color: "#6F5F54" }}>No orders yet.</p>}
            {orders.map((o) => (
              <div key={o.id} className="w-order">
                <div className="w-order-head"><h2>Order {o.number}</h2><span className={badgeClass(o.status)}>{STATUS_LABEL[o.status]}</span></div>
                <p style={{ margin: "4px 0 0", fontSize: 13, color: "#6F5F54" }}>{itemsSummary(o)}</p>
                {o.status === "READY" && (
                  <button type="button" className="w-act w-act-outline" style={{ marginTop: 10 }}
                    disabled={serve.isPending && serve.variables === o.id} onClick={() => serve.mutate(o.id)}>Mark served</button>
                )}
              </div>
            ))}
          </section>
        )}
        <section style={{ margin: "18px 20px 0", padding: "16px 18px", borderRadius: 16, background: "#F3EBE1" }}>
          <div style={{ display: "flex", justifyContent: "space-between", alignItems: "baseline" }}>
            <span style={{ fontSize: 14, color: "#6F5F54" }}>Bill total</span>
            <span className="brand" style={{ fontSize: 30 }}>{formatPaise(total)}</span>
          </div>
          {split && <p style={{ margin: "8px 0 0", fontSize: 13, color: "#6F5F54" }}>{split}</p>}
        </section>
      </div>
      <div className="diner-bottom">
        {ready > 0 && (
          <label className="w-check">
            <input type="checkbox" checked={serveReady} onChange={(e) => setServeReady(e.target.checked)} />
            <span>{serveReadyLabel(ready)}</span>
          </label>
        )}
        <button type="button" className="d-cta" disabled={paid.isPending || total === 0}
          onClick={() => {
            setError(null);
            paid.mutate(ready > 0 && serveReady);
          }}>Mark paid · {formatPaise(total)}</button>
      </div>
    </div>
  );
}
