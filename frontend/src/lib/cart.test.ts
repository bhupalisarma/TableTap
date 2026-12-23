import { describe, expect, it } from "vitest";
import { addOne, cartSignature, itemCount, itemsLabel, MAX_QUANTITY, orderLines, refusedNames, removeOne, setNote, totalPaise } from "./cart";

const paneer = { id: "p", name: "Paneer tikka", pricePaise: 24000 };
const naan = { id: "n", name: "Garlic naan", pricePaise: 5000 };

describe("cart", () => {
  it("adds, counts and totals lines", () => {
    const cart = addOne(addOne(addOne([], paneer), naan), naan);
    expect(itemCount(cart)).toBe(3);
    expect(totalPaise(cart)).toBe(34000);
    expect(itemsLabel(itemCount(cart))).toBe("3 items");
    expect(itemsLabel(1)).toBe("1 item");
  });

  it("removes the line when its quantity reaches zero", () => {
    const cart = removeOne(addOne([], paneer), "p");
    expect(cart).toEqual([]);
  });

  it("stops at the API's quantity limit", () => {
    let cart = addOne([], paneer);
    for (let i = 0; i < MAX_QUANTITY + 5; i++) cart = addOne(cart, paneer);
    expect(cart[0].quantity).toBe(MAX_QUANTITY);
  });

  it("sends notes per line, leaving blank notes out", () => {
    const cart = setNote(addOne(addOne([], paneer), naan), "p", "  Less spicy ");
    expect(orderLines(cart)).toEqual([{ itemId: "p", quantity: 1, note: "Less spicy" }, { itemId: "n", quantity: 1 }]);
  });

  it("gives the same signature to the same cart, so a retry reuses its idempotency key", () => {
    const a = addOne([], paneer);
    expect(cartSignature(a)).toBe(cartSignature(addOne([], paneer)));
    expect(cartSignature(a)).not.toBe(cartSignature(addOne(a, paneer)));
  });

  it("names the refused dishes", () => {
    const cart = addOne(addOne([], paneer), naan);
    expect(refusedNames(cart, ["n"])).toBe("Garlic naan");
    expect(refusedNames(cart, ["p", "n"])).toBe("Paneer tikka and Garlic naan");
    expect(refusedNames(cart, ["x"])).toBe("one of these dishes");
  });
});
