import type { Role } from "./types";

/** Where each role lands after signing in (UI-SPEC 3, "Staff sign-in and routing"). */
export function homeFor(role: Role): string {
  switch (role) {
    case "OWNER":
      return "/owner/orders";
    case "KITCHEN":
      return "/kitchen";
    case "WAITER":
      return "/waiter";
  }
}

/** The roles that may open a staff path; null for paths that are not staff areas. */
export function rolesFor(path: string): Role[] | null {
  if (path === "/owner" || path.startsWith("/owner/")) {
    return ["OWNER"];
  }
  if (path === "/kitchen" || path.startsWith("/kitchen/")) {
    return ["KITCHEN"];
  }
  if (path === "/waiter" || path.startsWith("/waiter/")) {
    return ["WAITER"];
  }
  return null;
}

/** Where a signed-in user goes for a path: the path itself if their role may open it, else their home. */
export function destinationFor(role: Role, path: string): string {
  const roles = rolesFor(path);
  return roles && roles.includes(role) ? path : homeFor(role);
}
