/**
 * Money from the API is in paise. Whole rupees show without decimals (₹240); paise only when there are
 * any (₹246.67). Grouping follows India's convention (₹1,00,000).
 */
export function formatPaise(paise: number): string {
  if (!Number.isFinite(paise) || !Number.isInteger(paise)) {
    throw new Error(`Not a whole number of paise: ${paise}`);
  }
  const negative = paise < 0;
  const abs = Math.abs(paise);
  const rupees = Math.floor(abs / 100);
  const rest = abs % 100;
  const grouped = new Intl.NumberFormat("en-IN", { maximumFractionDigits: 0 }).format(rupees);
  const text = rest === 0 ? grouped : `${grouped}.${String(rest).padStart(2, "0")}`;
  return `${negative ? "−" : ""}₹${text}`;
}
