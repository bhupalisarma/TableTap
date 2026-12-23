import { ClockIcon, QrBrokenIcon } from "../../components/icons";
import { ProblemScreen } from "../../components/ProblemScreen";
import { formatCountdown } from "../../lib/time";

/** problems/01-qr-code-not-working.html: TABLE_ACCESS_REVOKED or 404 TABLE_NOT_FOUND. */
export function QrNotWorking() {
  return (
    <ProblemScreen icon={<QrBrokenIcon />} title="This QR code doesn't work any more">
      The restaurant may have replaced or removed it. Ask a staff member, or scan the code on your table again.
    </ProblemScreen>
  );
}

/**
 * problems/03-code-expired-or-locked.html: OTP_EXPIRED or OTP_LOCKED. The button stays greyed out while a new
 * code can't be sent yet (OTP_COOLDOWN), counting down.
 */
export function CodeExpiredOrLocked(props: {
  place: string;
  email: string;
  secondsUntilResend: number;
  busy: boolean;
  onSendNew: () => void;
}) {
  const waiting = props.secondsUntilResend > 0;
  return (
    <ProblemScreen icon={<ClockIcon />} title="This code can't be used any more" headerRight={props.place}
      actions={
        <>
          <button type="button" className="btn btn-primary btn-block" disabled={waiting || props.busy}
            onClick={props.onSendNew}>Send a new code</button>
          <p style={{ margin: "18px 0 0", textAlign: "center", fontSize: 13, color: "#6F5F54" }}>
            {waiting && <>You can ask for a new code in{" "}
              <span style={{ color: "#2B201A", fontWeight: 500 }}>{formatCountdown(props.secondsUntilResend)}</span>.{" "}</>}
            We'll send it to {props.email}
          </p>
        </>
      }>
      It has expired, or it was entered wrong too many times. Ask for a new one.
    </ProblemScreen>
  );
}
