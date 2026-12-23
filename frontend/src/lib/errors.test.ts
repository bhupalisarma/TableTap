import { describe, expect, it } from "vitest";
import { ApiError, detailString, messageFor, NETWORK, problemFor, UNKNOWN_ERROR_MESSAGE } from "./errors";

const error = (code: string, status = 400, details: unknown = null) => new ApiError(status, code, "server text", details);

describe("error mapping", () => {
  it("sends each problem-screen code to its screen (UI-SPEC section 4)", () => {
    expect(problemFor(error("TABLE_ACCESS_REVOKED", 403), "diner")).toBe("qr-not-working");
    expect(problemFor(error("TABLE_NOT_FOUND", 404), "diner")).toBe("qr-not-working");
    expect(problemFor(error("OTP_EXPIRED"), "diner")).toBe("code-expired-or-locked");
    expect(problemFor(error("OTP_LOCKED"), "diner")).toBe("code-expired-or-locked");
    expect(problemFor(error("INSUFFICIENT_STOCK", 409), "diner")).toBe("not-enough-left");
    expect(problemFor(error("ITEMS_UNAVAILABLE", 409), "diner")).toBe("not-enough-left");
    expect(problemFor(error("TABLE_SESSION_CLOSED", 409), "diner")).toBe("table-closed");
    expect(problemFor(error("INVITATION_EXPIRED", 410), "invite")).toBe("invite-expired");
    expect(problemFor(error("INVITATION_INVALID", 404), "invite")).toBe("invite-invalid");
    expect(problemFor(error("EMAIL_TAKEN", 409), "invite")).toBe("email-already-used");
  });

  it("shows EMAIL_TAKEN as a screen only when accepting an invite", () => {
    expect(problemFor(error("EMAIL_TAKEN", 409), "other")).toBeNull();
    expect(messageFor(error("EMAIL_TAKEN", 409))).toMatch(/already has a TableTap account/);
  });

  it("keeps inline codes inline, with their own wording", () => {
    expect(problemFor(error("OTP_INVALID"), "diner")).toBeNull();
    expect(messageFor(error("RATE_LIMITED", 429))).toBe("Too many tries, try again later.");
    expect(messageFor(error("INVALID_CREDENTIALS", 401))).toMatch(/don't match/);
    expect(messageFor(new ApiError(0, NETWORK, ""))).toMatch(/couldn't reach/);
  });

  it("gives unknown errors one plain, calm message, never the server's text", () => {
    expect(messageFor(error("SOMETHING_NEW", 500))).toBe(UNKNOWN_ERROR_MESSAGE);
    expect(messageFor(new Error("boom"))).toBe(UNKNOWN_ERROR_MESSAGE);
    expect(problemFor(new Error("boom"))).toBeNull();
  });

  it("reads string details such as the inviting restaurant's name", () => {
    expect(detailString(error("INVITATION_EXPIRED", 410, { restaurantName: "Café Aroma" }), "restaurantName"))
      .toBe("Café Aroma");
    expect(detailString(error("INVITATION_EXPIRED", 410, { restaurantName: null }), "restaurantName")).toBeNull();
    expect(detailString(error("X"), "restaurantName")).toBeNull();
  });
});
