import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from "react";
import { Navigate, Outlet, useNavigate, useParams } from "react-router";
import { Quiet } from "../../components/Quiet";
import { api, type RequestOptions } from "../../lib/api";
import { saveCart } from "../../lib/cart";
import { dinerAuth, type DinerSession } from "../../lib/dinerAuth";
import { ApiError, messageFor, problemFor } from "../../lib/errors";
import { realtime, topics } from "../../lib/realtime";
import { applySplitPush, type SplitPush } from "../../lib/split";
import type { BillView, CallView, MenuView, Push, SessionDetailView } from "../../lib/types";
import { useRealtimeError, useResync, useTopic } from "../../lib/useRealtime";
import { QrNotWorking } from "../problems/DinerProblems";
import { TableClosed } from "../problems/TableClosed";

interface DinerState {
  tableToken: string;
  session: DinerSession;
  /** Calls the API as this diner; access and session-end errors switch the whole area to their screen. */
  call<T>(path: string, options?: RequestOptions): Promise<T>;
  /** For errors from mutations: true if handled here (revoked, closed, signed out). */
  handleFatal(error: unknown): boolean;
  waiter: WaiterState;
  /** Calls a waiter to the table (rate-limited per table: 429 sets the time it can be used again). */
  callWaiter(): void;
  keys: {
    menu: readonly unknown[];
    table: readonly unknown[];
    bill: readonly unknown[];
    call: readonly unknown[];
  };
}

export interface WaiterState {
  /** "called": a call is open; "coming": a waiter acknowledged it since this page was opened (not restored after
   * a reload: UI-SPEC 3). */
  status: "none" | "called" | "coming";
  busy: boolean;
  /** When the button can be used again after 429 RATE_LIMITED (epoch ms), or null. */
  retryAt: number | null;
  error: string | null;
}

const DinerContext = createContext<DinerState | null>(null);

export function useDiner(): DinerState {
  const state = useContext(DinerContext);
  if (!state) {
    throw new Error("useDiner outside DinerArea");
  }
  return state;
}

/** Everything under /t/{tableToken}/ after sign-in: the diner's token, live updates and end-of-visit screens. */
export function DinerArea() {
  const { tableToken = "" } = useParams();
  const session = dinerAuth.get(tableToken);
  if (!session) {
    return <Navigate to={`/t/${tableToken}`} replace />;
  }
  return <SignedInDiner tableToken={tableToken} session={session} />;
}

