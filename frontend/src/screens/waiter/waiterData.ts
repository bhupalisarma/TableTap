import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useCallback } from "react";
import { api } from "../../lib/api";
import { useAuth } from "../../lib/auth";
import { topics } from "../../lib/realtime";
import type { BillSummary, CallView, OrderView, Page, SessionView, TableView } from "../../lib/types";
import { useResync, useTopic } from "../../lib/useRealtime";

const MAX_PAGES = 10;

/** Every page of a list (size 200 each, up to 10 pages). */
async function all<T>(path: string): Promise<T[]> {
  const items: T[] = [];
  for (let page = 0; page < MAX_PAGES; page++) {
    const sep = path.includes("?") ? "&" : "?";
    const result = await api<Page<T>>(`${path}${sep}size=200&page=${page}`);
    items.push(...result.items);
    if (page + 1 >= result.totalPages) {
      break;
    }
  }
  return items;
}

/** What the waiter screens show: tables, open sessions with their orders, open calls and open bills. */
export function useWaiterData() {
  const tables = useQuery({ queryKey: ["waiter", "tables"], queryFn: () => all<TableView>("/api/v1/tables") });
  const sessions = useQuery({
    queryKey: ["waiter", "sessions"],
    queryFn: () => all<SessionView>("/api/v1/table-sessions?status=OPEN"),
  });
  // The open sessions' orders: everything placed since the oldest open session opened.
  const since = sessions.data?.reduce<string | null>((min, s) => (!min || s.openedAt < min ? s.openedAt : min), null);
  const orders = useQuery({
    queryKey: ["waiter", "orders", since],
    queryFn: () => (since ? all<OrderView>(`/api/v1/orders?from=${encodeURIComponent(since)}`) : Promise.resolve([])),
    enabled: sessions.isSuccess,
  });
  const calls = useQuery({ queryKey: ["waiter", "calls"], queryFn: () => all<CallView>("/api/v1/waiter-calls?status=OPEN") });
  const bills = useQuery({ queryKey: ["waiter", "bills"], queryFn: () => all<BillSummary>("/api/v1/bills?status=OPEN") });
  return { tables, sessions, orders, calls, bills };
}

/** Keeps the waiter screens live: every waiter event, and every reconnect, re-fetches. */
export function useWaiterLive() {
  const { user } = useAuth();
  const queryClient = useQueryClient();
  const refresh = useCallback(() => {
    void queryClient.invalidateQueries({ queryKey: ["waiter"] });
  }, [queryClient]);
  useResync(refresh);
  useTopic(user ? topics.waiters(user.restaurantId) : null, () => refresh());
  return refresh;
}
