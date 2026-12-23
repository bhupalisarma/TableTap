import type { ReactNode } from "react";
import { NavLink, useNavigate } from "react-router";
import { useAuth } from "../lib/auth";
import { useRestaurant } from "../lib/useStaffData";

/** The owner screens' sidebar and main column (owner/01 to 07). */
export function OwnerLayout({ children }: { children: ReactNode }) {
  const { signOut } = useAuth();
  const navigate = useNavigate();
  const restaurant = useRestaurant();
  return (
    <div className="owner">
      <nav aria-label="Owner" className="owner-nav">
        <span className="brand" style={{ fontSize: 24 }}>TableTap</span>
        <span style={{ fontSize: 12, color: "#6F5F54", margin: "2px 0 24px" }}>
          {restaurant.data ? `${restaurant.data.name} · Owner` : "Owner"}
        </span>
        <NavLink to="/owner/orders">Orders</NavLink>
        <NavLink to="/owner/menu">Menu</NavLink>
        <NavLink to="/owner/tables">Tables and QR codes</NavLink>
        <NavLink to="/owner/staff">Staff</NavLink>
        <button type="button" className="signout" onClick={async () => {
          await signOut();
          navigate("/login", { replace: true });
        }}>Sign out</button>
      </nav>
      <main className="owner-main">{children}</main>
    </div>
  );
}
