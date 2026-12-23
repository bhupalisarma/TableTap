import { useQuery } from "@tanstack/react-query";
import { useRef, useState, type ClipboardEvent, type FormEvent, type KeyboardEvent } from "react";
import { Navigate, useNavigate, useParams } from "react-router";
import { BackIcon } from "../../components/icons";
import { Quiet } from "../../components/Quiet";
import { FormError } from "../../components/StaffSplit";
import { api } from "../../lib/api";
import { dinerAuth } from "../../lib/dinerAuth";
import { ApiError, messageFor, problemFor } from "../../lib/errors";
import { formatCountdown } from "../../lib/time";
import type { DinerSessionResponse, OtpSentResponse, PublicTableView } from "../../lib/types";
import { useCountdown } from "../../lib/useCountdown";
import { CodeExpiredOrLocked, QrNotWorking } from "../problems/DinerProblems";

type Step = "email" | "code" | "expired";

/**
 * diner/01-scan-and-sign-in.html then diner/02-email-code.html, at /t/{tableToken}. Problem screens: 01 (unknown
 * or replaced QR), 02 (wrong code, inline), 03 (expired or locked code).
 */
export function DinerSignIn() {
  const { tableToken = "" } = useParams();
  const navigate = useNavigate();
  const [step, setStep] = useState<Step>("email");
  const [email, setEmail] = useState("");
  const [digits, setDigits] = useState<string[]>(["", "", "", "", "", ""]);
  const [codeDeadline, setCodeDeadline] = useState<number | null>(null);
  const [resendAt, setResendAt] = useState<number | null>(null);
  const [wrongCode, setWrongCode] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [revoked, setRevoked] = useState(false);
  const inputs = useRef<(HTMLInputElement | null)[]>([]);
  const codeLeft = useCountdown(codeDeadline);
  const resendLeft = useCountdown(resendAt);

  const table = useQuery({
    queryKey: ["public-table", tableToken],
    queryFn: () => api<PublicTableView>(`/api/v1/public/tables/${encodeURIComponent(tableToken)}`, { auth: "none" }),
    retry: false,
    staleTime: Infinity,
  });

  if (dinerAuth.get(tableToken)) {
    return <Navigate to={`/t/${tableToken}/menu`} replace />;
  }
  if (revoked || problemFor(table.error, "diner") === "qr-not-working") {
    return <QrNotWorking />;
  }
  if (table.isPending) {
    return <Quiet />;
  }
  if (!table.data) {
    return <div className="phone"><FormError message={messageFor(table.error)} /></div>;
  }
  const { restaurantName, tableLabel } = table.data;
  const place = `${restaurantName} · ${tableLabel}`;

  async function requestCode(): Promise<boolean> {
    setBusy(true);
    setError(null);
    try {
      const sent = await api<OtpSentResponse>("/api/v1/diner/otp", {
        method: "POST", auth: "none", body: { tableToken, email: email.trim() },
      });
      setCodeDeadline(Date.now() + sent.expiresInSeconds * 1000);
      setResendAt(Date.now() + sent.resendAfterSeconds * 1000);
      return true;
    } catch (err) {
      if (err instanceof ApiError && err.code === "OTP_COOLDOWN") {
        // A code was sent moments ago and is still on its way: enter that one, or resend after the cooldown.
        setResendAt(Date.now() + (err.retryAfter ?? 60) * 1000);
        return true;
      }
      if (problemFor(err, "diner") === "qr-not-working") {
        setRevoked(true);
      } else {
        setError(messageFor(err));
      }
      return false;
    } finally {
      setBusy(false);
    }
  }

  async function sendCode(e: FormEvent) {
    e.preventDefault();
    if (await requestCode()) {
      setDigits(["", "", "", "", "", ""]);
      setWrongCode(false);
      setStep("code");
      setTimeout(() => inputs.current[0]?.focus(), 0);
    }
  }

  async function verify(e?: FormEvent) {
    e?.preventDefault();
    const code = digits.join("");
    if (code.length !== 6) {
      setWrongCode(true);
      return;
    }
    setBusy(true);
    setError(null);
    try {
      const session = await api<DinerSessionResponse>("/api/v1/diner/otp/verify", {
        method: "POST", auth: "none", body: { tableToken, email: email.trim(), code },
      });
      dinerAuth.save(tableToken, session, restaurantName);
      navigate(`/t/${tableToken}/menu`, { replace: true });
    } catch (err) {
      if (err instanceof ApiError && err.code === "OTP_INVALID") {
        setWrongCode(true);
      } else if (problemFor(err, "diner") === "code-expired-or-locked") {
        setStep("expired");
      } else if (problemFor(err, "diner") === "qr-not-working") {
        setRevoked(true);
      } else {
        setError(messageFor(err));
      }
    } finally {
      setBusy(false);
    }
  }

  function setDigit(index: number, value: string) {
    const clean = value.replace(/\D/g, "");
    if (clean.length > 1) {
      fill(clean, index);
      return;
    }
    const next = [...digits];
    next[index] = clean;
    setDigits(next);
    setWrongCode(false);
    if (clean && index < 5) {
      inputs.current[index + 1]?.focus();
    }
  }

  function fill(text: string, from = 0) {
    const next = [...digits];
    for (let i = 0; i < text.length && from + i < 6; i++) {
      next[from + i] = text[i];
    }
    setDigits(next);
    setWrongCode(false);
    inputs.current[Math.min(5, from + text.length)]?.focus();
  }

  function onKeyDown(index: number, e: KeyboardEvent<HTMLInputElement>) {
    if (e.key === "Backspace" && !digits[index] && index > 0) {
      inputs.current[index - 1]?.focus();
    }
  }

  function onPaste(e: ClipboardEvent<HTMLInputElement>) {
    const text = e.clipboardData.getData("text").replace(/\D/g, "").slice(0, 6);
    if (text) {
      e.preventDefault();
      fill(text);
    }
  }

  if (step === "expired") {
    return (
      <CodeExpiredOrLocked place={place} email={email.trim()} secondsUntilResend={resendLeft} busy={busy}
        onSendNew={async () => {
          if (await requestCode()) {
            setDigits(["", "", "", "", "", ""]);
            setWrongCode(false);
            setStep("code");
          }
        }} />
    );
  }

  if (step === "code") {
    return (
      <form className="phone" onSubmit={verify}>
        <div style={{ paddingTop: 20, display: "flex", alignItems: "center", justifyContent: "space-between" }}>
          <button type="button" aria-label="Back" onClick={() => setStep("email")} style={{ width: 44, height: 44,
            marginLeft: -10, display: "flex", alignItems: "center", justifyContent: "center", color: "#2B201A",
            background: "none", border: "none", padding: 0 }}>
            <BackIcon />
          </button>
          <span style={{ fontSize: 12, color: "#6F5F54" }}>{place}</span>
        </div>
        <h1 className="display" style={{ margin: "48px 0 0", fontSize: 40, lineHeight: 1.05 }}>Check your email</h1>
        <p style={{ margin: "12px 0 0", fontSize: 15, lineHeight: 1.6, color: "#6F5F54" }}>
          We sent a 6-digit code to <span style={{ color: "#2B201A", fontWeight: 500 }}>{email.trim()}</span>
        </p>
        <fieldset style={{ border: "none", margin: "40px 0 0", padding: 0 }}>
          <legend style={{ fontSize: 13, fontWeight: 500, padding: 0, marginBottom: 12 }}>Enter code</legend>
          <div style={{ display: "grid", gridTemplateColumns: "repeat(6, minmax(0, 1fr))", gap: 8 }}>
            {digits.map((digit, i) => (
              <input key={i} ref={(el) => { inputs.current[i] = el; }} aria-label={`Digit ${i + 1}`} value={digit}
                inputMode="numeric" autoComplete={i === 0 ? "one-time-code" : "off"} maxLength={6}
                className={"digit" + (wrongCode ? " digit-wrong" : "")} aria-invalid={wrongCode || undefined}
                onChange={(e) => setDigit(i, e.target.value)} onKeyDown={(e) => onKeyDown(i, e)} onPaste={onPaste} />
            ))}
          </div>
        </fieldset>
        {wrongCode && (
          <p role="alert" style={{ margin: "14px 0 0", fontSize: 14, fontWeight: 500, color: "#8E3F2B" }}>
            That code didn't work. Check it and try again.
          </p>
        )}
        {codeDeadline !== null && (
          <p style={{ margin: wrongCode ? "6px 0 0" : "14px 0 0", fontSize: 13, color: "#6F5F54" }}>
            Code expires in <span style={{ color: "#2B201A", fontWeight: 500 }}>{formatCountdown(codeLeft)}</span>
          </p>
        )}
        <FormError message={error} />
        <button type="submit" className="btn btn-primary btn-block" style={{ marginTop: 32 }} disabled={busy}>
          Verify and see menu
        </button>
        <p style={{ margin: "20px 0 0", textAlign: "center", fontSize: 13, color: "#6F5F54" }}>
          Didn't get it?{" "}
          {resendLeft > 0
            ? <span style={{ color: "#7A6A5E" }}>Resend in {formatCountdown(resendLeft)}</span>
            : <button type="button" className="link-button" style={{ fontSize: 13 }} disabled={busy}
                onClick={async () => {
                  if (await requestCode()) {
                    setDigits(["", "", "", "", "", ""]);
                    setWrongCode(false);
                  }
                }}>Resend code</button>}
        </p>
        <p style={{ margin: "auto 0 32px", paddingTop: 24, textAlign: "center", fontSize: 12, lineHeight: 1.5, color: "#7A6A5E" }}>
          Check spam if it hasn't arrived. The code only works at this table.
        </p>
      </form>
    );
  }

  return (
    <div className="phone">
      <div style={{ paddingTop: 72, textAlign: "center" }}>
        <span style={{ display: "inline-block", fontSize: 12, letterSpacing: "0.08em", color: "#6F5F54",
          border: "1px solid #E2D6C8", borderRadius: 999, padding: "6px 14px" }}>{tableLabel}</span>
        <p className="kicker" style={{ margin: "40px 0 0" }}>WELCOME TO</p>
        <h1 className="display" style={{ margin: "8px 0 0", fontSize: 52, lineHeight: 1, letterSpacing: "-0.01em" }}>
          {restaurantName}
        </h1>
        <div style={{ display: "flex", alignItems: "center", gap: 10, margin: "22px auto 0", width: 160 }} aria-hidden="true">
          <span style={{ flex: 1, height: 1, background: "#E2D6C8" }} />
          <span style={{ width: 5, height: 5, transform: "rotate(45deg)", background: "#B5543A" }} />
          <span style={{ flex: 1, height: 1, background: "#E2D6C8" }} />
        </div>
        <p style={{ margin: "22px 0 0", fontSize: 15, lineHeight: 1.6, color: "#6F5F54" }}>
          Order from your table, follow it live, and split the bill when you're done.
        </p>
      </div>
      <form onSubmit={sendCode} style={{ marginTop: 48, display: "flex", flexDirection: "column", gap: 10 }}>
        <label htmlFor="email" className="label">Your email</label>
        <input id="email" type="email" className="input" style={{ height: 52, borderRadius: 14 }} required
          placeholder="you@example.com" aria-describedby="email-help" value={email} autoComplete="email"
          onChange={(e) => setEmail(e.target.value)} />
        <p id="email-help" className="help" style={{ lineHeight: 1.5 }}>
          We'll send a 6-digit code. Your email is only used to sign you in at this table.
        </p>
        <FormError message={error} />
        <button type="submit" className="btn btn-primary" style={{ marginTop: 14 }} disabled={busy}>Send code</button>
      </form>
      <p style={{ margin: "auto 0 32px", paddingTop: 24, textAlign: "center", fontSize: 12, color: "#7A6A5E" }}>
        Powered by <span className="display" style={{ fontSize: 15, color: "#2B201A", fontWeight: 400 }}>TableTap</span>
      </p>
    </div>
  );
}
