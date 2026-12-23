import { useEffect, useRef, useState } from "react";
import { realtime, type ConnectionState } from "./realtime";
import type { Push } from "./types";

/** The connection state, for the connection-lost banner. */
export function useConnectionState(): ConnectionState {
  const [state, setState] = useState(realtime.getState());
  useEffect(() => {
    setState(realtime.getState());
    return realtime.onState(setState);
  }, []);
  return state;
}

/** Subscribes to a topic while mounted (and again after every reconnect). Null: no subscription. */
export function useTopic(destination: string | null, handler: (push: Push) => void) {
  const latest = useRef(handler);
  latest.current = handler;
  useEffect(() => {
    if (!destination) {
      return;
    }
    return realtime.subscribe(destination, (push) => latest.current(push));
  }, [destination]);
}

/** Runs after each reconnect or token refresh, to re-fetch what the screen shows. */
export function useResync(callback: () => void) {
  const latest = useRef(callback);
  latest.current = callback;
  useEffect(() => realtime.onResync(() => latest.current()), []);
}

/** Calls back with STOMP error codes (e.g. TABLE_ACCESS_REVOKED). */
export function useRealtimeError(callback: (code: string) => void) {
  const latest = useRef(callback);
  latest.current = callback;
  useEffect(() => realtime.onError((code) => latest.current(code)), []);
}
