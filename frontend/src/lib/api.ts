import { ApiError, NETWORK } from "./errors";
import { apiUrl } from "./config";
import { staffAuth } from "./staffAuth";

/** Who the request is sent as: signed-in staff, a diner (their token), or nobody. */
export type Auth = "staff" | "none" | { diner: string };

export interface RequestOptions {
  method?: "GET" | "POST" | "PUT" | "DELETE";
  /** JSON-encoded unless it is a Blob or File (sent as-is, e.g. a CSV file). */
  body?: unknown;
  auth?: Auth;
  headers?: Record<string, string>;
  /** Read the response as a Blob (QR images) instead of JSON. */
  blob?: boolean;
}

async function toError(response: Response): Promise<ApiError> {
  const retryAfterHeader = response.headers.get("Retry-After");
  const retryAfter = retryAfterHeader !== null && /^\d+$/.test(retryAfterHeader) ? Number(retryAfterHeader) : null;
  try {
    const body = (await response.json()) as { error?: string; message?: string; details?: unknown };
    return new ApiError(response.status, body.error ?? "HTTP_" + response.status, body.message ?? "", body.details ?? null, retryAfter);
  } catch {
    return new ApiError(response.status, "HTTP_" + response.status, response.statusText, null, retryAfter);
  }
}

async function send(path: string, options: RequestOptions): Promise<Response> {
  const headers: Record<string, string> = { Accept: options.blob ? "*/*" : "application/json", ...options.headers };
  let body: BodyInit | undefined;
  if (options.body instanceof Blob) {
    body = options.body;
    headers["Content-Type"] ??= options.body.type || "text/csv";
  } else if (options.body !== undefined) {
    body = JSON.stringify(options.body);
    headers["Content-Type"] = "application/json";
  }
  const auth = options.auth ?? "staff";
  if (auth === "staff") {
    const token = staffAuth.accessToken();
    if (token) {
      headers.Authorization = `Bearer ${token}`;
    }
  } else if (auth !== "none") {
    headers.Authorization = `Bearer ${auth.diner}`;
  }
  try {
    return await fetch(apiUrl(path), { method: options.method ?? "GET", headers, body });
  } catch {
    throw new ApiError(0, NETWORK, "Network error");
  }
}

/**
 * Calls the API. Errors are thrown as {@link ApiError} with the API's error code. A staff request refused
 * with 401 refreshes the access token once and is sent again; if that fails, staff are signed out.
 */
export async function api<T>(path: string, options: RequestOptions = {}): Promise<T> {
  let response = await send(path, options);
  if (response.status === 401 && (options.auth ?? "staff") === "staff") {
    if (await staffAuth.refresh()) {
      response = await send(path, options);
    } else {
      staffAuth.clear();
    }
  }
  if (!response.ok) {
    throw await toError(response);
  }
  if (options.blob) {
    return (await response.blob()) as T;
  }
  if (response.status === 204 || response.headers.get("Content-Length") === "0") {
    return undefined as T;
  }
  const text = await response.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

/** A new idempotency key for one order attempt (8–100 of A-Z a-z 0-9 - _). */
export function newIdempotencyKey(): string {
  return "o-" + crypto.randomUUID();
}
