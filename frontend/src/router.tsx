import { createBrowserRouter, Navigate, Outlet } from "react-router";
import { OwnerLayout } from "./components/OwnerLayout";
import { DishForm } from "./screens/owner/DishForm";
import { MenuImport } from "./screens/owner/MenuImport";
import { OwnerMenu } from "./screens/owner/OwnerMenu";
import { OwnerOrders } from "./screens/owner/OwnerOrders";
import { OwnerStaff } from "./screens/owner/OwnerStaff";
import { OwnerTables } from "./screens/owner/OwnerTables";
import { RequireStaff } from "./components/RequireStaff";
import { Quiet } from "./components/Quiet";
import { useAuth } from "./lib/auth";
import { homeFor } from "./lib/roles";
import { BillScreen } from "./screens/diner/BillScreen";
import { DinerArea } from "./screens/diner/DinerArea";
import { DinerMenu } from "./screens/diner/DinerMenu";
import { DinerSignIn } from "./screens/diner/DinerSignIn";
import { OrderStatusScreen } from "./screens/diner/OrderStatus";
import { ReviewOrder } from "./screens/diner/ReviewOrder";
import { KitchenDisplay } from "./screens/kitchen/KitchenDisplay";
import { TableDetail } from "./screens/waiter/TableDetail";
import { WaiterTables } from "./screens/waiter/WaiterTables";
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

// Routes from docs/ui/UI-SPEC.md section 2.
export const router = createBrowserRouter([
  { path: "/", element: <Home /> },
  { path: "/login", element: <SignIn /> },
  { path: "/signup", element: <SignUp /> },
  { path: "/invite", element: <AcceptInvite /> },
  {
    path: "/t/:tableToken",
    children: [
      { index: true, element: <DinerSignIn /> },
      {
        element: <DinerArea />,
        children: [
          { path: "menu", element: <DinerMenu /> },
          { path: "order", element: <ReviewOrder /> },
          { path: "orders", element: <OrderStatusScreen /> },
          { path: "bill", element: <BillScreen /> },
        ],
      },
      { path: "*", element: <Navigate to="menu" replace /> },
    ],
  },
  { path: "/kitchen", element: staff(<KitchenDisplay />) },
  { path: "/waiter", element: staff(<WaiterTables />) },
  { path: "/waiter/tables/:tableId", element: staff(<TableDetail />) },
  { path: "/waiter/*", element: <Navigate to="/waiter" replace /> },
  {
    path: "/owner",
    element: staff(<OwnerLayout><Outlet /></OwnerLayout>),
    children: [
      { index: true, element: <Navigate to="orders" replace /> },
      { path: "orders", element: <OwnerOrders /> },
      { path: "menu", element: <OwnerMenu /> },
      { path: "menu/import", element: <MenuImport /> },
      { path: "menu/new", element: <DishForm /> },
      { path: "menu/:itemId", element: <DishForm /> },
      { path: "tables", element: <OwnerTables /> },
      { path: "staff", element: <OwnerStaff /> },
      { path: "*", element: <Navigate to="orders" replace /> },
    ],
  },
  { path: "*", element: <Navigate to="/" replace /> },
]);
