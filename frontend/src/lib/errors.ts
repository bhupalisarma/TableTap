/** The API's one error format: { error, message, traceId, details? } (README "API"). */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly details: unknown;
  /** Seconds from a Retry-After header (429 OTP_COOLDOWN, RATE_LIMITED), if any. */
  readonly retryAfter: number | null;

  constructor(status: number, code: string, message: string, details: unknown = null, retryAfter: number | null = null) {
    super(message);
    this.status = status;
    this.code = code;
    this.details = details;
    this.retryAfter = retryAfter;
  }
}

/** Code for a request that never reached the server (offline, DNS, CORS). */
export const NETWORK = "NETWORK";

/** The one plain message for anything without its own wording. */
export const UNKNOWN_ERROR_MESSAGE = "Something went wrong on our side. Please try again in a moment.";

/**
 * Inline wording for error codes that are shown as a message rather than a whole screen. Codes that switch the
 * screen (problem screens in UI-SPEC section 4) are handled by the screens through {@link problemFor}.
 */
const MESSAGES: Record<string, string> = {
  [NETWORK]: "We couldn't reach TableTap. Check your connection and try again.",
  INVALID_CREDENTIALS: "That email and password don't match. Check them and try again.",
  RATE_LIMITED: "Too many tries, try again later.",
  EMAIL_TAKEN: "This email already has a TableTap account. Sign in instead.",
  OTP_INVALID: "That code didn't work. Check it and try again.",
  DINER_SIGNIN_UNAVAILABLE: "Signing in isn't available right now. Please try again in a moment.",
  INVALID_ROLE: "Choose kitchen or waiter.",
  ALREADY_STAFF: "This person is already on your team.",
  STAFF_DEACTIVATED: "This person was deactivated. Reactivate them instead of inviting them again.",
  STAFF_ALREADY_ACTIVE: "This person is already active.",
  CANNOT_DEACTIVATE: "The owner account can't be deactivated.",
  CANNOT_REACTIVATE: "The owner account can't be reactivated.",
  INVITATION_NOT_PENDING: "This invite isn't pending any more, so it can't be revoked.",
  MENU_CHANGED: "The menu changed while importing, so nothing was imported. Try again.",
  TABLE_HAS_OPEN_SESSION: "Settle the bill to remove this table.",
  NOTHING_TO_BILL: "There's nothing to bill at this table yet.",
  TABLE_SESSION_CLOSED: "This table's bill is already paid and the table is closed.",
  ORDERS_IN_PROGRESS: "Some orders are still with the kitchen. Serve them before marking the bill paid.",
  INVALID_TRANSITION: "This order has already moved on. The screen has been refreshed.",
  ITEM_NAME_TAKEN: "A dish with this name is already on the menu.",
  CATEGORY_NOT_EMPTY: "Only empty sections can be removed.",
  CATEGORY_NAME_TAKEN: "A section with this name is already on the menu.",
  TABLE_LABEL_TAKEN: "A table with this name already exists.",
  TRANSITION_NOT_ALLOWED: "This order can't be moved to that step.",
  ORDER_NOT_PLACED: "This order can't be changed any more.",
  STOCK_WOULD_GO_NEGATIVE: "Stock can't go below zero.",
  SPLIT_CHANGED: "Someone at the table changed the split. Here's the latest.",
  INVALID_SPLIT: "That split doesn't add up. Check it and try again.",
  RESTAURANT_NOT_READY: "Your restaurant is still being set up. Try again in a moment.",
  MENU_IMPORT_INVALID: "Some rows need fixing. Fix them in your file, then choose it again.",
  VALIDATION_FAILED: "Some details aren't right. Check them and try again.",
  WAITER_CALL_NOT_OPEN: "Someone already answered this call.",
  ORDER_IN_PROGRESS: "This order is already with the kitchen, so it can't be cancelled.",
  PAYLOAD_TOO_LARGE: "This file is too big. Keep it under 256 KB and 500 rows.",
  IDEMPOTENCY_KEY_REUSED: "This order was already sent with different dishes. Check your order and try again.",
};

/** The message to show for an error: its own wording if it has one, otherwise the one calm message. */
export function messageFor(error: unknown): string {
  if (error instanceof ApiError) {
    return MESSAGES[error.code] ?? UNKNOWN_ERROR_MESSAGE;
  }
  return UNKNOWN_ERROR_MESSAGE;
}

/** Problem screens (docs/ui/screens/problems) and the error codes that show them (UI-SPEC section 4). */
export type Problem =
  | "qr-not-working"
  | "code-expired-or-locked"
  | "not-enough-left"
  | "table-closed"
  | "invite-expired"
  | "invite-invalid"
  | "email-already-used";

const PROBLEMS: Record<string, Problem> = {
  TABLE_ACCESS_REVOKED: "qr-not-working",
  TABLE_NOT_FOUND: "qr-not-working",
  OTP_EXPIRED: "code-expired-or-locked",
  OTP_LOCKED: "code-expired-or-locked",
  INSUFFICIENT_STOCK: "not-enough-left",
  ITEMS_UNAVAILABLE: "not-enough-left",
  TABLE_SESSION_CLOSED: "table-closed",
  INVITATION_EXPIRED: "invite-expired",
  INVITATION_INVALID: "invite-invalid",
  EMAIL_TAKEN: "email-already-used",
};

/**
 * The problem screen an error leads to in a given flow, or null to show it inline. EMAIL_TAKEN shows the
 * problem screen only when accepting an invitation; at sign-up it is an inline message.
 */
export function problemFor(error: unknown, flow: "diner" | "invite" | "other" = "other"): Problem | null {
  if (!(error instanceof ApiError)) {
    return null;
  }
  const problem = PROBLEMS[error.code] ?? null;
  if (problem === "email-already-used" && flow !== "invite") {
    return null;
  }
  if ((problem === "invite-expired" || problem === "invite-invalid") && flow !== "invite") {
    return null;
  }
  return problem;
}

/** The value of a string field in an error's details, e.g. details.restaurantName. */
export function detailString(error: unknown, field: string): string | null {
  if (error instanceof ApiError && error.details && typeof error.details === "object") {
    const value = (error.details as Record<string, unknown>)[field];
    return typeof value === "string" ? value : null;
  }
  return null;
}
