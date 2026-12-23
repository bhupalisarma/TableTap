import { describe, expect, it } from "vitest";
import { destinationFor, homeFor, rolesFor } from "./roles";

describe("role routing", () => {
  it("sends each role to its own screen after sign-in", () => {
    expect(homeFor("OWNER")).toBe("/owner/orders");
    expect(homeFor("KITCHEN")).toBe("/kitchen");
    expect(homeFor("WAITER")).toBe("/waiter");
  });

  it("knows which role may open each staff area", () => {
    expect(rolesFor("/owner/menu/import")).toEqual(["OWNER"]);
    expect(rolesFor("/kitchen")).toEqual(["KITCHEN"]);
    expect(rolesFor("/waiter/tables/abc")).toEqual(["WAITER"]);
    expect(rolesFor("/login")).toBeNull();
    expect(rolesFor("/ownership")).toBeNull();
  });

  it("keeps a user on a path their role may open, and sends them home otherwise", () => {
    expect(destinationFor("OWNER", "/owner/staff")).toBe("/owner/staff");
    expect(destinationFor("KITCHEN", "/owner/staff")).toBe("/kitchen");
    expect(destinationFor("WAITER", "/kitchen")).toBe("/waiter");
    expect(destinationFor("OWNER", "/waiter")).toBe("/owner/orders");
  });
});
