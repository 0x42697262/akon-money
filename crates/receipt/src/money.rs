//! Amounts read straight from OCR text into integer minor units, and the short amount format of
//! the quantity note ("₱195", "₱95.50"). No floats.

use std::sync::LazyLock;

use crate::pattern::{alt, cap, chars, lit, one, opt, plus, rep, seq, space, Found, Pat};

/// The decimals a printed amount has (`1,234.50`); the token is then scaled to the currency's
/// exponent.
pub const PRINTED_DECIMALS: u32 = 2;
const DECIMAL_BASE: i64 = 10;
const THOUSANDS_GROUP: usize = 3;

/// One amount in a text, in minor units of the currency, and where it sits (in chars).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct MoneyToken {
    pub minor: i64,
    pub start: usize,
    pub end: usize,
}

fn not_number_char(ch: char) -> bool {
    ch.is_ascii_digit() || ch == '.' || ch == ','
}

fn digit(ch: char) -> bool {
    ch.is_ascii_digit()
}

fn decimal_point(ch: char) -> bool {
    ch == '.' || ch == ','
}

const SIGN_GROUP: usize = 1;
const WHOLE_GROUP: usize = 2;
const CENTS_GROUP: usize = 3;
const CLOSE_GROUP: usize = 4;

/// `(?<![\d.,])(?:₱|PHP|P)?\s?(-|\()?(\d{1,3}(?:,\d{3})+|\d+)[.,](\d{2})(\)|-)?(?!\d)`
/// (research-ocr.md §5.4): a leading or trailing minus, or parentheses, make it negative.
static MONEY: LazyLock<Pat> = LazyLock::new(|| {
    seq([
        Pat::NotPrev(not_number_char),
        opt(alt([lit("₱"), lit("PHP"), lit("P")])),
        opt(one(space)),
        opt(cap(SIGN_GROUP, alt([lit("-"), lit("(")]))),
        cap(
            WHOLE_GROUP,
            alt([seq([rep(one(digit), 1, 3), plus(seq([lit(","), rep(one(digit), 3, 3)]))]), plus(one(digit))]),
        ),
        one(decimal_point),
        cap(CENTS_GROUP, rep(one(digit), 2, 2)),
        opt(cap(CLOSE_GROUP, alt([lit(")"), lit("-")]))),
        Pat::NotNext(digit),
    ])
});

fn value_of(text: &[char], found: &Found, exponent: u32) -> Option<i64> {
    let whole: String = found.text(text, WHOLE_GROUP)?.chars().filter(char::is_ascii_digit).collect();
    let cents: i64 = found.text(text, CENTS_GROUP)?.parse().ok()?;
    let hundredths =
        whole.parse::<i64>().ok()?.checked_mul(DECIMAL_BASE.checked_pow(PRINTED_DECIMALS)?)?.checked_add(cents)?;
    let minor = rescale(hundredths, exponent)?;
    let negative = found.group(SIGN_GROUP).is_some() || found.group(CLOSE_GROUP).is_some();
    if negative {
        minor.checked_neg()
    } else {
        Some(minor)
    }
}

/// Hundredths to minor units of a currency with `exponent` decimals; `None` when the amount has
/// a fraction the currency cannot hold or does not fit.
pub fn rescale(hundredths: i64, exponent: u32) -> Option<i64> {
    match exponent.cmp(&PRINTED_DECIMALS) {
        std::cmp::Ordering::Equal => Some(hundredths),
        std::cmp::Ordering::Greater => {
            hundredths.checked_mul(DECIMAL_BASE.checked_pow(exponent.checked_sub(PRINTED_DECIMALS)?)?)
        }
        std::cmp::Ordering::Less => {
            let divisor = DECIMAL_BASE.checked_pow(PRINTED_DECIMALS.checked_sub(exponent)?)?;
            (hundredths.checked_rem(divisor)? == 0).then(|| hundredths.checked_div(divisor)).flatten()
        }
    }
}

/// Every amount in `text`, left to right, in minor units of a currency with `exponent` decimals.
/// A token too large for `i64`, or with a fraction the currency cannot hold, is not an amount.
pub fn scan(text: &str, exponent: u32) -> Vec<MoneyToken> {
    let text = chars(text);
    scan_chars(&text, exponent)
}

