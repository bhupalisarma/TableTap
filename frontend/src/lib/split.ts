import type { BillView, ItemSharers, SplitMode } from "./types";

/** Split rules from the API: equal splits are 2 to 50 ways (UI-SPEC 3, "Bill and split"). */
export const MIN_WAYS = 2;
export const MAX_WAYS = 50;

export interface SplitRequest {
  mode: SplitMode;
  ways?: number;
  sharedBy?: ItemSharers[];
  version: number;
}

/** Choosing a mode: an equal split starts at the current ways, or 2. */
export function chooseMode(bill: BillView, mode: SplitMode): SplitRequest {
  if (mode === "EQUAL") {
    return { mode, ways: clampWays(bill.splitWays ?? MIN_WAYS), version: bill.splitVersion };
  }
  if (mode === "BY_ITEMS") {
    return { mode, sharedBy: currentSharers(bill), version: bill.splitVersion };
  }
  return { mode, version: bill.splitVersion };
}

export function clampWays(ways: number): number {
  return Math.min(MAX_WAYS, Math.max(MIN_WAYS, Math.round(ways)));
}

/** One more or one fewer person in an equal split; null when already at the limit. */
export function changeWays(bill: BillView, delta: number): SplitRequest | null {
  const current = bill.splitWays ?? MIN_WAYS;
  const next = clampWays(current + delta);
  return next === current ? null : { mode: "EQUAL", ways: next, version: bill.splitVersion };
}

/** Who shares each line now: the line's sharers, or whoever ordered it. */
export function currentSharers(bill: BillView): ItemSharers[] {
  return bill.lines.map((l) => ({
    orderItemId: l.orderItemId,
    dinerIds: l.sharedBy.length > 0 ? [...l.sharedBy] : [l.orderedBy],
  }));
}

/**
 * Ticks or unticks a diner on a line (split by items). A line always keeps at least one diner, so unticking the
 * last one does nothing (null).
 */
export function toggleSharer(bill: BillView, orderItemId: number, dinerId: string): SplitRequest | null {
  const sharers = currentSharers(bill);
  const line = sharers.find((s) => s.orderItemId === orderItemId);
  if (!line) {
    return null;
  }
  const has = line.dinerIds.includes(dinerId);
  if (has && line.dinerIds.length === 1) {
    return null;
  }
  // Keep the bill's diner order, so the request is the same whoever taps first.
  const order = bill.diners.map((d) => d.id);
  line.dinerIds = has
    ? line.dinerIds.filter((id) => id !== dinerId)
    : [...line.dinerIds, dinerId].sort((a, b) => order.indexOf(a) - order.indexOf(b));
  return { mode: "BY_ITEMS", sharedBy: sharers, version: bill.splitVersion };
}

/** "₹60 each" for a shared line, only when it divides evenly (the shares carry the exact amounts). */
export function eachPaise(lineTotalPaise: number, sharers: number): number | null {
  if (sharers < 2 || lineTotalPaise % sharers !== 0) {
    return null;
  }
  return lineTotalPaise / sharers;
}

/** A diner's label with "(you)" when it is the viewer. */
export function dinerLabel(label: string, me: boolean): string {
  return me ? `${label} (you)` : label;
}

/** The pushed split (BILL_SPLIT_CHANGED), as the API sends it. */
export interface SplitPush {
  billId: string;
  splitVersion: number;
  splitMode: SplitMode;
  splitWays: number | null;
  totalPaise: number;
  shares: { position: number; label: string; dinerId: string | null; amountPaise: number }[];
  sharedBy: ItemSharers[];
}

/**
 * Applies a pushed split to the bill already shown. The push has no diners, lines or `me` flags: shares are
 * matched to the viewer by diner ID. Returns null when the push is not newer, or is for another bill.
 */
export function applySplitPush(bill: BillView, push: SplitPush): BillView | null {
  if (push.billId !== bill.billId || push.splitVersion <= bill.splitVersion) {
    return null;
  }
  const me = bill.diners.find((d) => d.me)?.id ?? null;
  const sharers = new Map(push.sharedBy.map((s) => [s.orderItemId, s.dinerIds]));
  return {
    ...bill,
    splitVersion: push.splitVersion,
    splitMode: push.splitMode,
    splitWays: push.splitWays,
    totalPaise: push.totalPaise,
    shares: push.shares.map((s) => ({ ...s, me: s.dinerId !== null && s.dinerId === me })),
    lines: bill.lines.map((l) => ({ ...l, sharedBy: sharers.get(l.orderItemId) ?? [] })),
  };
}
