import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { Link } from "react-router";
import { BackIcon } from "../../components/icons";
import { Quiet } from "../../components/Quiet";
import { ApiError, messageFor } from "../../lib/errors";
import { formatPaise } from "../../lib/money";
import {
  changeWays, chooseMode, currentSharers, dinerLabel, eachPaise, MAX_WAYS, MIN_WAYS, toggleSharer,
  type SplitRequest,
} from "../../lib/split";
import { billCounts } from "../../lib/bill";
import type { BillView, SplitMode } from "../../lib/types";
import { ConnectionBanner } from "../../components/ConnectionBanner";
import { DinerPage, useBill, useDiner } from "./DinerArea";

const MODES: { mode: SplitMode; label: string }[] = [
  { mode: "NONE", label: "Whole table" },
  { mode: "EQUAL", label: "Equally" },
  { mode: "BY_ITEMS", label: "By items" },
];

/**
 * diner/06-bill-and-split.html (whole table, equal split) and 07-split-by-items.html. Everyone at the table
 * shares one split: changes send the version last seen, and other diners' changes arrive live.
 */
export function BillScreen() {
  const { tableToken, session, call, handleFatal, keys } = useDiner();
  const queryClient = useQueryClient();
  const bill = useBill();
  const [error, setError] = useState<string | null>(null);

  const onError = (e: unknown) => {
    if (handleFatal(e)) {
      return;
    }
    if (e instanceof ApiError && e.code === "SPLIT_CHANGED") {
      // Someone else changed it first: show theirs (the bill is fetched again with the new split).
      void queryClient.invalidateQueries({ queryKey: keys.bill });
    }
    setError(messageFor(e));
  };
  const onSuccess = (updated: BillView) => {
    setError(null);
    queryClient.setQueryData(keys.bill, updated);
  };

  const split = useMutation({
    mutationFn: (request: SplitRequest) => call<BillView>("/api/v1/diner/bill/split", { method: "PUT", body: request }),
    onSuccess,
    onError,
  });
  const request = useMutation({
    mutationFn: () => call<BillView>("/api/v1/diner/bill/request", { method: "POST" }),
    onSuccess,
    onError,
  });

  const send = (r: SplitRequest | null) => {
    if (r && !split.isPending) {
      split.mutate(r);
    }
  };

  const data = bill.data;
  const byItems = data?.splitMode === "BY_ITEMS";
  const empty = !!data && data.lines.length === 0;
  const counts = data ? billCounts(data) : null;

  const askButton = data && (
    <button type="button" className="d-cta" disabled={empty || data.requested || data.status === "PAID" || request.isPending}
      onClick={() => request.mutate()}>
      {data.requested ? "The waiter has been asked" : "Ask waiter for the bill"}
    </button>
  );

  return (
    <DinerPage bottom={data && (byItems ? (
      <>
        <div style={{ display: "grid", gridTemplateColumns: `repeat(${Math.min(3, Math.max(1, data.shares.length))}, minmax(0, 1fr))`,
          gap: 8, marginBottom: 12, textAlign: "center" }}>
          {data.shares.map((s) => (
            <div key={s.position}>
              <p style={{ margin: 0, fontSize: 12, color: "#6F5F54" }}>{dinerLabel(s.label, s.me)}</p>
              <p style={{ margin: "2px 0 0", fontSize: 16, fontWeight: 500 }}>{formatPaise(s.amountPaise)}</p>
            </div>
          ))}
        </div>
        {askButton}
      </>
    ) : (
      <>
        <p className="d-foot-note">Pay at the counter. Your waiter marks the bill paid.</p>
        {askButton}
      </>
    ))}>
      <div className="d-head">
        <Link to={`/t/${tableToken}/orders`} aria-label="Back to orders" className="d-back"><BackIcon /></Link>
        <span style={{ fontSize: 12, color: "#6F5F54" }}>
          {session.tableLabel} · {data?.status === "PAID" ? "Bill paid" : "Bill open"}
        </span>
      </div>
      <ConnectionBanner />
      {bill.isPending ? <Quiet /> : bill.isError || !data ? (
        <p role="alert" className="d-alert" style={{ margin: "18px 24px 0" }}>{messageFor(bill.error)}</p>
      ) : (
        <>
          <div style={{ padding: byItems ? "4px 24px 0" : "16px 24px 0", textAlign: "center" }}>
            <p className="d-kicker">TABLE TOTAL</p>
            <p className="display" style={{ margin: byItems ? "4px 0 0" : "6px 0 0", fontSize: byItems ? 44 : 56, lineHeight: 1 }}>
              {formatPaise(data.totalPaise)}
            </p>
            {!byItems && counts && (
              <p style={{ margin: "8px 0 0", fontSize: 13, color: "#6F5F54" }}>{counts}</p>
            )}
          </div>
          {error && <p role="alert" className="d-alert" style={{ margin: "16px 24px 0" }}>{error}</p>}
          {empty ? (
            <p style={{ margin: "24px 24px 0", fontSize: 14, color: "#6F5F54", textAlign: "center" }}>
              Nothing to pay for yet.
            </p>
          ) : (
            <>
              <div role="radiogroup" aria-label="How to split" className="d-modes" style={byItems ? { marginTop: 16 } : undefined}>
                {MODES.map((m) => (
                  <button key={m.mode} type="button" role="radio" aria-checked={data.splitMode === m.mode}
                    disabled={data.status === "PAID"}
                    onClick={() => data.splitMode !== m.mode && send(chooseMode(data, m.mode))}>{m.label}</button>
                ))}
              </div>
              {byItems ? <ByItems bill={data} onChange={send} /> : <Shares bill={data} onChange={send} />}
            </>
          )}
        </>
      )}
    </DinerPage>
  );
}

