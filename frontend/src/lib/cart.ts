/** The diner's cart for one table, before the order is placed. Kept in sessionStorage across screens. */
export interface CartLine {
  itemId: string;
  name: string;
  pricePaise: number;
  quantity: number;
  note: string;
}

export const MAX_QUANTITY = 20; // the API's limit per line
export const MAX_NOTE = 200;

export function addOne(cart: CartLine[], item: { id: string; name: string; pricePaise: number }): CartLine[] {
  const line = cart.find((l) => l.itemId === item.id);
  if (!line) {
    return [...cart, { itemId: item.id, name: item.name, pricePaise: item.pricePaise, quantity: 1, note: "" }];
  }
  return cart.map((l) => (l.itemId === item.id ? { ...l, quantity: Math.min(MAX_QUANTITY, l.quantity + 1) } : l));
}

/** One fewer; the line goes when it reaches zero. */
export function removeOne(cart: CartLine[], itemId: string): CartLine[] {
  return cart
    .map((l) => (l.itemId === itemId ? { ...l, quantity: l.quantity - 1 } : l))
    .filter((l) => l.quantity > 0);
}

export function setNote(cart: CartLine[], itemId: string, note: string): CartLine[] {
  return cart.map((l) => (l.itemId === itemId ? { ...l, note: note.slice(0, MAX_NOTE) } : l));
}

export function itemCount(cart: CartLine[]): number {
  return cart.reduce((n, l) => n + l.quantity, 0);
}

export function totalPaise(cart: CartLine[]): number {
  return cart.reduce((sum, l) => sum + l.pricePaise * l.quantity, 0);
}

/** The order request's lines; a blank note is left out. */
export function orderLines(cart: CartLine[]): { itemId: string; quantity: number; note?: string }[] {
  return cart.map((l) => (l.note.trim() ? { itemId: l.itemId, quantity: l.quantity, note: l.note.trim() }
    : { itemId: l.itemId, quantity: l.quantity }));
}

/**
 * What one order attempt sends. A retry of the same attempt (same cart) reuses its idempotency key; any change
 * to the cart is a new attempt with a new key.
 */
export function cartSignature(cart: CartLine[]): string {
  return JSON.stringify(orderLines(cart));
}

/** "1 item" or "3 items". */
export function itemsLabel(count: number): string {
  return `${count} ${count === 1 ? "item" : "items"}`;
}

/** The names of refused items for the "not enough left" message, e.g. "Garlic naan and Masala chai". */
export function refusedNames(cart: CartLine[], itemIds: string[]): string {
  const names = itemIds.map((id) => cart.find((l) => l.itemId === id)?.name).filter((n): n is string => !!n);
  if (names.length <= 1) {
    return names[0] ?? "one of these dishes";
  }
  return `${names.slice(0, -1).join(", ")} and ${names[names.length - 1]}`;
}

const key = (tableToken: string) => `tabletap.cart.${tableToken}`;

export function loadCart(tableToken: string): CartLine[] {
  try {
    const raw = sessionStorage.getItem(key(tableToken));
    return raw ? (JSON.parse(raw) as CartLine[]) : [];
  } catch {
    return [];
  }
}

export function saveCart(tableToken: string, cart: CartLine[]) {
  try {
    if (cart.length === 0) {
      sessionStorage.removeItem(key(tableToken));
    } else {
      sessionStorage.setItem(key(tableToken), JSON.stringify(cart));
    }
  } catch {
    // Storage full or blocked: the cart lives in memory only.
  }
}
