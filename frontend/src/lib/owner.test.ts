import { describe, expect, it } from "vitest";
import { importDoneLine, itemsList, parseRupees, parseStock, rowsText, rupeesText, todayRange } from "./owner";

describe("owner helpers", () => {
  it("computes today in the browser's time zone", () => {
    const { from, to } = todayRange(new Date(2026, 11, 23, 13, 40));
    expect(new Date(from).getHours()).toBe(0);
    expect(new Date(from).getDate()).toBe(23);
    expect(Date.parse(to) - Date.parse(from)).toBe(24 * 3600 * 1000);
  });

  it("lists items", () => {
    expect(itemsList({ items: [{ quantity: 1, name: "Paneer tikka" }, { quantity: 2, name: "Garlic naan" }] as never }))
      .toBe("1 × Paneer tikka, 2 × Garlic naan");
  });

  it("reads prices in rupees as paise", () => {
    expect(parseRupees("240")).toBe(24000);
    expect(parseRupees("246.5")).toBe(24650);
    expect(parseRupees("₹1,200.75")).toBe(120075);
    expect(parseRupees("0")).toBeNull();
    expect(parseRupees("12.345")).toBeNull();
    expect(parseRupees("abc")).toBeNull();
    expect(rupeesText(24000)).toBe("240");
    expect(rupeesText(24650)).toBe("246.50");
  });

  it("reads stock: empty is not tracked", () => {
    expect(parseStock("")).toBeNull();
    expect(parseStock(" 18 ")).toBe(18);
    expect(parseStock("-1")).toBeUndefined();
    expect(parseStock("2.5")).toBeUndefined();
  });

  it("names the rows to fix", () => {
    expect(rowsText([4])).toBe("row 4");
    expect(rowsText([6, 4])).toBe("rows 4 and 6");
    expect(rowsText([4, 6, 9, 6])).toBe("rows 4, 6 and 9");
  });

  it("summarises an import", () => {
    expect(importDoneLine({ dishes: 5, sectionsToCreate: ["Desserts"], dishesToCreate: 4, dishesToUpdate: 1, dishesUnchanged: 0 }))
      .toBe("1 section created · 4 dishes added · 1 dish updated");
  });
});
