import { CheckIcon } from "../../components/icons";
import { ProblemScreen } from "../../components/ProblemScreen";

/** problems/07-bill-paid-table-closed.html: after BillPaid, or 409 TABLE_SESSION_CLOSED. */
export function TableClosed({ place }: { place: string }) {
  return (
    <ProblemScreen icon={<CheckIcon size={26} />} title="Bill paid. Thanks for coming!" headerRight={place}>
      This table is now closed. To order again, scan the QR code on your table.
    </ProblemScreen>
  );
}
