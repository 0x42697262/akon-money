import { describe, expect, it } from "vitest";
import {
  amountOf,
  asLocal,
  formatBytes,
  fullDate,
  isoDay,
  longDate,
  minorToInput,
  money,
  monthShort,
  monthTitle,
  pct,
  pesoToMinor,
  signedPct,
} from "../format";

describe("money & percent", () => {
  it("money rounds to whole pesos with grouping", () => {
    expect(money(0)).toBe("₱0");
    expect(money(1234.56)).toBe("₱1,235");
    expect(money(999999.4)).toBe("₱999,999");
  });

  it("pct defaults to one decimal", () => {
    expect(pct(12.345)).toBe("12.3%");
    expect(pct(12.345, 0)).toBe("12%");
  });

  it("signedPct prefixes positives", () => {
    expect(signedPct(3.21)).toBe("+3.2%");
    expect(signedPct(-3.21)).toBe("-3.2%");
    expect(signedPct(0)).toBe("+0.0%");
  });
});

describe("date formatting", () => {
  it("asLocal parses YYYY-MM-DD as a local date (no TZ shift)", () => {
    const d = asLocal("2026-01-05");
    expect(d.getFullYear()).toBe(2026);
    expect(d.getMonth()).toBe(0);
    expect(d.getDate()).toBe(5);
  });

  // Locale-independent: compare against the same Intl call so the tests pass
  // on any runner locale while still catching month/day parsing regressions.
  it("fullDate matches Intl short-month output", () => {
    expect(fullDate("2026-01-05")).toBe(
      new Date(2026, 0, 5).toLocaleDateString(undefined, {
        month: "short",
        day: "numeric",
        year: "numeric",
      })
    );
  });

  it("longDate includes the weekday", () => {
    expect(longDate("2026-01-05")).toBe(
      new Date(2026, 0, 5).toLocaleDateString(undefined, {
        weekday: "short",
        month: "short",
        day: "numeric",
        year: "numeric",
      })
    );
  });

  it("monthShort marks Januarys with the year", () => {
    const jan = new Date(2026, 0, 1).toLocaleDateString(undefined, { month: "short" });
    const jul = new Date(2026, 6, 1).toLocaleDateString(undefined, { month: "short" });
    expect(monthShort("2026-01")).toBe(`${jan} '26`);
    expect(monthShort("2026-07")).toBe(jul);
  });

  it("monthTitle spells out month and year", () => {
    expect(monthTitle("2026-07")).toBe(
      new Date(2026, 6, 1).toLocaleDateString(undefined, { month: "long", year: "numeric" })
    );
  });

  it("isoDay renders a local YYYY-MM-DD", () => {
    expect(isoDay(new Date(2026, 0, 5))).toBe("2026-01-05");
    expect(isoDay(new Date(2026, 11, 31))).toBe("2026-12-31");
  });
});

describe("formatBytes", () => {
  it("scales through B/KB/MB", () => {
    expect(formatBytes(0)).toBe("0 B");
    expect(formatBytes(1023)).toBe("1023 B");
    expect(formatBytes(1536)).toBe("1.5 KB");
    expect(formatBytes(2 * 1024 * 1024)).toBe("2.00 MB");
  });
});

describe("amount parsing (mirrors store money rules)", () => {
  it("pesoToMinor parses user input into minor units", () => {
    expect(pesoToMinor("123.45")).toBe(12345);
    expect(pesoToMinor("₱1,234.5")).toBe(123450);
    expect(pesoToMinor("0.05")).toBe(5);
    expect(pesoToMinor("")).toBe(0);
    expect(pesoToMinor("abc")).toBe(0);
    // extra decimals are truncated, not rounded
    expect(pesoToMinor("1.999")).toBe(199);
  });

  it("minorToInput renders a plain decimal", () => {
    expect(minorToInput(12345)).toBe("123.45");
    expect(minorToInput(5)).toBe("0.05");
    expect(minorToInput(100, 0)).toBe("100");
  });

  it("pesoToMinor and minorToInput round-trip", () => {
    for (const minor of [1, 99, 100, 12345, 1000000]) {
      expect(pesoToMinor(minorToInput(minor))).toBe(minor);
    }
  });

  it("amountOf converts a record to major units", () => {
    expect(amountOf({ amount_minor: 12345, currency_exponent: 2 })).toBe(123.45);
    expect(amountOf({ amount_minor: 100, currency_exponent: 0 })).toBe(100);
  });
});
