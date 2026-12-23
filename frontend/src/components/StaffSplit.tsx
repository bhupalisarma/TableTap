import type { ReactNode } from "react";

/** The desktop sign-in frame: dark story panel on the left, the form on the right (staff 01 and 02). */
export function StaffSplit(props: { kicker: string; headline: string; footnote: string; children: ReactNode }) {
  return (
    <div style={{ minHeight: "100dvh", display: "flex", flexWrap: "wrap", background: "#FBF7F1", color: "#2B201A" }}>
      <div style={{ flex: "1 1 480px", minHeight: 320, background: "#2B201A", color: "#F4EAE0", padding: 56,
        boxSizing: "border-box", display: "flex", flexDirection: "column", justifyContent: "space-between" }}>
        <span className="brand" style={{ fontSize: 28 }}>TableTap</span>
        <div>
          <p style={{ margin: 0, fontSize: 11, letterSpacing: "0.22em", color: "#E08A6F" }}>{props.kicker}</p>
          <p className="display" style={{ margin: "14px 0 0", fontSize: 48, lineHeight: 1.08, maxWidth: 460 }}>
            {props.headline}
          </p>
        </div>
        <p style={{ margin: 0, fontSize: 13, color: "#B9A99C" }}>{props.footnote}</p>
      </div>
      <div style={{ flex: "1 1 480px", display: "flex", alignItems: "center", justifyContent: "center",
        padding: "56px 24px", boxSizing: "border-box" }}>
        {props.children}
      </div>
    </div>
  );
}

/** A labelled input as the forms draw it: label, input, optional help text. */
export function Field(props: {
  id: string;
  label: string;
  type?: string;
  value: string;
  onChange?: (value: string) => void;
  placeholder?: string;
  help?: string;
  first?: boolean;
  readOnly?: boolean;
  autoComplete?: string;
  required?: boolean;
  maxLength?: number;
  invalid?: boolean;
}) {
  const helpId = props.help ? `${props.id}-help` : undefined;
  return (
    <>
      <label htmlFor={props.id} className="label" style={props.first ? undefined : { marginTop: 8 }}>{props.label}</label>
      <input id={props.id} className="input" type={props.type ?? "text"} value={props.value}
        onChange={(e) => props.onChange?.(e.target.value)} placeholder={props.placeholder}
        aria-describedby={helpId} readOnly={props.readOnly} autoComplete={props.autoComplete}
        required={props.required} maxLength={props.maxLength} aria-invalid={props.invalid || undefined} />
      {props.help && <p id={helpId} className="help">{props.help}</p>}
    </>
  );
}

/** An inline error under a form, in the screens' error colour. */
export function FormError({ message }: { message: string | null }) {
  return message ? <p role="alert" className="field-error" style={{ marginTop: 8 }}>{message}</p> : null;
}