function Shares({ bill, onChange }: { bill: BillView; onChange: (r: SplitRequest | null) => void }) {
  const ways = bill.splitWays ?? MIN_WAYS;
  return (
    <>
      {bill.splitMode === "EQUAL" && (
        <div style={{ margin: "20px 24px 0", display: "flex", alignItems: "center", justifyContent: "space-between" }}>
          <span style={{ fontSize: 14 }}>Split between</span>
          <div className="stepper">
            <button type="button" aria-label="One fewer person" disabled={ways <= MIN_WAYS}
              onClick={() => onChange(changeWays(bill, -1))}>−</button>
            <span style={{ minWidth: 64 }} aria-live="polite">{ways} people</span>
            <button type="button" aria-label="One more person" disabled={ways >= MAX_WAYS}
              onClick={() => onChange(changeWays(bill, 1))}>+</button>
          </div>
        </div>
      )}
      <div style={{ margin: "16px 24px 0", borderTop: "1px solid #EAE0D4" }}>
        {bill.shares.map((s) => (
          <div key={s.position} className="d-share">
            <span>{s.label}</span>
            <span>{formatPaise(s.amountPaise)}</span>
          </div>
        ))}
      </div>
      <p style={{ margin: "14px 24px 0", fontSize: 12, lineHeight: 1.5, color: "#6F5F54" }}>
        Everyone at the table sees the same split. Changes made by someone else appear here instantly.
      </p>
    </>
  );
}

function ByItems({ bill, onChange }: { bill: BillView; onChange: (r: SplitRequest | null) => void }) {
  const sharers = new Map(currentSharers(bill).map((s) => [s.orderItemId, s.dinerIds]));
  return (
    <>
      <p style={{ margin: "14px 24px 0", fontSize: 13, lineHeight: 1.5, color: "#6F5F54" }}>
        Each item starts with whoever ordered it. Tap more people to share it equally.
      </p>
      <div style={{ margin: "6px 24px 0", borderTop: "1px solid #EAE0D4" }}>
        {bill.lines.map((line) => {
          const ids = sharers.get(line.orderItemId) ?? [];
          const each = eachPaise(line.lineTotalPaise, ids.length);
          return (
            <div key={line.orderItemId} className="r">
              <div style={{ display: "flex", justifyContent: "space-between", fontSize: 14 }}>
                <span>{line.quantity} × {line.name}</span><span>{formatPaise(line.lineTotalPaise)}</span>
              </div>
              <div role="group" aria-label={`Who had ${line.name}`}
                style={{ display: "flex", flexWrap: "wrap", gap: 6, marginTop: 8 }}>
                {bill.diners.map((d) => (
                  <button key={d.id} type="button" className="p" aria-pressed={ids.includes(d.id)}
                    onClick={() => onChange(toggleSharer(bill, line.orderItemId, d.id))}>{dinerLabel(d.label, d.me)}</button>
                ))}
                {each !== null && (
                  <span style={{ marginLeft: "auto", alignSelf: "center", fontSize: 12, color: "#6F5F54" }}>
                    {formatPaise(each)} each
                  </span>
                )}
              </div>
            </div>
          );
        })}
      </div>
    </>
  );
}
