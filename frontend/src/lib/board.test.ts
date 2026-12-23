import { describe, expect, it } from "vitest";
import { age, ago, kitchenAction, kitchenColumns, seatedLine, serveReadyLabel, tableTiles } from "./board";
import type { BillSummary, CallView, OrderStatus, OrderView, SessionView, TableView } from "./types";

const NOW = Date.parse("2026-12-23T10:00:00Z");
const minutesAgo = (m: number) => new Date(NOW - m * 60_000).toISOString();
const order = (id: string, status: OrderStatus, sessionId = "s1", placed = 1, totalPaise = 1000): OrderView => ({
  id, number: 1, sessionId, status, totalPaise, placedAt: minutesAgo(placed), updatedAt: minutesAgo(placed),
  items: [], placedByMe: null, history: null,
});
const table = (id: string, label: string): TableView => ({ id, label, createdAt: "", qrToken: null, qrUrl: null, tokenRotatedAt: null });
const session = (id: string, tableId: string): SessionView => ({ id, tableId, tableLabel: tableId, status: "OPEN",
  openedAt: minutesAgo(52), closedAt: null, diners: 3 });

describe("kitchen board", () => {
  it("puts Accepted and Preparing orders in one column, oldest first", () => {
    const cols = kitchenColumns([order("a", "PREPARING", "s1", 2), order("b", "ACCEPTED", "s1", 9),
      order("c", "PLACED"), order("d", "READY"), order("e", "SERVED")]);
    expect(cols.fresh.map((o) => o.id)).toEqual(["c"]);
    expect(cols.preparing.map((o) => o.id)).toEqual(["b", "a"]);
    expect(cols.ready.map((o) => o.id)).toEqual(["d"]);
  });

  it("offers each next step", () => {
    expect(kitchenAction("PLACED")).toEqual({ to: "ACCEPTED", label: "Accept" });
    expect(kitchenAction("ACCEPTED")).toEqual({ to: "PREPARING", label: "Start preparing" });
    expect(kitchenAction("PREPARING")).toEqual({ to: "READY", label: "Mark ready" });
    expect(kitchenAction("READY")).toBeNull();
  });

  it("writes ages as the screens do", () => {
    expect(age(minutesAgo(0.5), NOW)).toBe("just now");
    expect(age(minutesAgo(9), NOW)).toBe("9 min");
    expect(age(minutesAgo(65), NOW)).toBe("1 h 5 min");
    expect(ago(new Date(NOW - 34_000).toISOString(), NOW)).toBe("30 seconds ago");
    expect(ago(minutesAgo(2), NOW)).toBe("2 minutes ago");
    expect(ago(minutesAgo(1), NOW)).toBe("1 minute ago");
  });
});

describe("waiter tables", () => {
  const tables = [table("t1", "Table 1"), table("t2", "Table 2"), table("t4", "Table 4"), table("t6", "Table 6"), table("t7", "Table 7")];
  const sessions = [session("s2", "t2"), session("s4", "t4"), session("s6", "t6"), session("s7", "t7")];
  const orders = [order("a", "PREPARING", "s2", 5, 101000), order("b", "READY", "s4", 5, 74000),
    order("c", "READY", "s6", 5, 54000), order("d", "SERVED", "s7", 30, 112000), order("e", "REJECTED", "s7", 30, 999)];
  const calls = [{ id: "c", sessionId: "s4", status: "OPEN" } as CallView];
  const bills = [{ sessionId: "s7", status: "OPEN", requestedAt: minutesAgo(2) } as BillSummary];

  it("shows the most urgent state per table, and the billable total", () => {
    const tiles = tableTiles(tables, sessions, orders, calls, bills);
    expect(tiles.map((t) => t.state)).toEqual(["free", "preparing", "calling", "ready", "bill"]);
    expect(tiles.find((t) => t.table.id === "t7")?.totalPaise).toBe(112000);
    expect(tiles.find((t) => t.table.id === "t6")?.readyOrders).toBe(1);
  });

  it("describes the table and the serve-ready tick box", () => {
    expect(seatedLine(sessions[0], NOW)).toBe("3 diners · seated 52 min");
    expect(serveReadyLabel(1)).toBe("Also mark the 1 ready order as served");
    expect(serveReadyLabel(2)).toBe("Also mark the 2 ready orders as served");
  });
});
