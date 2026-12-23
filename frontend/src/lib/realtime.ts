import { Client, type IFrame, type StompSubscription } from "@stomp/stompjs";
import { webSocketUrl } from "./config";
import type { Push } from "./types";

/**
 * Live updates over STOMP at /ws (UI-SPEC section 5). One connection per page, authorised with the same
 * access token as the API (sent on CONNECT). It reconnects on its own; after every reconnect it subscribes
 * again and tells listeners, which re-fetch what they show (open orders, the bill), so nothing sent while
 * offline is missed. A token refresh restarts the connection with the new token, the same way.
 */
export type ConnectionState = "idle" | "connecting" | "connected" | "reconnecting";

type Handler = (push: Push) => void;
interface Subscription {
  destination: string;
  handler: Handler;
  stomp: StompSubscription | null;
}

const RECONNECT_DELAY_MS = 2_000;

class Realtime {
  private client: Client | null = null;
  private tokenFn: () => string | null = () => null;
  private identity: string | null = null;
  private subs = new Map<number, Subscription>();
  private nextId = 1;
  private state: ConnectionState = "idle";
  private stateListeners = new Set<(state: ConnectionState) => void>();
  private resyncListeners = new Set<() => void>();
  private errorListeners = new Set<(code: string) => void>();

  /**
   * Connects as someone (a staff user or a diner at a table). Calling it again with the same identity keeps
   * the connection; a different identity replaces it.
   */
  start(identity: string, tokenFn: () => string | null) {
    this.tokenFn = tokenFn;
    if (this.client && this.identity === identity) {
      return;
    }
    this.stop();
    this.identity = identity;
    const client = new Client({
      brokerURL: webSocketUrl(),
      reconnectDelay: RECONNECT_DELAY_MS,
      heartbeatIncoming: 10_000,
      heartbeatOutgoing: 10_000,
      beforeConnect: async (c) => {
        const token = this.tokenFn();
        c.connectHeaders = token ? { Authorization: `Bearer ${token}` } : {};
      },
      onConnect: () => {
        this.subs.forEach((sub) => this.attach(sub));
        this.setState("connected");
        // Every connect, the first included: anything sent between the screen's first load and the subscription
        // (or while offline) is fetched again.
        this.resyncListeners.forEach((l) => l());
      },
      onWebSocketClose: () => {
        this.subs.forEach((sub) => (sub.stomp = null));
        if (this.client === client && client.active) {
          // Also when the first attempt fails: the screen gets no live updates until it connects.
          this.setState("reconnecting");
        }
      },
      onStompError: (frame: IFrame) => this.handleError(frame),
    });
    this.client = client;
    this.setState("connecting");
    client.activate();
  }

  /** Reconnects with a fresh token (after a token refresh); listeners re-fetch once connected. */
  restart() {
    const client = this.client;
    if (!client) {
      return;
    }
    // A reconnect after an access token refresh: the server stops messages once a connection's token expires.
    void client.deactivate().then(() => {
      if (this.client === client) {
        this.setState("reconnecting");
        client.activate();
      }
    });
  }

  stop() {
    const client = this.client;
    this.client = null;
    this.identity = null;
    this.subs.forEach((sub) => (sub.stomp = null));
    if (client) {
      void client.deactivate();
    }
    this.setState("idle");
  }

  /** Subscribes now if connected, and again after every reconnect. Returns the unsubscribe function. */
  subscribe(destination: string, handler: Handler): () => void {
    const id = this.nextId++;
    const sub: Subscription = { destination, handler, stomp: null };
    this.subs.set(id, sub);
    if (this.client?.connected) {
      this.attach(sub);
    }
    return () => {
      this.subs.delete(id);
      if (sub.stomp && this.client?.connected) {
        try {
          sub.stomp.unsubscribe();
        } catch {
          // Already gone with the connection.
        }
      }
    };
  }

  getState(): ConnectionState {
    return this.state;
  }

  onState(listener: (state: ConnectionState) => void): () => void {
    this.stateListeners.add(listener);
    return () => this.stateListeners.delete(listener);
  }

  /** Called after each reconnect: re-fetch anything shown, so messages missed while offline are not lost. */
  onResync(listener: () => void): () => void {
    this.resyncListeners.add(listener);
    return () => this.resyncListeners.delete(listener);
  }

  /** Called with an error code from a STOMP ERROR frame, e.g. TABLE_ACCESS_REVOKED. */
  onError(listener: (code: string) => void): () => void {
    this.errorListeners.add(listener);
    return () => this.errorListeners.delete(listener);
  }

  private handleError(frame: IFrame) {
    const message = frame.headers["message"] ?? "";
    const code = /^([A-Z_]+):/.exec(message)?.[1] ?? "STOMP_ERROR";
    if (code === "TABLE_ACCESS_REVOKED") {
      // Final: this diner's access is gone, so stop reconnecting.
      this.stop();
    }
    this.errorListeners.forEach((l) => l(code));
  }

  private attach(sub: Subscription) {
    if (!this.client) {
      return;
    }
    sub.stomp = this.client.subscribe(sub.destination, (message) => {
      try {
        sub.handler(JSON.parse(message.body) as Push);
      } catch {
        // A message that is not JSON is ignored.
      }
    });
  }

  private setState(state: ConnectionState) {
    if (this.state !== state) {
      this.state = state;
      this.stateListeners.forEach((l) => l(state));
    }
  }
}

export const realtime = new Realtime();

export const topics = {
  kitchen: (restaurantId: string) => `/topic/restaurants/${restaurantId}/kitchen`,
  waiters: (restaurantId: string) => `/topic/restaurants/${restaurantId}/waiters`,
  menu: (restaurantId: string) => `/topic/restaurants/${restaurantId}/menu`,
  table: (restaurantId: string, tableId: string) => `/topic/restaurants/${restaurantId}/tables/${tableId}`,
};
