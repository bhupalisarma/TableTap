import { describe, expect, it } from "vitest";
import { applySplitPush, changeWays, chooseMode, currentSharers, dinerLabel, eachPaise, MAX_WAYS, toggleSharer } from "./split";
import type { BillView } from "./types";

function bill(extra: Partial<BillView> = {}): BillView {
  return {
    billId: "b", sessionId: "s", tableId: "t", tableLabel: "T4", status: "OPEN", requested: false, requestedAt: null,
    paidAt: null, totalPaise: 52000, ordersInProgress: 0, splitMode: "NONE", splitWays: null, splitVersion: 4,
    diners: [{ id: "d1", label: "Diner 1", me: true }, { id: "d2", label: "Diner 2", me: false }, { id: "d3", label: "Diner 3", me: false }],
    lines: [
      { orderItemId: 1, orderId: "o1", name: "Paneer tikka", quantity: 1, unitPricePaise: 24000, lineTotalPaise: 24000, orderedBy: "d1", sharedBy: [] },
      { orderItemId: 2, orderId: "o2", name: "Chicken 65", quantity: 1, unitPricePaise: 28000, lineTotalPaise: 28000, orderedBy: "d2", sharedBy: [] },
    ],
    shares: [{ position: 1, label: "Whole table", dinerId: null, amountPaise: 52000, me: false }],
    ...extra,
  };
}

describe("split state", () => {
  it("starts an equal split at two ways, sending the version last seen", () => {
    expect(chooseMode(bill(), "EQUAL")).toEqual({ mode: "EQUAL", ways: 2, version: 4 });
    expect(chooseMode(bill(), "NONE")).toEqual({ mode: "NONE", version: 4 });
  });

  it("changes ways within 2 to 50", () => {
    const equal = bill({ splitMode: "EQUAL", splitWays: 2 });
    expect(changeWays(equal, -1)).toBeNull();
    expect(changeWays(equal, 1)).toEqual({ mode: "EQUAL", ways: 3, version: 4 });
    expect(changeWays(bill({ splitMode: "EQUAL", splitWays: MAX_WAYS }), 1)).toBeNull();
  });

  it("starts each line with whoever ordered it", () => {
    expect(currentSharers(bill())).toEqual([{ orderItemId: 1, dinerIds: ["d1"] }, { orderItemId: 2, dinerIds: ["d2"] }]);
    expect(chooseMode(bill(), "BY_ITEMS").sharedBy).toEqual(currentSharers(bill()));
  });

  it("ticks and unticks diners on a line, keeping at least one", () => {
    const b = bill({ splitMode: "BY_ITEMS" });
    const added = toggleSharer(b, 2, "d3");
    expect(added?.sharedBy).toEqual([{ orderItemId: 1, dinerIds: ["d1"] }, { orderItemId: 2, dinerIds: ["d2", "d3"] }]);
    expect(toggleSharer(b, 2, "d2")).toBeNull();
    const shared = bill({ splitMode: "BY_ITEMS", lines: b.lines.map((l) => (l.orderItemId === 2 ? { ...l, sharedBy: ["d3", "d2"] } : l)) });
    expect(toggleSharer(shared, 2, "d3")?.sharedBy?.[1]).toEqual({ orderItemId: 2, dinerIds: ["d2"] });
  });

  it("keeps the bill's diner order when ticking", () => {
    const b = bill({ lines: bill().lines.map((l) => (l.orderItemId === 2 ? { ...l, orderedBy: "d3" } : l)) });
    expect(toggleSharer(b, 2, "d1")?.sharedBy?.[1].dinerIds).toEqual(["d1", "d3"]);
  });

  it("shows a per-person amount only when it divides evenly", () => {
    expect(eachPaise(12000, 2)).toBe(6000);
    expect(eachPaise(10000, 3)).toBeNull();
    expect(eachPaise(10000, 1)).toBeNull();
  });

  it("labels the viewer", () => {
    expect(dinerLabel("Diner 1", true)).toBe("Diner 1 (you)");
    expect(dinerLabel("Diner 2", false)).toBe("Diner 2");
  });

  it("applies a newer pushed split, matching shares to the viewer by diner ID", () => {
    const pushed = applySplitPush(bill(), {
      billId: "b", splitVersion: 5, splitMode: "BY_ITEMS", splitWays: null, totalPaise: 52000,
      shares: [{ position: 1, label: "Diner 1", dinerId: "d1", amountPaise: 24000 },
        { position: 2, label: "Diner 2", dinerId: "d2", amountPaise: 28000 }],
      sharedBy: [{ orderItemId: 2, dinerIds: ["d2", "d3"] }],
    });
    expect(pushed?.splitVersion).toBe(5);
    expect(pushed?.shares.map((s) => s.me)).toEqual([true, false]);
    expect(pushed?.lines[1].sharedBy).toEqual(["d2", "d3"]);
    expect(pushed?.lines[0].sharedBy).toEqual([]);
  });

  it("ignores an older or same-version push, and one for another bill", () => {
    const base = { splitMode: "NONE" as const, splitWays: null, totalPaise: 1, shares: [], sharedBy: [] };
    expect(applySplitPush(bill(), { ...base, billId: "b", splitVersion: 4 })).toBeNull();
    expect(applySplitPush(bill(), { ...base, billId: "other", splitVersion: 9 })).toBeNull();
  });
});
