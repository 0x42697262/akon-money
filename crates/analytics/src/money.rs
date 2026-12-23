//! Report money in integer minor units, and the one rule that rounds a derived value to them.

use crate::constants::{DECIMAL_BASE, DECIMAL_BASE_EXACT, HALF_DENOMINATOR};
use crate::input::Expense;

/// Exponent of a report that has no rows to take one from.
pub const DEFAULT_EXPONENT: u32 = 2;

/// The one rounding rule for report money: a value in minor units rounds to the nearest
/// integer and a half rounds away from zero, like the store's `round_to_minor`. A value
/// outside `i64` saturates and NaN becomes 0.
pub fn round_minor(value: f64) -> i64 {
    value.round() as i64
}

/// `10^exponent`: how many minor units make one major unit.
pub fn minor_scale(exponent: u32) -> f64 {
    DECIMAL_BASE.powi(exponent as i32)
}

/// A major-unit value in minor units: its shortest decimal form shifted by `exponent`,
/// then rounded by [`round_minor`]'s rule, so `1.005` at exponent 2 is 101.
pub fn major_to_minor(major: f64, exponent: u32) -> i64 {
    if !major.is_finite() {
        return round_minor(major);
    }
    let scientific = format!("{:e}", major.abs());
    let (mantissa, power) = scientific.split_once('e').unwrap_or((&scientific, "0"));
    let (whole, fraction) = mantissa.split_once('.').unwrap_or((mantissa, ""));
    let (Ok(digits), Ok(power)) = (format!("{whole}{fraction}").parse::<i128>(), power.parse::<i64>()) else {
        return round_minor(major * minor_scale(exponent));
    };
    let shift = power + i64::from(exponent) - fraction.len() as i64;
    let magnitude = shifted(digits, shift);
    saturate(if major < 0.0 { -magnitude } else { magnitude })
}

fn power_of_ten(power: u64) -> Option<i128> {
    u32::try_from(power).ok().and_then(|power| DECIMAL_BASE_EXACT.checked_pow(power))
}

fn shifted(digits: i128, shift: i64) -> i128 {
    if shift >= 0 {
        return power_of_ten(shift.unsigned_abs())
            .and_then(|scale| digits.checked_mul(scale))
            .unwrap_or(i128::MAX);
    }
    let Some(divisor) = power_of_ten(shift.unsigned_abs()) else {
        return 0;
    };
    let quotient = digits / divisor;
    if (digits % divisor) * HALF_DENOMINATOR >= divisor {
        quotient + 1
    } else {
        quotient
    }
}

fn saturate(value: i128) -> i64 {
    i64::try_from(value).unwrap_or(if value < 0 { i64::MIN } else { i64::MAX })
}

/// A minor amount in major units, for the engines that still compute in major units.
pub fn minor_to_major(minor: i64, exponent: u32) -> f64 {
    minor as f64 / minor_scale(exponent)
}

/// The sum of minor amounts; a sum outside `i64` saturates instead of wrapping.
pub fn total_minor(values: impl IntoIterator<Item = i64>) -> i64 {
    values.into_iter().fold(0, i64::saturating_add)
}

/// The exponent of an expense's main-currency amount.
pub fn exponent_of(expense: &Expense) -> u32 {
    expense.main_currency_exponent.unwrap_or(expense.currency_exponent)
}

/// The exponent a report over `records` is written in: the finest one among the rows that
/// count a non-zero amount, so no row loses digits and a row that counts as 0 (one left in an
/// older main currency) cannot set it.
pub fn report_exponent(records: &[Expense]) -> u32 {
    records
        .iter()
        .filter(|expense| expense.main_amount_minor.unwrap_or(expense.amount_minor) != 0)
        .map(exponent_of)
        .max()
        .unwrap_or(DEFAULT_EXPONENT)
}

/// An expense's main-currency amount in minor units at `exponent`.
pub fn minor_amount(expense: &Expense, exponent: u32) -> i64 {
    let minor = i128::from(expense.main_amount_minor.unwrap_or(expense.amount_minor));
    let shift = i64::from(exponent) - i64::from(exponent_of(expense));
    saturate(shifted(minor, shift))
}

#[cfg(test)]
mod tests {
    use crate::input::Expense;
    use crate::money::{major_to_minor, minor_amount, minor_to_major, report_exponent, round_minor, DEFAULT_EXPONENT};

