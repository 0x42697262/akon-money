// Peso rendering/parsing on the JS side. Mirrors crates/store/src/money.rs.
// Money is always integer minor units; never floats in storage.

export const CURRENCY_SYMBOL = "₱";

/** (12345, 2) -> "₱123.45", (100, 0) -> "₱100". */
export function renderPeso(amountMinor: number, exponent = 2): string {
  const divisor = 10 ** exponent;
  const intPart = Math.floor(amountMinor / divisor);
  const frac = amountMinor % divisor;
  const grouped = intPart.toLocaleString("en-US");
  return exponent === 0
    ? `${CURRENCY_SYMBOL}${grouped}`
    : `${CURRENCY_SYMBOL}${grouped}.${String(frac).padStart(exponent, "0")}`;
}

/** Parse a user-typed decimal peso string into integer minor units. */
export function pesoToMinor(input: string, exponent = 2): number {
  const cleaned = input.replace(/[^0-9.]/g, "");
  if (!cleaned) return 0;
  const [intPart, fracPart = ""] = cleaned.split(".");
  const frac = (fracPart + "0".repeat(exponent)).slice(0, exponent);
  return parseInt(intPart || "0", 10) * 10 ** exponent + parseInt(frac || "0", 10);
}

/** Minor units -> a plain decimal string for an input field (no symbol/grouping). */
export function minorToInput(amountMinor: number, exponent = 2): string {
  const divisor = 10 ** exponent;
  const intPart = Math.floor(amountMinor / divisor);
  const frac = amountMinor % divisor;
  return exponent === 0
    ? String(intPart)
    : `${intPart}.${String(frac).padStart(exponent, "0")}`;
}
