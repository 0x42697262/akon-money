//! Money rendering. Amounts are integer `amount_minor` — never floats.
//! This app is PHP-only for now (exponent 2, symbol ₱).

use crate::constants::THOUSANDS_GROUP_SIZE;

/// Render `amount_minor` at `exponent` decimal places, with thousands grouping
/// and no currency symbol.
///
/// `(12345, 2)` → `"123.45"`, `(1234567, 2)` → `"12,345.67"`, `(100, 0)` → `"100"`.
pub(crate) fn render_decimal(amount_minor: u64, exponent: u32) -> String {
    let divisor = 10u64.pow(exponent);
    let int_part = amount_minor / divisor;
    let frac_part = amount_minor % divisor;
    let grouped = group_thousands(int_part);
    if exponent == 0 {
        grouped
    } else {
        format!("{grouped}.{frac_part:0width$}", width = exponent as usize)
    }
}

/// Render with a currency symbol prefix, e.g. `"₱123.45"`.
pub fn render_with_symbol(amount_minor: u64, exponent: u32, symbol: &str) -> String {
    format!("{symbol}{}", render_decimal(amount_minor, exponent))
}

/// Insert a comma every three digits from the right.
fn group_thousands(n: u64) -> String {
    let s = n.to_string();
    let len = s.len();
    let mut out = String::with_capacity(len + len / THOUSANDS_GROUP_SIZE);
    for (i, ch) in s.chars().enumerate() {
        if i > 0 && (len - i) % THOUSANDS_GROUP_SIZE == 0 {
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
}
