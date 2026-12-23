import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";
import { Link, useNavigate } from "react-router";
import { BackIcon } from "../../components/icons";
import { newIdempotencyKey } from "../../lib/api";
import {
  addOne, cartSignature, itemCount, itemsLabel, loadCart, MAX_NOTE, orderLines, refusedNames, removeOne, saveCart,
  setNote, totalPaise, type CartLine,
} from "../../lib/cart";
import { ApiError, messageFor } from "../../lib/errors";
import { formatPaise } from "../../lib/money";
import type { OrderView } from "../../lib/types";
import { ConnectionBanner } from "../../components/ConnectionBanner";
import { DinerPage, useDiner } from "./DinerArea";
import { Stepper } from "./DinerMenu";

/**
 * diner/04-review-order.html, and problems/04-not-enough-left.html when the API refuses some dishes. Each order
 * attempt has its own idempotency key, reused if the same cart is sent again (a retry after a lost answer).
 */
export function ReviewOrder() {
  const { tableToken, session, call, handleFatal, keys } = useDiner();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [cart, setCart] = useState<CartLine[]>(() => loadCart(tableToken));
  const [openNotes, setOpenNotes] = useState<Set<string>>(() => new Set(cart.filter((l) => l.note).map((l) => l.itemId)));
  const [error, setError] = useState<string | null>(null);
  const attempt = useRef<{ signature: string; key: string } | null>(null);

  useEffect(() => saveCart(tableToken, cart), [tableToken, cart]);

  const place = useMutation({
    mutationFn: () => {
      const signature = cartSignature(cart);
      if (attempt.current?.signature !== signature) {
        attempt.current = { signature, key: newIdempotencyKey() };
      }
      return call<OrderView>("/api/v1/diner/orders", {
        method: "POST",
        body: { lines: orderLines(cart) },
        headers: { "Idempotency-Key": attempt.current.key },
      });
    },
    onSuccess: () => {
      attempt.current = null;
      setCart([]);
      saveCart(tableToken, []);
      void queryClient.invalidateQueries({ queryKey: keys.table });
      void queryClient.invalidateQueries({ queryKey: keys.bill });
      navigate(`/t/${tableToken}/orders`);
    },
    onError: (e) => {
      if (handleFatal(e)) {
        return;
      }
      if (e instanceof ApiError && (e.code === "INSUFFICIENT_STOCK" || e.code === "ITEMS_UNAVAILABLE")) {
        // The stock or availability changed: a new attempt once the diner changes the cart.
        attempt.current = null;
        const ids = (e.details as { itemIds?: string[] } | null)?.itemIds ?? [];
        const names = refusedNames(cart, ids);
        // The same words for both codes (problems/04): sold out is "not enough left" too.
        setError(`Not enough ${names} is left. Lower the quantity or remove it to place your order.`);
        return;
      }
      setError(messageFor(e));
    },
  });

  const count = itemCount(cart);
  const total = totalPaise(cart);

  return (
    <DinerPage bottom={
      <button type="button" className="d-cta" disabled={count === 0 || place.isPending} onClick={() => {
        setError(null);
        place.mutate();
      }}>Place order · {formatPaise(total)}</button>
    }>
      <div className="d-head">
        <Link to={`/t/${tableToken}/menu`} aria-label="Back to menu" className="d-back"><BackIcon /></Link>
        <span style={{ fontSize: 12, color: "var(--text-2)" }}>{session.tableLabel}</span>
      </div>
      <div style={{ padding: "16px 24px 0" }}>
        <h1 className="d-h1">Your order</h1>
        <p className="d-sub">Goes straight to the kitchen when you place it.</p>
        {error && <div role="alert" className="d-alert" style={{ margin: "16px 0 0" }}>{error}</div>}
      </div>
      <ConnectionBanner />
      <div style={{ padding: "20px 24px 0" }}>
        {cart.length === 0 && (
          <p style={{ margin: "8px 0 0", fontSize: 14, color: "var(--text-2)" }}>
            Nothing here yet. <Link to={`/t/${tableToken}/menu`}>Back to the menu</Link>
          </p>
        )}
        {cart.map((line) => {
          const noteId = `note-${line.itemId}`;
          return (
            <div key={line.itemId} className="d-line">
              <div className="d-line-row">
                <div style={{ flex: 1, minWidth: 0 }}>
                  <h2>{line.name}</h2>
                  <p style={{ margin: "4px 0 0", fontSize: 13, color: "var(--text-2)" }}>{formatPaise(line.pricePaise)} each</p>
                </div>
                <Stepper name={line.name} quantity={line.quantity}
                  onAdd={() => setCart((c) => addOne(c, { id: line.itemId, name: line.name, pricePaise: line.pricePaise }))}
                  onRemove={() => setCart((c) => removeOne(c, line.itemId))} />
                <span className="d-line-total">{formatPaise(line.pricePaise * line.quantity)}</span>
              </div>
              {openNotes.has(line.itemId) ? (
                <>
                  <label htmlFor={noteId} className="d-note-label">Note for the kitchen</label>
                  <input id={noteId} type="text" className="d-note" value={line.note} maxLength={MAX_NOTE}
                    autoFocus={!line.note}
                    onChange={(e) => setCart((c) => setNote(c, line.itemId, e.target.value))} />
                </>
              ) : (
                <button type="button" className="d-note-link"
                  onClick={() => setOpenNotes((s) => new Set(s).add(line.itemId))}>Add a note for the kitchen</button>
              )}
            </div>
          );
        })}
        <div className="d-summary">
          <div style={{ display: "flex", justifyContent: "space-between", fontSize: 14 }}>
            <span style={{ color: "var(--text-2)" }}>{itemsLabel(count)}</span>
            <span style={{ fontWeight: 500 }}>{formatPaise(total)}</span>
          </div>
          <p style={{ margin: "10px 0 0", fontSize: 12, lineHeight: 1.5, color: "var(--text-2)" }}>
            You pay at the counter at the end. Anyone at your table can see this order.
          </p>
        </div>
      </div>
    </DinerPage>
  );
}
