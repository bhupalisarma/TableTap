import { Link } from "react-router";
import { BackIcon, BellIcon, CheckIcon } from "../../components/icons";
import { Quiet } from "../../components/Quiet";
import { messageFor } from "../../lib/errors";
import { formatPaise } from "../../lib/money";
import { clockTime, itemsSummary, newestFirst, placedBy, progressIndex, PROGRESS, STATUS_LABEL } from "../../lib/orders";
import { formatCountdown } from "../../lib/time";
import type { BillView, OrderStatus, OrderView } from "../../lib/types";
import { useCountdown } from "../../lib/useCountdown";
import { ConnectionBanner } from "../../components/ConnectionBanner";
import { DinerPage, useBill, useDiner, useTable } from "./DinerArea";

/**
 * diner/05-order-status.html: every order at the table, live, with "Call waiter". A rejected order shows
 * problems/05-order-rejected.html in its card; the connection-lost banner is problems/06.
 */
export function OrderStatusScreen() {
  const { tableToken, session, waiter, callWaiter } = useDiner();
  const table = useTable();
  const bill = useBill();
  const waitSeconds = useCountdown(waiter.retryAt);
  const coolingDown = waiter.retryAt !== null && waitSeconds > 0;

  const orders = newestFirst(table.data?.orders ?? []);

  return (
    <DinerPage bottom={
      <div className="d-two">
        <Link to={`/t/${tableToken}/menu`} className="d-cta-outline">Order more</Link>
        <Link to={`/t/${tableToken}/bill`} className="d-cta">See bill</Link>
      </div>
    }>
      <div className="d-head">
        <Link to={`/t/${tableToken}/menu`} aria-label="Back to menu" className="d-back"><BackIcon /></Link>
        <button type="button" className="d-call" disabled={waiter.busy || coolingDown} onClick={callWaiter}>
          <BellIcon size={18} />Call waiter
        </button>
      </div>
      <div style={{ padding: "16px 24px 0" }}>
        <p style={{ margin: 0, fontSize: 12, color: "var(--text-2)" }}>{session.tableLabel} · {session.restaurantName}</p>
        <h1 className="d-h1" style={{ marginTop: 4 }}>Your table's orders</h1>
      </div>
      <ConnectionBanner />
      {waiter.status === "coming" && (
        <div role="status" className="d-banner"><CheckIcon />A waiter is coming to your table.</div>
      )}
      {waiter.status === "called" && (
        // Not drawn: the call is sent and no waiter has answered yet.
        <div role="status" className="d-banner"><BellIcon size={18} />A waiter has been called.</div>
      )}
      {coolingDown && (
        <div role="status" className="d-banner">You can call a waiter again in {formatCountdown(waitSeconds)}.</div>
      )}
      {waiter.error && <p role="alert" className="d-alert" style={{ margin: "18px 24px 0" }}>{waiter.error}</p>}
      {table.isPending ? <Quiet /> : table.isError ? (
        <p role="alert" className="d-alert" style={{ margin: "18px 24px 0" }}>{messageFor(table.error)}</p>
      ) : orders.length === 0 ? (
        <p style={{ margin: "24px 24px 0", fontSize: 14, color: "var(--text-2)" }}>No orders yet.</p>
      ) : (
        orders.map((order) => <OrderCard key={order.id} order={order} bill={bill.data} />)
      )}
    </DinerPage>
  );
}

function badgeClass(status: OrderStatus): string {
  if (status === "SERVED") {
    return "d-status d-status-served";
  }
  if (status === "REJECTED" || status === "CANCELLED") {
    return "d-status d-status-off";
  }
  return "d-status d-status-active";
}

function OrderCard({ order, bill }: { order: OrderView; bill: BillView | undefined }) {
  const step = progressIndex(order.status);
  const by = placedBy(order, bill);
  return (
    <section className="d-order" aria-label={`Order ${order.number}`}>
      <div className="d-order-head">
        <h2>Order {order.number}</h2>
        <span className={badgeClass(order.status)}>{STATUS_LABEL[order.status]}</span>
      </div>
      <p style={{ margin: "6px 0 0", fontSize: 13, color: "var(--text-2)" }}>{itemsSummary(order)}</p>
      {step !== null && (
        <ol className="d-progress" aria-label="Progress">
          {PROGRESS.map((s, i) => (
            <li key={s} className={i <= step ? "done" : undefined} aria-current={i === step ? "step" : undefined}>
              <span />{STATUS_LABEL[s]}
            </li>
          ))}
        </ol>
      )}
      {order.status === "REJECTED" && (
        <p role="alert" className="d-alert" style={{ margin: "14px 0 0" }}>
          The kitchen couldn't take this order, so it won't be on your bill. Ask your waiter, or order something else.
        </p>
      )}
      <div className="d-order-foot">
        <span style={{ fontSize: 12, color: "var(--text-2)" }}>
          {by ? `Placed by ${by} · ${clockTime(order.placedAt)}` : clockTime(order.placedAt)}
        </span>
        <span style={{ fontSize: 14, fontWeight: 500 }}>{formatPaise(order.totalPaise)}</span>
      </div>
    </section>
  );
}
