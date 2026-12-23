import { useEffect, useMemo, useState } from "react";
import { Link, useNavigate } from "react-router";
import { ArrowIcon, BellIcon, ReceiptIcon, VegMark } from "../../components/icons";
import { Quiet } from "../../components/Quiet";
import { addOne, itemCount, itemsLabel, loadCart, MAX_QUANTITY, removeOne, saveCart, totalPaise, type CartLine } from "../../lib/cart";
import { messageFor } from "../../lib/errors";
import { formatPaise } from "../../lib/money";
import type { MenuCategory, MenuItem } from "../../lib/types";
import { DinerPage, useDiner, useMenu } from "./DinerArea";
import { ConnectionBanner } from "../../components/ConnectionBanner";
import { usePrefersDark } from "./usePrefersDark";

/** diner/03-menu.html and 03b-menu-dark.html: the menu, with the cart's quantities and a "View order" bar. */
export function DinerMenu() {
  const { tableToken, session, callWaiter, waiter } = useDiner();
  const navigate = useNavigate();
  const menu = useMenu();
  const dark = usePrefersDark();
  const [cart, setCart] = useState<CartLine[]>(() => loadCart(tableToken));
  const [active, setActive] = useState<string | null>(null);

  useEffect(() => saveCart(tableToken, cart), [tableToken, cart]);

  const sections = useMemo(() => (menu.data?.categories ?? []).filter((c) => c.items.length > 0), [menu.data]);

  // The section tab follows the scroll position.
  useEffect(() => {
    const onScroll = () => {
      let current = sections[0]?.id ?? null;
      for (const s of sections) {
        const el = document.getElementById(`section-${s.id}`);
        if (el && el.getBoundingClientRect().top <= 60) {
          current = s.id;
        }
      }
      setActive(current);
    };
    onScroll();
    window.addEventListener("scroll", onScroll, { passive: true });
    return () => window.removeEventListener("scroll", onScroll);
  }, [sections]);

  const count = itemCount(cart);

  return (
    <DinerPage dark={dark} bottom={count > 0 && (
      <Link to={`/t/${tableToken}/order`} className="d-cta d-cta-split">
        <span>{itemsLabel(count)} · {formatPaise(totalPaise(cart))}</span>
        <span style={{ display: "flex", alignItems: "center", gap: 8, fontWeight: 500 }}>View order <ArrowIcon /></span>
      </Link>
    )}>
      <div className="d-head">
        <span className="d-table-pill">{session.tableLabel}</span>
        <div style={{ display: "flex", gap: 8 }}>
          <button type="button" className="d-round" aria-label="Call waiter"
            disabled={waiter.busy || (waiter.retryAt !== null && waiter.retryAt > Date.now())}
            onClick={() => { callWaiter(); navigate(`/t/${tableToken}/orders`); }}><BellIcon /></button>
          <Link to={`/t/${tableToken}/bill`} className="d-round" aria-label="View bill"><ReceiptIcon /></Link>
        </div>
      </div>
      <div style={{ textAlign: "center", padding: "22px 32px 0" }}>
        <p className="d-kicker">WELCOME TO</p>
        <h1 className="display" style={{ margin: "6px 0 0", fontSize: 44, lineHeight: 1, letterSpacing: "-0.01em" }}>
          {menu.data?.restaurantName ?? session.restaurantName}
        </h1>
        <p style={{ margin: "10px 0 0", fontSize: 13, lineHeight: 1.5, color: "var(--text-2)" }}>
          Order from your table. We bring it to you.
        </p>
        <div className="d-ornament" aria-hidden="true"><span /><span /><span /></div>
      </div>
      <ConnectionBanner />
      {menu.isPending ? <Quiet /> : menu.isError ? (
        <p role="alert" className="d-alert" style={{ margin: "22px 24px 0" }}>{messageFor(menu.error)}</p>
      ) : sections.length === 0 ? (
        <p style={{ margin: "32px 24px 0", fontSize: 14, color: "var(--text-2)", textAlign: "center" }}>
          The menu is empty for now. Ask a staff member.
        </p>
      ) : (
        <>
          <nav aria-label="Menu sections" className="d-sections">
            {sections.map((s) => (
              <a key={s.id} href={`#section-${s.id}`} aria-current={active === s.id ? "true" : undefined}
                onClick={(e) => {
                  e.preventDefault();
                  document.getElementById(`section-${s.id}`)?.scrollIntoView({ behavior: "smooth" });
                  setActive(s.id);
                }}>{s.name}</a>
            ))}
          </nav>
          {sections.map((s) => (
            <Section key={s.id} category={s} cart={cart}
              onAdd={(item) => setCart((c) => addOne(c, item))}
              onRemove={(item) => setCart((c) => removeOne(c, item.id))} />
          ))}
        </>
      )}
    </DinerPage>
  );
}

function Section(props: {
  category: MenuCategory;
  cart: CartLine[];
  onAdd: (item: MenuItem) => void;
  onRemove: (item: MenuItem) => void;
}) {
  const { category, cart } = props;
  const n = category.items.length;
  return (
    <section id={`section-${category.id}`} className="d-section" aria-labelledby={`h-${category.id}`}>
      <div className="d-section-head">
        <h2 id={`h-${category.id}`}>{category.name}</h2>
        <span>{n} {n === 1 ? "dish" : "dishes"}</span>
      </div>
      {category.items.map((item) => {
        const quantity = cart.find((l) => l.itemId === item.id)?.quantity ?? 0;
        return (
          <div key={item.id} className={`d-dish${item.available ? "" : " sold-out"}`}>
            <div style={{ flex: 1, minWidth: 0 }}>
              <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
                {item.veg !== null && <VegMark veg={item.veg} />}
                <h3>{item.name}</h3>
              </div>
              {item.description && <p className="d-dish-desc">{item.description}</p>}
              <p className="d-dish-price">{formatPaise(item.pricePaise)}</p>
            </div>
            {!item.available ? (
              <span className="d-sold-out-tag">Sold out</span>
            ) : quantity > 0 ? (
              <Stepper name={item.name} quantity={quantity} onAdd={() => props.onAdd(item)}
                onRemove={() => props.onRemove(item)} style={{ alignSelf: "flex-end" }} />
            ) : (
              <button type="button" className="d-add" aria-label={`Add ${item.name}`} onClick={() => props.onAdd(item)}>Add</button>
            )}
          </div>
        );
      })}
    </section>
  );
}

export function Stepper(props: {
  name: string;
  quantity: number;
  onAdd: () => void;
  onRemove: () => void;
  style?: React.CSSProperties;
}) {
  const lower = props.name.toLowerCase();
  return (
    <div className="stepper" style={props.style}>
      <button type="button" aria-label={`Remove one ${lower}`} onClick={props.onRemove}>−</button>
      <span aria-live="polite">{props.quantity}</span>
      <button type="button" aria-label={`Add one ${lower}`} disabled={props.quantity >= MAX_QUANTITY}
        onClick={props.onAdd}>+</button>
    </div>
  );
}
