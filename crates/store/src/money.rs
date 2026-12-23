//! Money rendering. Amounts are integer `amount_minor`, never floats.

use crate::constants::{DECIMAL_BASE, DISPLAY_MINUS_SIGN, THOUSANDS_GROUP_SIZE};

pub(crate) fn render_decimal(amount_minor: u64, exponent: u32) -> String {
    let (int_part, frac_part) = match DECIMAL_BASE.checked_pow(exponent) {
        Some(divisor) => (
            amount_minor.checked_div(divisor).unwrap_or_default(),
            amount_minor.checked_rem(divisor).unwrap_or(amount_minor),
        ),
        None => (0, amount_minor),
    };
    let grouped = group_thousands(int_part);
    if exponent == 0 {
        grouped
    } else {
        format!("{grouped}.{frac_part:0width$}", width = exponent as usize)
    }
}

/// Render with a currency symbol prefix, e.g. `"₱123.45"`; a negative amount reads `"−₱123.45"`.
pub fn render_with_symbol(amount_minor: i64, exponent: u32, symbol: &str) -> String {
    let sign = if amount_minor < 0 { DISPLAY_MINUS_SIGN.to_string() } else { String::new() };
    format!("{sign}{symbol}{}", render_decimal(amount_minor.unsigned_abs(), exponent))
}

fn group_thousands(amount: u64) -> String {
    let digits = amount.to_string();
    let len = digits.len();
    let mut out = String::with_capacity(len.saturating_add(len / THOUSANDS_GROUP_SIZE));
    for (position, ch) in digits.chars().enumerate() {
        if position > 0 && len.saturating_sub(position).is_multiple_of(THOUSANDS_GROUP_SIZE) {
            out.push(',');
        }
        out.push(ch);
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn renders_basic_amount() {
        assert_eq!(render_decimal(12345, 2), "123.45");
    }

    #[test]
    fn renders_with_peso_symbol() {
        assert_eq!(render_with_symbol(12345, 2, "₱"), "₱123.45");
    }

    #[test]
    fn groups_thousands() {
        assert_eq!(render_decimal(1234567, 2), "12,345.67");
        assert_eq!(render_decimal(100000000, 2), "1,000,000.00");
    }

    #[test]
    fn pads_the_fraction() {
        assert_eq!(render_decimal(5, 2), "0.05");
        assert_eq!(render_decimal(0, 2), "0.00");
        assert_eq!(render_decimal(99, 2), "0.99");
    }

    #[test]
    fn zero_exponent_has_no_point() {
        assert_eq!(render_decimal(100, 0), "100");
    }

    #[test]
    fn an_exponent_beyond_u64_keeps_every_digit_in_the_fraction() {
        assert_eq!(render_decimal(5, 64), format!("0.{}5", "0".repeat(63)));
        assert_eq!(render_decimal(u64::MAX, 20), "0.18446744073709551615");
    }
}