    fn expense(amount_minor: u64, currency_exponent: u32, main: Option<(u64, u32)>) -> Expense {
        Expense {
            id: 1,
            amount_minor,
            currency_exponent,
            spent_at: "2026-11-14".into(),
            tags: vec![],
            main_amount_minor: main.map(|(minor, _)| minor),
            main_currency_exponent: main.map(|(_, exponent)| exponent),
        }
    }

    #[test]
    fn halves_round_away_from_zero() {
        assert_eq!(round_minor(2.5), 3);
        assert_eq!(round_minor(-2.5), -3);
        assert_eq!(round_minor(2.499_999), 2);
        assert_eq!(round_minor(12_345.5), 12_346);
        assert_eq!(round_minor(-0.4), 0);
    }

    #[test]
    fn values_outside_the_range_saturate_and_nan_is_zero() {
        assert_eq!(round_minor(f64::MAX), i64::MAX);
        assert_eq!(round_minor(f64::NEG_INFINITY), i64::MIN);
        assert_eq!(round_minor(f64::NAN), 0);
    }

    #[test]
    fn major_values_round_from_their_decimal_form() {
        assert_eq!(major_to_minor(1.005, 2), 101);
        assert_eq!(major_to_minor(123.455, 2), 12_346);
        assert_eq!(major_to_minor(-0.015, 2), -2);
        assert_eq!(major_to_minor(20.0, 2), 2_000);
        assert_eq!(major_to_minor(1_276.26, 2), 127_626);
        assert_eq!(major_to_minor(0.1 + 0.2, 2), 30);
        assert_eq!(major_to_minor(1_234.5, 0), 1_235);
        assert_eq!(major_to_minor(0.000_4, 3), 0);
        assert_eq!(major_to_minor(0.000_5, 3), 1);
        assert_eq!(major_to_minor(0.0, 2), 0);
    }

    #[test]
    fn major_values_outside_the_range_saturate_and_nan_is_zero() {
        assert_eq!(major_to_minor(1e20, 2), i64::MAX);
        assert_eq!(major_to_minor(-1e300, 2), i64::MIN);
        assert_eq!(major_to_minor(f64::INFINITY, 2), i64::MAX);
        assert_eq!(major_to_minor(f64::NAN, 2), 0);
        assert_eq!(major_to_minor(1e-300, 2), 0);
    }

    #[test]
    fn minor_amounts_come_back_from_major_units() {
        assert_eq!(minor_to_major(127_626, 2), 1_276.26);
        assert_eq!(minor_to_major(1_500, 0), 1_500.0);
        assert_eq!(major_to_minor(minor_to_major(-1_005, 3), 3), -1_005);
    }

    #[test]
    fn amounts_use_the_main_currency_value_when_present() {
        assert_eq!(minor_amount(&expense(2_000, 2, Some((127_626, 2))), 2), 127_626);
        assert_eq!(minor_amount(&expense(2_000, 2, None), 2), 2_000);
    }

    #[test]
    fn amounts_move_exactly_to_a_finer_exponent() {
        assert_eq!(minor_amount(&expense(1_500, 0, None), 2), 150_000);
        assert_eq!(minor_amount(&expense(u64::MAX, 0, None), 2), i64::MAX);
    }

    #[test]
    fn amounts_round_to_a_coarser_exponent() {
        assert_eq!(minor_amount(&expense(1_250, 2, None), 0), 13);
        assert_eq!(minor_amount(&expense(1_249, 2, None), 0), 12);
    }

    #[test]
    fn a_report_uses_the_finest_exponent_of_its_rows() {
        let rows = [expense(100, 0, Some((100, 0))), expense(100, 2, None), expense(100, 2, Some((100, 3)))];
        assert_eq!(report_exponent(&rows), 3);
        assert_eq!(report_exponent(&[]), DEFAULT_EXPONENT);
    }

    #[test]
    fn a_row_that_counts_as_zero_has_no_say_in_the_report_exponent() {
        let yen = expense(2_500, 0, Some((2_500, 0)));
        let skipped = expense(0, 2, Some((0, 2)));
        assert_eq!(report_exponent(&[yen.clone(), skipped.clone()]), 0);
        assert_eq!(report_exponent(&[skipped.clone(), yen]), 0);
        assert_eq!(report_exponent(&[skipped]), DEFAULT_EXPONENT);
    }
}
