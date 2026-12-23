import type { BillSummary, CallView, OrderStatus, OrderView, SessionView, TableView } from "./types";

/** Orders still with the kitchen or waiting to be served. */
export const ACTIVE: OrderStatus[] = ["PLACED", "ACCEPTED", "PREPARING", "READY"];

/** Kitchen columns: New (Placed), Preparing (Accepted and Preparing), Ready. Oldest first in each. */
export function kitchenColumns(orders: OrderView[]) {
  const byAge = [...orders].sort((a, b) => a.placedAt.localeCompare(b.placedAt));
  return {
    fresh: byAge.filter((o) => o.status === "PLACED"),
    preparing: byAge.filter((o) => o.status === "ACCEPTED" || o.status === "PREPARING"),
    ready: byAge.filter((o) => o.status === "READY"),
  };
}

/** The kitchen's next step for an order, with its button label. */
export function kitchenAction(status: OrderStatus): { to: OrderStatus; label: string } | null {
  switch (status) {
    case "PLACED":
      return { to: "ACCEPTED", label: "Accept" };
    case "ACCEPTED":
      return { to: "PREPARING", label: "Start preparing" };
    case "PREPARING":
      return { to: "READY", label: "Mark ready" };
    default:
      return null;
  }
}

/** "just now", "1 min", "9 min", "1 h 5 min": a ticket's age. */
export function age(fromIso: string, now: number): string {
  const minutes = Math.floor(Math.max(0, now - Date.parse(fromIso)) / 60_000);
  if (minutes < 1) {
    return "just now";
  }
  if (minutes < 60) {
    return `${minutes} min`;
  }
  const rest = minutes % 60;
  return `${Math.floor(minutes / 60)} h${rest ? ` ${rest} min` : ""}`;
}

/** "just now", "30 seconds ago", "1 minute ago", "2 minutes ago", "1 hour ago". */
export function ago(fromIso: string, now: number): string {
  const seconds = Math.floor(Math.max(0, now - Date.parse(fromIso)) / 1000);
  if (seconds < 10) {
    return "just now";
  }
  if (seconds < 60) {
    return `${Math.floor(seconds / 10) * 10} seconds ago`;
  }
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60) {
    return minutes === 1 ? "1 minute ago" : `${minutes} minutes ago`;
  }
  const hours = Math.floor(minutes / 60);
  return hours === 1 ? "1 hour ago" : `${hours} hours ago`;
}

export type TileState = "calling" | "bill" | "ready" | "preparing" | "new" | "served" | "seated" | "free";

export const TILE_LABEL: Record<TileState, string> = {
  calling: "Calling",
  bill: "Bill asked",
  ready: "Ready to serve",
  preparing: "Preparing",
  new: "New order",
  served: "Served",
  seated: "Seated",
  free: "Free",
};

export interface TableTile {
  table: TableView;
  session: SessionView | null;
  state: TileState;
  /** The table's running total: its orders, without rejected and cancelled ones. */
  totalPaise: number;
  readyOrders: number;
}

/** Billable: everything except rejected and cancelled orders. */
export function billable(order: OrderView): boolean {
  return order.status !== "REJECTED" && order.status !== "CANCELLED";
}

/**
 * Each table's state for the waiter, most urgent first: a waiter call, a bill request, orders ready to serve,
 * orders with the kitchen, new orders; then served, seated (no orders) or free.
 */
export function tableTiles(tables: TableView[], sessions: SessionView[], orders: OrderView[], calls: CallView[],
  bills: BillSummary[]): TableTile[] {
  const sessionByTable = new Map(sessions.filter((s) => s.status === "OPEN").map((s) => [s.tableId, s]));
  return tables.map((table) => {
    const session = sessionByTable.get(table.id) ?? null;
    if (!session) {
      return { table, session, state: "free" as const, totalPaise: 0, readyOrders: 0 };
    }
    const mine = orders.filter((o) => o.sessionId === session.id);
    const statuses = new Set(mine.map((o) => o.status));
    const readyOrders = mine.filter((o) => o.status === "READY").length;
    const state: TileState =
      calls.some((c) => c.sessionId === session.id && c.status === "OPEN") ? "calling"
      : bills.some((b) => b.sessionId === session.id && b.status === "OPEN" && b.requestedAt) ? "bill"
      : readyOrders > 0 ? "ready"
      : statuses.has("PREPARING") || statuses.has("ACCEPTED") ? "preparing"
      : statuses.has("PLACED") ? "new"
      : mine.some(billable) ? "served"
      : "seated";
    const totalPaise = mine.filter(billable).reduce((sum, o) => sum + o.totalPaise, 0);
    return { table, session, state, totalPaise, readyOrders };
  });
}

/** "3 diners · seated 52 min" */
export function seatedLine(session: SessionView, now: number): string {
  const diners = `${session.diners} ${session.diners === 1 ? "diner" : "diners"}`;
  const since = age(session.openedAt, now);
  return `${diners} · seated ${since === "just now" ? "just now" : since}`;
}

/** "Also mark the 1 ready order as served" */
export function serveReadyLabel(count: number): string {
  return `Also mark the ${count} ready ${count === 1 ? "order" : "orders"} as served`;
}
