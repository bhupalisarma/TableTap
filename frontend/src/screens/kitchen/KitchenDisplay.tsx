import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { useNavigate } from "react-router";
import { ConnectionBanner } from "../../components/ConnectionBanner";
import { Quiet } from "../../components/Quiet";
import { api } from "../../lib/api";
import { useAuth } from "../../lib/auth";
import { age, kitchenAction, kitchenColumns } from "../../lib/board";
import { messageFor } from "../../lib/errors";
import { topics } from "../../lib/realtime";
import type { OrderStatus, OrderView, Page, SessionView } from "../../lib/types";
import { useConnectionState, useResync, useTopic } from "../../lib/useRealtime";
import { useNow, useRestaurant, useTheme } from "../../lib/useStaffData";

const THEME_KEY = "tabletap.kitchen.theme";
const ORDERS_KEY = ["kitchen", "orders"] as const;
const SESSIONS_KEY = ["kitchen", "sessions"] as const;

/**
 * staff/04-kitchen-display.html: New, Preparing (Accepted and Preparing) and Ready, live. Dark by default with a
 * light mode switch; the choice is a display preference kept in localStorage (nothing sensitive).
 */
export function KitchenDisplay() {
  const { user, signOut } = useAuth();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const restaurant = useRestaurant();
  const connection = useConnectionState();
  const now = useNow();
  const [theme, setTheme] = useState<"dark" | "light">(() => (localStorage.getItem(THEME_KEY) === "light" ? "light" : "dark"));
  const [error, setError] = useState<string | null>(null);
  useTheme(theme);

  const orders = useQuery({
    queryKey: ORDERS_KEY,
    queryFn: () => api<Page<OrderView>>("/api/v1/orders?status=PLACED&status=ACCEPTED&status=PREPARING&status=READY&size=200"),
  });
  // Orders carry no table label: it comes from the open table sessions.
  const sessions = useQuery({
    queryKey: SESSIONS_KEY,
    queryFn: () => api<Page<SessionView>>("/api/v1/table-sessions?status=OPEN&size=200"),
  });

  const refresh = () => {
    void queryClient.invalidateQueries({ queryKey: ["kitchen"] });
  };
  useResync(refresh);
  useTopic(user ? topics.kitchen(user.restaurantId) : null, (push) => {
    if (push.type === "ORDER_PLACED" || push.type === "ORDER_STATUS_CHANGED") {
      refresh();
    }
  });

  const move = useMutation({
    mutationFn: ({ order, to }: { order: OrderView; to: OrderStatus }) =>
      api<OrderView>(`/api/v1/orders/${order.id}/status`, { method: "POST", body: { status: to } }),
    onSuccess: () => {
      setError(null);
      refresh();
    },
    onError: (e) => {
      setError(messageFor(e));
      refresh();
    },
  });

  const label = (o: OrderView) => sessions.data?.items.find((s) => s.id === o.sessionId)?.tableLabel ?? "Table";
  const columns = kitchenColumns(orders.data?.items ?? []);
  const busy = (o: OrderView) => move.isPending && move.variables?.order.id === o.id;

  const ticket = (o: OrderView, extra: { className?: string; meta: React.ReactNode; footer: React.ReactNode }) => (
    <article key={o.id} className={`kds-card${extra.className ? ` ${extra.className}` : ""}`} aria-label={`Order ${o.number}`}>
      <div className="kds-card-head"><span>{label(o)}</span><span className="kds-meta">{extra.meta}</span></div>
      <ul className="kds-items">
        {o.items.map((i, n) => (
          <li key={n}>{i.quantity} × {i.name}
            {i.note && <span className="kds-note">Note: {i.note}</span>}
          </li>
        ))}
      </ul>
      {extra.footer}
    </article>
  );

  return (
    <div className="kds">
      <header className="kds-head">
        <div style={{ display: "flex", alignItems: "baseline", gap: 14 }}>
          <h1>Kitchen</h1>
          <span style={{ fontSize: 13, color: "var(--text-2)" }}>{restaurant.data?.name ?? ""}</span>
          {connection === "connected" && <span className="kds-live">Live</span>}
        </div>
        <div style={{ display: "flex", gap: 10 }}>
          <button type="button" className="kds-pill" onClick={() => {
            const next = theme === "dark" ? "light" : "dark";
            localStorage.setItem(THEME_KEY, next);
            setTheme(next);
          }}>{theme === "dark" ? "Light mode" : "Dark mode"}</button>
          <button type="button" className="kds-pill" style={{ color: "var(--text-2)" }} onClick={async () => {
            await signOut();
            navigate("/login", { replace: true });
          }}>Sign out</button>
        </div>
      </header>
      <ConnectionBanner style={{ margin: 0 }} />
      {error && <p role="alert" className="d-alert" style={{ margin: 0 }}>{error}</p>}
      {orders.isPending ? <Quiet /> : orders.isError ? (
        <p role="alert" className="d-alert" style={{ margin: 0 }}>{messageFor(orders.error)}</p>
      ) : (
        <div className="kds-cols">
          <section className="kds-col" aria-label="New">
            <h2 style={{ color: "var(--k-new)" }}>NEW · {columns.fresh.length}</h2>
            {columns.fresh.map((o, i) => ticket(o, {
              className: i === 0 ? "first-new" : undefined,
              meta: `Order ${o.number} · ${age(o.placedAt, now)}`,
              footer: (
                <div style={{ display: "grid", gridTemplateColumns: "repeat(2, minmax(0, 1fr))", gap: 8, marginTop: 14 }}>
                  <button type="button" className="kds-btn kds-btn-ghost" disabled={busy(o)}
                    onClick={() => move.mutate({ order: o, to: "REJECTED" })}>Reject</button>
                  <button type="button" className="kds-btn kds-btn-accent" disabled={busy(o)}
                    onClick={() => move.mutate({ order: o, to: "ACCEPTED" })}>Accept</button>
                </div>
              ),
            }))}
            {columns.fresh.length === 0 && <Empty>No new orders.</Empty>}
          </section>
          <section className="kds-col" aria-label="Preparing">
            <h2>PREPARING · {columns.preparing.length}</h2>
            {columns.preparing.map((o) => {
              const next = kitchenAction(o.status)!;
              return ticket(o, {
                meta: <>{o.status === "ACCEPTED" && <span className="kds-tag">Accepted</span>}Order {o.number} · {age(o.placedAt, now)}</>,
                footer: (
                  <button type="button" className="kds-btn kds-btn-main" disabled={busy(o)}
                    onClick={() => move.mutate({ order: o, to: next.to })}>{next.label}</button>
                ),
              });
            })}
            {columns.preparing.length === 0 && <Empty>Nothing in preparation.</Empty>}
          </section>
          <section className="kds-col" aria-label="Ready">
            <h2 style={{ color: "var(--k-ready-head)" }}>READY · {columns.ready.length}</h2>
            {columns.ready.map((o) => ticket(o, {
              className: "ready",
              meta: `Order ${o.number} · ready ${age(o.updatedAt, now).replace("just now", "now")}`,
              footer: <p style={{ margin: "14px 0 0", fontSize: 13, color: "var(--k-ready-text)" }}>Waiting for a waiter to serve</p>,
            }))}
            {columns.ready.length === 0 && <Empty>Nothing waiting to be served.</Empty>}
          </section>
        </div>
      )}
    </div>
  );
}

function Empty({ children }: { children: string }) {
  return <p style={{ margin: 0, fontSize: 13, color: "var(--text-2)" }}>{children}</p>;
}