function SignedInDiner({ tableToken, session }: { tableToken: string; session: DinerSession }) {
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const [ended, setEnded] = useState<"revoked" | "closed" | null>(null);
  const [waiter, setWaiter] = useState<WaiterState>({ status: "none", busy: false, retryAt: null, error: null });

  const keys = useMemo(() => ({
    menu: ["diner", tableToken, "menu"] as const,
    table: ["diner", tableToken, "table"] as const,
    bill: ["diner", tableToken, "bill"] as const,
    call: ["diner", tableToken, "call"] as const,
  }), [tableToken]);

  const handleFatal = useCallback((error: unknown): boolean => {
    if (!(error instanceof ApiError)) {
      return false;
    }
    if (error.status === 401) {
      // The 3-hour diner token has expired: sign in again at this table.
      dinerAuth.clear(tableToken);
      navigate(`/t/${tableToken}`, { replace: true });
      return true;
    }
    const problem = problemFor(error, "diner");
    if (problem === "qr-not-working") {
      setEnded("revoked");
      return true;
    }
    if (problem === "table-closed") {
      setEnded("closed");
      return true;
    }
    return false;
  }, [navigate, tableToken]);

  const call = useCallback(async <T,>(path: string, options: RequestOptions = {}): Promise<T> => {
    try {
      return await api<T>(path, { ...options, auth: { diner: session.accessToken } });
    } catch (error) {
      handleFatal(error);
      throw error;
    }
  }, [handleFatal, session.accessToken]);

  // Join the table's open session (opens one if needed; repeatable), before anything else.
  const join = useMutation({ mutationFn: () => call<SessionDetailView>("/api/v1/diner/session", { method: "POST" }) });
  useEffect(() => {
    join.mutate();
    // Once per visit to the area.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [tableToken]);

  useEffect(() => {
    realtime.start(`diner:${tableToken}`, () => session.accessToken);
    return () => realtime.stop();
  }, [tableToken, session.accessToken]);

  const refetchAll = useCallback(() => {
    void queryClient.invalidateQueries({ queryKey: ["diner", tableToken] });
  }, [queryClient, tableToken]);

  useResync(refetchAll);
  useRealtimeError((code) => {
    if (code === "TABLE_ACCESS_REVOKED") {
      setEnded("revoked");
    }
  });

  useTopic(topics.table(session.restaurantId, session.tableId), (push: Push) => {
    switch (push.type) {
      case "ORDER_PLACED":
      case "ORDER_STATUS_CHANGED":
        void queryClient.invalidateQueries({ queryKey: keys.table });
        void queryClient.invalidateQueries({ queryKey: keys.bill });
        break;
      case "WAITER_CALLED":
        setWaiter((w) => ({ ...w, status: "called" }));
        break;
      case "WAITER_CALL_ACKNOWLEDGED":
        setWaiter((w) => ({ ...w, status: "coming" }));
        break;
      case "BILL_REQUESTED":
        void queryClient.invalidateQueries({ queryKey: keys.bill });
        break;
      case "BILL_SPLIT_CHANGED": {
        const bill = queryClient.getQueryData<BillView>(keys.bill);
        const updated = bill ? applySplitPush(bill, push.data as unknown as SplitPush) : null;
        const pushed = push.data as unknown as SplitPush;
        if (updated) {
          queryClient.setQueryData(keys.bill, updated);
        } else if (!bill || pushed.splitVersion > bill.splitVersion) {
          // A bill not loaded yet, or one created by this change (no bill ID before): load it.
          void queryClient.invalidateQueries({ queryKey: keys.bill });
        }
        break;
      }
      case "BILL_PAID":
        setEnded("closed");
        break;
    }
  });

  useTopic(topics.menu(session.restaurantId), (push: Push) => {
    if (push.type === "ITEM_AVAILABILITY_CHANGED") {
      void queryClient.invalidateQueries({ queryKey: keys.menu });
    }
  });

  // An open call (fetched on load and after a reconnect) means a waiter has been called.
  const openCall = useQuery({
    queryKey: keys.call,
    queryFn: async () => (await call<CallView | undefined>("/api/v1/diner/waiter-calls/open")) ?? null,
    enabled: join.isSuccess,
  });
  useEffect(() => {
    if (openCall.data) {
      setWaiter((w) => (w.status === "none" ? { ...w, status: "called" } : w));
    } else if (openCall.data === null) {
      // No open call (answered while this page was offline, for example).
      setWaiter((w) => (w.status === "called" ? { ...w, status: "none" } : w));
    }
  }, [openCall.data]);

  const callWaiter = useCallback(() => {
    setWaiter((w) => ({ ...w, busy: true, error: null }));
    call<CallView>("/api/v1/diner/waiter-calls", { method: "POST", body: {} })
      .then(() => setWaiter((w) => ({ ...w, busy: false, status: "called" })))
      .catch((error: unknown) => {
        if (error instanceof ApiError && error.code === "RATE_LIMITED") {
          const seconds = error.retryAfter ?? 60;
          setWaiter((w) => ({ ...w, busy: false, retryAt: Date.now() + seconds * 1000 }));
        } else {
          setWaiter((w) => ({ ...w, busy: false, error: messageFor(error) }));
        }
      });
  }, [call]);

  const value = useMemo<DinerState>(() => ({ tableToken, session, call, handleFatal, waiter, callWaiter, keys }),
    [tableToken, session, call, handleFatal, waiter, callWaiter, keys]);

  if (ended === "revoked") {
    return <QrNotWorking />;
  }
  if (ended === "closed") {
    // The visit is over: scanning the QR code again signs in to a new session.
    dinerAuth.clear(tableToken);
    saveCart(tableToken, []);
    return <TableClosed place={`${session.restaurantName} · ${session.tableLabel}`} />;
  }
  if (join.isPending || join.isIdle) {
    return <Quiet />;
  }
  return (
    <DinerContext.Provider value={value}>
      <Outlet />
    </DinerContext.Provider>
  );
}

// ---- queries shared by the diner screens ----

export function useMenu() {
  const { call, keys } = useDiner();
  return useQuery({ queryKey: keys.menu, queryFn: () => call<MenuView>("/api/v1/menu") });
}

export function useTable() {
  const { call, keys } = useDiner();
  return useQuery({ queryKey: keys.table, queryFn: () => call<SessionDetailView>("/api/v1/diner/session") });
}

export function useBill() {
  const { call, keys } = useDiner();
  return useQuery({ queryKey: keys.bill, queryFn: () => call<BillView>("/api/v1/diner/bill") });
}

/** A diner page's frame: full height, no side padding (the diner screens pad each block). */
export function DinerPage({ children, dark = false, bottom }: { children: ReactNode; dark?: boolean; bottom?: ReactNode }) {
  useEffect(() => {
    // The theme goes on <html>, so the page around the column is dark too.
    const root = document.documentElement;
    if (dark) {
      root.dataset.theme = "dark";
    }
    return () => {
      delete root.dataset.theme;
    };
  }, [dark]);
  return (
    <div className="diner-page">
      <div className="diner-content">{children}</div>
      {bottom && <div className="diner-bottom">{bottom}</div>}
    </div>
  );
}
