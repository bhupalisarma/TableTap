import type { CSSProperties } from "react";
import { WifiOffIcon } from "./icons";
import { useConnectionState } from "../lib/useRealtime";

/** problems/06-connection-lost.html: shown while the live connection is reconnecting. */
export function ConnectionBanner({ style }: { style?: CSSProperties }) {
  const state = useConnectionState();
  if (state !== "reconnecting") {
    return null;
  }
  return (
    <div role="status" className="d-banner d-banner-dark" style={style}>
      <WifiOffIcon />
      Connection lost. Reconnecting… Updates will appear when it's back.
    </div>
  );
}
