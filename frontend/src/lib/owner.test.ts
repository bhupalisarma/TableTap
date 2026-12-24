import { describe, expect, it } from "vitest";
import { dishSaveBody, importDoneLine, itemsList, parseRupees, parseStock, rowsText, rupeesText, todayRange } from "./owner";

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

describe("dishSaveBody", () => {
  const details = { categoryId: "c1", name: "Paneer tikka", description: null, pricePaise: 24000 };
  const saved = { position: 2, veg: true, stock: 18 };

  it("sends details, position and the switch, and leaves an unchanged stock alone", () => {
    expect(dishSaveBody(saved, details, true, false, 18)).toEqual({ ...details, position: 2, available: false, veg: true });
  });

  it("sends a changed stock, and null to stop tracking it", () => {
    expect(dishSaveBody(saved, details, true, true, 6)).toMatchObject({ updateStock: true, stock: 6 });
    expect(dishSaveBody(saved, details, true, true, null)).toMatchObject({ updateStock: true, stock: null });
    expect(dishSaveBody({ ...saved, stock: null }, details, true, true, null)).not.toHaveProperty("updateStock");
  });

  it("clears a stated type with clearVeg and never sends veg with it", () => {
    const cleared = dishSaveBody(saved, details, null, true, 18);
    expect(cleared).toMatchObject({ clearVeg: true });
    expect(cleared).not.toHaveProperty("veg");
    expect(dishSaveBody({ ...saved, veg: null }, details, null, true, 18)).not.toHaveProperty("clearVeg");
    expect(dishSaveBody(saved, details, false, true, 18)).toMatchObject({ veg: false });
  });
});
