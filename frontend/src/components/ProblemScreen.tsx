import type { ReactNode } from "react";

/**
 * The problem screens' frame (docs/ui/screens/problems): the TableTap header with optional text on the right,
 * an alert with a round icon, a title and a message, and actions at the bottom.
 */
export function ProblemScreen(props: {
  icon: ReactNode;
  title: string;
  children: ReactNode;
  headerRight?: string;
  actions?: ReactNode;
}) {
  return (
    <div className="phone">
      <div style={{ paddingTop: 28, display: "flex", alignItems: "center", justifyContent: "space-between" }}>
        <span className="brand" style={{ fontSize: 22 }}>TableTap</span>
        <span style={{ fontSize: 12, color: "#6F5F54" }}>{props.headerRight ?? ""}</span>
      </div>
      <div role="alert" style={{ marginTop: 120 }}>
        <div style={{ width: 56, height: 56, borderRadius: "50%", background: "#F3EBE1", display: "flex",
          alignItems: "center", justifyContent: "center" }}>
          {props.icon}
        </div>
        <h1 className="display" style={{ margin: "24px 0 0", fontSize: 38, lineHeight: 1.08 }}>{props.title}</h1>
        <p style={{ margin: "14px 0 0", fontSize: 15, lineHeight: 1.6, color: "#6F5F54" }}>{props.children}</p>
      </div>
      <div style={{ marginTop: "auto", marginBottom: 36 }}>{props.actions}</div>
    </div>
  );
}
