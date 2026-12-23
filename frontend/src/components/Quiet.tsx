/** The quiet loading or empty placeholder (UI-SPEC 6: no spinners covering the page). */
export function Quiet({ children = "Loading…" }: { children?: string }) {
  return <p className="quiet" aria-live="polite">{children}</p>;
}

/**
 * A visible placeholder for something left for the owner's decision. Each use names the issue; the code has a
 * TODO with the same text.
 */
export function NeedsDecision({ issue }: { issue: string }) {
  return (
    <div className="needs-decision" role="note">
      <strong>Needs decision:</strong> {issue}
    </div>
  );
}
