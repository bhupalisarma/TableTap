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
