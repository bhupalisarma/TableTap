import type { BillView } from "./types";

/** "2 orders · 6 items" under the table total. */
export function billCounts(bill: Pick<BillView, "lines">): string {
  const orders = new Set(bill.lines.map((l) => l.orderId)).size;
  const items = bill.lines.reduce((n, l) => n + l.quantity, 0);
  return `${orders} ${orders === 1 ? "order" : "orders"} · ${items} ${items === 1 ? "item" : "items"}`;
}
