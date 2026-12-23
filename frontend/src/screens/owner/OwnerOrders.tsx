import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useMemo, useState } from "react";
import { api } from "../../lib/api";
import { useAuth } from "../../lib/auth";
import { messageFor } from "../../lib/errors";
import { formatPaise } from "../../lib/money";
import { clockTime, STATUS_LABEL } from "../../lib/orders";
import { itemsList, todayRange } from "../../lib/owner";
import { topics } from "../../lib/realtime";
import { ORDER_STATUSES, type OrderCounts, type OrderStatus, type OrderView, type Page, type SessionView } from "../../lib/types";
import { useResync, useTopic } from "../../lib/useRealtime";
import { Quiet } from "../../components/Quiet";

const PAGE_SIZE = 50;

const STATUS_STYLE: Record<OrderStatus, React.CSSProperties> = {
  PLACED: { background: "#F6E3DA", color: "#8E3F2B" },
  ACCEPTED: { border: "1px solid #E2D6C8", background: "#FFFFFF", color: "#2B201A" },
  PREPARING: { background: "#F3EBE1", color: "#2B201A" },
  READY: { background: "#E3EEDC", color: "#2F5E2B" },
  SERVED: { border: "1px solid #E2D6C8", color: "#6F5F54" },
  REJECTED: { background: "#EFE7DD", color: "#6F5F54" },
  CANCELLED: { background: "#EFE7DD", color: "#6F5F54" },
};

/** owner/01-orders.html: today's orders, newest first, filtered by status with the API's counts. View only. */
export function OwnerOrders() {
  const { user } = useAuth();
  const queryClient = useQueryClient();
  const [status, setStatus] = useState<OrderStatus | null>(null);
  const [pages, setPages] = useState(1);
  // "Today" is fixed when the screen opens; reopening the screen after midnight moves it on.
  const range = useMemo(() => todayRange(), []);
  const q = `from=${encodeURIComponent(range.from)}&to=${encodeURIComponent(range.to)}`;

  const counts = useQuery({ queryKey: ["owner", "orders", "counts", range], queryFn: () => api<OrderCounts>(`/api/v1/orders/counts?${q}`) });
  const orders = useQuery({
    queryKey: ["owner", "orders", "list", range, status, pages],
    queryFn: () => api<Page<OrderView>>(`/api/v1/orders?${q}${status ? `&status=${status}` : ""}&sort=createdAt,desc&size=${PAGE_SIZE * pages}`),
    placeholderData: (previous) => previous,
  });
  // Orders carry no table label: it comes from the table sessions (newest first, today's are on the first page).
  const sessions = useQuery({
    queryKey: ["owner", "orders", "sessions"],
    queryFn: () => api<Page<SessionView>>("/api/v1/table-sessions?size=200"),
  });

  const refresh = () => void queryClient.invalidateQueries({ queryKey: ["owner", "orders"] });
  useResync(refresh);
  useTopic(user ? topics.kitchen(user.restaurantId) : null, (push) => {
    if (push.type === "ORDER_PLACED" || push.type === "ORDER_STATUS_CHANGED") {
      refresh();
    }
  });

  const tableOf = (o: OrderView) => sessions.data?.items.find((s) => s.id === o.sessionId)?.tableLabel ?? "—";
  const chip = (value: OrderStatus | null, label: string, count: number | undefined) => (
    <button key={label} type="button" className="o-chip" aria-pressed={status === value}
      onClick={() => { setStatus(value); setPages(1); }}>{label}{count !== undefined ? ` · ${count}` : ""}</button>
  );

  return (
    <div className="o-page">
      <div>
        <h1 className="o-h1">Orders</h1>
        <p className="o-sub">Every order across your tables today, newest first.</p>
      </div>
      <div role="group" aria-label="Filter by status" className="o-chips">
        {chip(null, "All", counts.data?.total)}
        {ORDER_STATUSES.map((s) => chip(s, STATUS_LABEL[s], counts.data?.byStatus[s]))}
      </div>
      {orders.isPending ? <Quiet /> : orders.isError ? <p role="alert" className="o-alert">{messageFor(orders.error)}</p> : (
        orders.data.items.length === 0 ? (
          <p style={{ margin: 0, fontSize: 14, color: "#6F5F54" }}>No orders yet today.</p>
        ) : (
          <div style={{ overflowX: "auto" }}>
            <table className="t t-13" style={{ minWidth: 760 }}>
              <thead><tr>
                <th scope="col" style={{ width: "10%" }}>Order</th>
                <th scope="col" style={{ width: "10%" }}>Table</th>
                <th scope="col" style={{ width: "42%" }}>Items</th>
                <th scope="col" style={{ width: "14%" }}>Status</th>
                <th scope="col" style={{ width: "12%" }}>Placed</th>
                <th scope="col" style={{ width: "12%", textAlign: "right" }}>Total</th>
              </tr></thead>
              <tbody>
                {orders.data.items.map((o) => {
                  const off = o.status === "REJECTED" || o.status === "CANCELLED";
                  const muted = off ? { color: "#7A6A5E" } : undefined;
                  return (
                    <tr key={o.id}>
                      <th scope="row" style={{ fontWeight: off ? 400 : 500, ...muted }}>{o.number}</th>
                      <td style={muted}>{tableOf(o)}</td>
                      <td style={muted}>{itemsList(o)}</td>
                      <td><span className="s" style={STATUS_STYLE[o.status]}>{STATUS_LABEL[o.status]}</span></td>
                      <td style={{ color: off ? "#7A6A5E" : "#6F5F54" }}>{clockTime(o.placedAt)}</td>
                      <td style={{ textAlign: "right", ...muted }}>{formatPaise(o.totalPaise)}</td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )
      )}
      {orders.data && orders.data.totalPages > 1 && (
        <button type="button" className="o-btn o-btn-quiet" style={{ alignSelf: "flex-start" }}
          disabled={orders.isFetching} onClick={() => setPages((p) => p + 1)}>Show more</button>
      )}
    </div>
  );
}
