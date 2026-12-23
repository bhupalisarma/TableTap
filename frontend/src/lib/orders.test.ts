import { describe, expect, it } from "vitest";
import { billCounts } from "./bill";
import { clockTime, itemsSummary, newestFirst, placedBy, progressIndex } from "./orders";
import type { BillView, OrderView } from "./types";

const order = (extra: Partial<OrderView>): OrderView => ({
  id: "o1", number: 12, sessionId: "s", status: "PLACED", totalPaise: 34000, placedAt: "2026-12-23T08:09:00Z",
  updatedAt: "2026-12-23T08:09:00Z", placedByMe: true, history: null,
  items: [{ itemId: "p", name: "Paneer tikka", unitPricePaise: 24000, quantity: 1, note: null, lineTotalPaise: 24000 },
    { itemId: "n", name: "Garlic naan", unitPricePaise: 5000, quantity: 2, note: null, lineTotalPaise: 10000 }],
  ...extra,
});

describe("orders", () => {
  it("summarises items", () => {
    expect(itemsSummary(order({}))).toBe("1 Paneer tikka · 2 Garlic naan");
  });

  it("shows progress for the four kitchen steps only", () => {
    expect(progressIndex("PLACED")).toBe(0);
    expect(progressIndex("READY")).toBe(3);
    expect(progressIndex("SERVED")).toBeNull();
    expect(progressIndex("REJECTED")).toBeNull();
  });

  it("names who placed an order from the bill, or nobody when it is not on the bill", () => {
    const bill = {
      diners: [{ id: "d2", label: "Diner 2", me: false }],
      lines: [{ orderId: "o2", orderedBy: "d2" }],
    } as unknown as BillView;
    expect(placedBy(order({}), bill)).toBe("you");
    expect(placedBy(order({ id: "o2", placedByMe: false }), bill)).toBe("Diner 2");
    // Another diner's rejected order is not on the bill (UI-SPEC: no "placed by" line).
    expect(placedBy(order({ id: "o3", placedByMe: false, status: "REJECTED" }), bill)).toBeNull();
  });

  it("lists the newest order first", () => {
    expect(newestFirst([order({ number: 7 }), order({ number: 12 })]).map((o) => o.number)).toEqual([12, 7]);
  });

  it("formats the time as the screens do", () => {
    expect(clockTime("2026-12-23T08:09:00Z").replace(/\u202f/g, " ")).toMatch(/^\d{1,2}:\d{2} [ap]m$/);
  });

  it("counts orders and items on the bill", () => {
    expect(billCounts({ lines: [{ orderId: "a", quantity: 1 }, { orderId: "a", quantity: 2 }, { orderId: "b", quantity: 3 }] } as unknown as BillView))
      .toBe("2 orders · 6 items");
    expect(billCounts({ lines: [{ orderId: "a", quantity: 1 }] } as unknown as BillView)).toBe("1 order · 1 item");
  });
});