pub(crate) fn scan_chars(text: &[char], exponent: u32) -> Vec<MoneyToken> {
    MONEY
        .all(text)
        .iter()
        .filter_map(|found| {
            value_of(text, found, exponent).map(|minor| MoneyToken { minor, start: found.start, end: found.end })
        })
        .collect()
}

/// `minor` with `symbol`, thousands grouped, the fraction left out when it is zero:
/// "₱195", "₱1,234", "₱95.50".
pub fn render_short(minor: i64, exponent: u32, symbol: &str) -> String {
    let sign = if minor < 0 { "-" } else { "" };
    let magnitude = minor.unsigned_abs();
    let divisor = 10_u64.checked_pow(exponent).unwrap_or(1);
    let whole = magnitude.checked_div(divisor).unwrap_or(magnitude);
    let fraction = magnitude.checked_rem(divisor).unwrap_or(0);
    let grouped = group_thousands(whole);
    if fraction == 0 {
        format!("{sign}{symbol}{grouped}")
    } else {
        format!("{sign}{symbol}{grouped}.{fraction:0width$}", width = exponent as usize)
    }
}

fn group_thousands(amount: u64) -> String {
    let digits = amount.to_string();
    let len = digits.len();
    let mut out = String::with_capacity(len.saturating_add(len / THOUSANDS_GROUP));
    for (position, ch) in digits.chars().enumerate() {
        if position > 0 && len.saturating_sub(position).is_multiple_of(THOUSANDS_GROUP) {
            out.push(',');
        }
        out.push(ch);
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn amounts(text: &str) -> Vec<i64> {
        scan(text, 2).iter().map(|token| token.minor).collect()
    }

    #[test]
    fn reads_philippine_amount_forms_to_centavos() {
        assert_eq!(amounts("1,126.55"), [112_655]);
        assert_eq!(amounts("₱1,234.50"), [123_450]);
        assert_eq!(amounts("PHP 99.00"), [9_900]);
        assert_eq!(amounts("P1,000,000.00"), [100_000_000]);
        assert_eq!(amounts("1234.50"), [123_450]);
        assert_eq!(amounts("12,50"), [1_250]);
        assert_eq!(amounts("1,234,56"), [123_456]);
    }

    #[test]
    fn reads_minus_signs_and_parentheses_as_negative() {
        assert_eq!(amounts("-20.00"), [-2_000]);
        assert_eq!(amounts("(20.00)"), [-2_000]);
        assert_eq!(amounts("20.00-"), [-2_000]);
    }

    #[test]
    fn leaves_out_numbers_that_are_not_amounts() {
        assert!(amounts("123.456").is_empty());
        assert!(amounts("1.234.50").is_empty());
        assert!(amounts("TIN 123-456-789-000").is_empty());
        assert!(amounts("12:30 PM").is_empty());
        assert!(amounts("Qty 2").is_empty());
        assert!(amounts("99999999999999999999.00").is_empty());
    }

    #[test]
    fn finds_every_amount_on_a_line_with_its_position() {
        let tokens = scan("2 @ 95.50   191.00", 2);
        assert_eq!(tokens.iter().map(|token| token.minor).collect::<Vec<_>>(), [9_550, 19_100]);
        assert_eq!((tokens[0].start, tokens[0].end), (3, 9));
    }

    #[test]
    fn scales_to_the_currency_exponent() {
        assert_eq!(scan("1,200.00", 0)[0].minor, 1_200);
        assert!(scan("12.50", 0).is_empty());
        assert_eq!(scan("1.25", 3)[0].minor, 1_250);
    }

    #[test]
    fn renders_the_short_quantity_amount() {
        assert_eq!(render_short(19_500, 2, "₱"), "₱195");
        assert_eq!(render_short(9_550, 2, "₱"), "₱95.50");
        assert_eq!(render_short(123_400, 2, "₱"), "₱1,234");
        assert_eq!(render_short(1_200, 0, "¥"), "¥1,200");
    }
}
