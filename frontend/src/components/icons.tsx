// Line icons copied from the screens (24×24 viewBox, 1.5 stroke, round caps).
import type { ReactNode } from "react";

function Icon({ size, stroke = "currentColor", children }: { size: number; stroke?: string; children: ReactNode }) {
  return (
    <svg width={size} height={size} viewBox="0 0 24 24" fill="none" stroke={stroke} strokeWidth="1.5"
      strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      {children}
    </svg>
  );
}

export const BackIcon = () => <Icon size={22}><path d="M15 6l-6 6 6 6" /></Icon>;
export const QrBrokenIcon = () => (
  <Icon size={26} stroke="#B5543A"><path d="M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4z" /><path d="M4 20L20 4" /></Icon>
);
export const ClockIcon = () => (
  <Icon size={26} stroke="#B5543A"><circle cx="12" cy="12" r="9" /><path d="M12 7v5l3 2" /></Icon>
);
export const LinkBrokenIcon = () => (
  <Icon size={26} stroke="#B5543A">
    <path d="M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1" />
    <path d="M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1" />
    <path d="M4 4l16 16" />
  </Icon>
);
export const MailIcon = () => (
  <Icon size={26} stroke="#B5543A"><rect x="3" y="5" width="18" height="14" rx="2" /><path d="M3 7l9 6 9-6" /></Icon>
);
export const BellIcon = ({ size = 20 }: { size?: number }) => (
  <Icon size={size}><path d="M6 16V11a6 6 0 0 1 12 0v5l1.5 2h-15z" /><path d="M10 20a2 2 0 0 0 4 0" /></Icon>
);
export const ReceiptIcon = () => (
  <Icon size={20}><path d="M6 3h12v18l-3-2-3 2-3-2-3 2z" /><path d="M9 8h6M9 12h6" /></Icon>
);
export const ArrowIcon = () => <Icon size={18}><path d="M5 12h14M13 6l6 6-6 6" /></Icon>;
export const CheckIcon = ({ size = 18 }: { size?: number }) => (
  <Icon size={size} stroke="#B5543A"><path d="M5 12l4 4 10-10" /></Icon>
);
export const WifiOffIcon = () => (
  <Icon size={18} stroke="#E9A98F">
    <path d="M4 9a12 12 0 0 1 16 0" /><path d="M7.5 12.5a7 7 0 0 1 9 0" /><path d="M12 16.5v.01" /><path d="M3 3l18 18" />
  </Icon>
);

/** The veg mark (green square and dot) and the non-veg mark (red square and triangle); colours follow the theme. */
export const VegMark = ({ veg }: { veg: boolean }) => (
  <svg width="12" height="12" viewBox="0 0 12 12" role="img" aria-label={veg ? "Vegetarian" : "Non-vegetarian"}
    style={{ flex: "none" }}>
    <rect x="0.5" y="0.5" width="11" height="11" fill="none" stroke={veg ? "var(--veg)" : "var(--accent-dark)"} />
    {veg ? <circle cx="6" cy="6" r="3" fill="var(--veg)" /> : <path d="M6 2.8 9.2 8.8H2.8z" fill="var(--accent-dark)" />}
  </svg>
);
