import { describe, expect, it } from "vitest";
import { formatPaise } from "./money";

describe("formatPaise", () => {
  it("shows whole rupees without decimals", () => {
    expect(formatPaise(24_000)).toBe("₹240");
    expect(formatPaise(0)).toBe("₹0");
  });

  it("shows paise only when there are any, always as two digits", () => {
    expect(formatPaise(24_667)).toBe("₹246.67");
    expect(formatPaise(24_605)).toBe("₹246.05");
    expect(formatPaise(24_650)).toBe("₹246.50");
    expect(formatPaise(1)).toBe("₹0.01");
  });

  it("groups thousands the Indian way", () => {
    expect(formatPaise(124_000)).toBe("₹1,240");
    expect(formatPaise(10_000_000)).toBe("₹1,00,000");
    expect(formatPaise(12_345_678)).toBe("₹1,23,456.78");
  });

  it("refuses values that are not whole paise", () => {
    expect(() => formatPaise(1.5)).toThrow();
    expect(() => formatPaise(Number.NaN)).toThrow();
  });
});
