import { createBrowserRouter, Navigate } from "react-router";
import { RequireStaff } from "./components/RequireStaff";
import { Quiet } from "./components/Quiet";
import { useAuth } from "./lib/auth";
import { homeFor } from "./lib/roles";
import { DinerSignIn } from "./screens/diner/DinerSignIn";
import { AcceptInvite } from "./screens/staff/AcceptInvite";
import { SignIn } from "./screens/staff/SignIn";
import { SignUp } from "./screens/staff/SignUp";

function Home() {
  const { user, status } = useAuth();
  if (status === "loading") {
    return <Quiet />;
  }
  return <Navigate to={user ? homeFor(user.role) : "/login"} replace />;
}

const staff = (element: React.ReactNode) => <RequireStaff>{element}</RequireStaff>;
const later = (what: string) => <Quiet>{`${what} comes in a later part of Phase 7.`}</Quiet>;

// Routes from docs/ui/UI-SPEC.md section 2.
export const router = createBrowserRouter([
  { path: "/", element: <Home /> },
  { path: "/login", element: <SignIn /> },
  { path: "/signup", element: <SignUp /> },
  { path: "/invite", element: <AcceptInvite /> },
  { path: "/t/:tableToken", element: <DinerSignIn /> },
  { path: "/t/:tableToken/*", element: later("The diner screens") },
  { path: "/kitchen", element: staff(later("The kitchen display")) },
  { path: "/waiter/*", element: staff(later("The waiter screens")) },
  { path: "/owner/*", element: staff(later("The owner screens")) },
  { path: "*", element: <Navigate to="/" replace /> },
]);
