// Peso parsing/formatting for amount input fields on the JS side.
// Money is always integer minor units; never floats in storage.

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
