import type { BillView, OrderStatus, OrderView } from "./types";

/** The four steps on a diner's order card. */
export const PROGRESS: OrderStatus[] = ["PLACED", "ACCEPTED", "PREPARING", "READY"];

export const STATUS_LABEL: Record<OrderStatus, string> = {
  PLACED: "Placed",
  ACCEPTED: "Accepted",
  PREPARING: "Preparing",
  READY: "Ready",
  SERVED: "Served",
  REJECTED: "Rejected",
  CANCELLED: "Cancelled",
};

/** How far along the progress bar is: the index of the current step, or null when it is not shown. */
export function progressIndex(status: OrderStatus): number | null {
  const i = PROGRESS.indexOf(status);
  return i < 0 ? null : i;
}

/** "1 Paneer tikka · 2 Garlic naan" */
export function itemsSummary(order: OrderView): string {
  return order.items.map((i) => `${i.quantity} ${i.name}`).join(" · ");
}

/**
 * Who placed an order, as the card says it: "you", or the diner's label from the bill. Another diner's rejected
 * or cancelled order is not on the bill, so its placer is unknown (null: no "placed by" line).
 */
export function placedBy(order: OrderView, bill: BillView | undefined): string | null {
  if (order.placedByMe) {
    return "you";
  }
  const line = bill?.lines.find((l) => l.orderId === order.id);
  const diner = line && bill?.diners.find((d) => d.id === line.orderedBy);
  return diner ? diner.label : null;
}

/** "1:39 pm" in the viewer's time zone. */
export function clockTime(iso: string): string {
  return new Date(iso).toLocaleTimeString("en-IN", { hour: "numeric", minute: "2-digit", hour12: true })
    .replace(/\s?([AP])M$/i, (_, p: string) => ` ${p.toLowerCase()}m`);
}

/** Newest first, as the diner's order list shows them. */
export function newestFirst(orders: OrderView[]): OrderView[] {
  return [...orders].sort((a, b) => b.number - a.number);
}
