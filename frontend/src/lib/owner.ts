import type { ImportSummary, OrderView } from "./types";

/** Today in the browser's time zone, as the API's range: from midnight (inclusive) to the next midnight (exclusive). */
export function todayRange(now: Date = new Date()): { from: string; to: string } {
  const start = new Date(now.getFullYear(), now.getMonth(), now.getDate());
  const end = new Date(now.getFullYear(), now.getMonth(), now.getDate() + 1);
  return { from: start.toISOString(), to: end.toISOString() };
}

/** "1 × Paneer tikka, 2 × Garlic naan" (owner orders table). */
export function itemsList(order: Pick<OrderView, "items">): string {
  return order.items.map((i) => `${i.quantity} × ${i.name}`).join(", ");
}

/**
 * Reads a price typed in rupees ("240", "246.5", "1,200") as paise. Null when it isn't a price: empty, not a number,
 * more than two decimals, or not above zero.
 */
export function parseRupees(text: string): number | null {
  const clean = text.trim().replace(/,/g, "").replace(/^₹\s*/, "");
  if (!/^\d+(\.\d{1,2})?$/.test(clean)) {
    return null;
  }
  const [whole, fraction = ""] = clean.split(".");
  const paise = Number(whole) * 100 + Number(fraction.padEnd(2, "0"));
  return paise > 0 && Number.isSafeInteger(paise) ? paise : null;
}

/** Paise as the price field shows it: "240" or "246.50". */
export function rupeesText(paise: number): string {
  return paise % 100 === 0 ? String(paise / 100) : (paise / 100).toFixed(2);
}

/** Reads a stock field: empty means not tracked (null); otherwise a whole number from 0. Undefined when invalid. */
export function parseStock(text: string): number | null | undefined {
  const clean = text.trim();
  if (clean === "") {
    return null;
  }
  return /^\d+$/.test(clean) ? Number(clean) : undefined;
}

/** "row 4", "rows 4 and 6", "rows 4, 6 and 9" */
export function rowsText(rows: number[]): string {
  const sorted = [...new Set(rows)].sort((a, b) => a - b);
  if (sorted.length === 1) {
    return `row ${sorted[0]}`;
  }
  return `rows ${sorted.slice(0, -1).join(", ")} and ${sorted[sorted.length - 1]}`;
}

const plural = (n: number, one: string, many: string) => `${n} ${n === 1 ? one : many}`;

/** "1 section created · 4 dishes added · 1 dish updated" (import done). Parts that are zero are left out. */
export function importDoneLine(summary: ImportSummary): string {
  const parts = [
    summary.sectionsToCreate.length > 0 ? `${plural(summary.sectionsToCreate.length, "section", "sections")} created` : null,
    summary.dishesToCreate > 0 ? `${plural(summary.dishesToCreate, "dish", "dishes")} added` : null,
    summary.dishesToUpdate > 0 ? `${plural(summary.dishesToUpdate, "dish", "dishes")} updated` : null,
    summary.dishesUnchanged > 0 ? `${plural(summary.dishesUnchanged, "dish", "dishes")} unchanged` : null,
  ].filter(Boolean);
  return parts.length > 0 ? parts.join(" · ") : "Nothing to change";
}

export { plural };

/** The dish's stored state that a save compares against. */
export interface SavedDish {
  position: number;
  veg: boolean | null;
  stock: number | null;
}

/**
 * The body of PUT /api/v1/menu/items/{id}/full (DR-044): the whole form in one request.
 * - "Not stated" on a typed dish sends clearVeg (DR-039); veg and clearVeg are never sent together.
 * - The stock is sent (updateStock) only when the owner changed it, so portions reserved while the form was open
 *   are kept; an emptied field stops tracking it (stock null).
 */
export function dishSaveBody(saved: SavedDish,
  details: { categoryId: string; name: string; description: string | null; pricePaise: number },
  veg: boolean | null, available: boolean, stock: number | null): Record<string, unknown> {
  const body: Record<string, unknown> = { ...details, position: saved.position, available };
  if (veg !== null) {
    body.veg = veg;
  } else if (saved.veg !== null) {
    body.clearVeg = true;
  }
  if (stock !== saved.stock) {
    body.updateStock = true;
    body.stock = stock;
  }
  return body;
}
