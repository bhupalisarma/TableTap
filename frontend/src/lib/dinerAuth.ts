import type { DinerSessionResponse } from "./types";

/**
 * A diner's sign-in for one table (DR-041). The diner token is the only credential a diner has (there is no
 * refresh token) and lasts 3 hours. It is kept in sessionStorage under the table's QR token, so a reload
 * keeps the diner at the table, and closing the tab signs them out.
 */
export interface DinerSession {
  accessToken: string;
  expiresAt: number;
  restaurantId: string;
  tableId: string;
  tableLabel: string;
  restaurantName: string;
}

const key = (tableToken: string) => `tabletap.diner.${tableToken}`;

export const dinerAuth = {
  get(tableToken: string): DinerSession | null {
    try {
      const raw = sessionStorage.getItem(key(tableToken));
      if (!raw) {
        return null;
      }
      const session = JSON.parse(raw) as DinerSession;
      if (session.expiresAt <= Date.now()) {
        sessionStorage.removeItem(key(tableToken));
        return null;
      }
      return session;
    } catch {
      return null;
    }
  },

  save(tableToken: string, response: DinerSessionResponse, restaurantName: string): DinerSession {
    const session: DinerSession = {
      accessToken: response.accessToken,
      expiresAt: Date.now() + response.expiresIn * 1000,
      restaurantId: response.restaurantId,
      tableId: response.tableId,
      tableLabel: response.tableLabel,
      restaurantName,
    };
    sessionStorage.setItem(key(tableToken), JSON.stringify(session));
    return session;
  },

  clear(tableToken: string) {
    sessionStorage.removeItem(key(tableToken));
  },
};
