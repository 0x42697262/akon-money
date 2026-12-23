use std::cmp::Ordering;

const HALF: f64 = 0.5;
const EXACT_DIGITS: usize = 1_100;
const THOUSANDS_GROUP: usize = 3;

pub fn js_round(value: f64) -> f64 {
    let floor = value.floor();
    if value - floor >= HALF {
        floor + 1.0
    } else {
        floor
    }
}

pub fn to_fixed(value: f64, digits: usize) -> String {
    let value = if value == 0.0 { 0.0 } else { value };
    let exact = format!("{:.*}", EXACT_DIGITS, value.abs());
    let point = exact.find('.').unwrap_or(exact.len());
    let tail = exact.get((point + 1 + digits).min(exact.len())..).unwrap_or_default();
    let is_tie = tail.strip_prefix('5').is_some_and(|rest| rest.bytes().all(|byte| byte == b'0'));
    let magnitude = if is_tie {
        let scale = 10f64.powi(digits as i32);
        let truncated = format!("{:.*}", digits + 1, value.abs());
        let kept: f64 =
            truncated.get(..truncated.len().saturating_sub(1)).unwrap_or_default().parse().unwrap_or_default();
        format!("{:.*}", digits, kept + 1.0 / scale)
    } else {
        format!("{:.*}", digits, value.abs())
    };
    if value < 0.0 {
        format!("-{magnitude}")
    } else {
        magnitude
    }
}

pub fn group_thousands(value: f64) -> String {
    let digits = format!("{:.0}", value.abs());
    let mut grouped = String::new();
    for (position, digit) in digits.chars().enumerate() {
        if position > 0 && (digits.len() - position) % THOUSANDS_GROUP == 0 {
            grouped.push(',');
        }
        grouped.push(digit);
    }
    if value < 0.0 {
        format!("-{grouped}")
    } else {
        grouped
    }
}

pub fn locale_compare(left: &str, right: &str) -> Ordering {
    left.to_lowercase().cmp(&right.to_lowercase()).then_with(|| right.cmp(left))
}

#[cfg(test)]
mod tests {
    use std::cmp::Ordering;

    use crate::extended::js::{group_thousands, js_round, locale_compare, to_fixed};

    #[test]
    fn round_goes_half_up_like_math_round() {
        assert_eq!(js_round(2.5), 3.0);
        assert_eq!(js_round(-2.5), -2.0);
        assert_eq!(js_round(2.49), 2.0);
    }

    #[test]
    fn to_fixed_breaks_exact_ties_upward_and_rounds_the_rest_to_nearest() {
        assert_eq!(to_fixed(2.5, 0), "3");
        assert_eq!(to_fixed(0.25, 1), "0.3");
        assert_eq!(to_fixed(1.005, 2), "1.00");
        assert_eq!(to_fixed(40.816, 0), "41");
        assert_eq!(to_fixed(-0.0, 0), "0");
        assert_eq!(to_fixed(-2.5, 0), "-3");
        assert_eq!(to_fixed(1.15, 1), "1.1");
    }

    #[test]
    fn thousands_are_grouped_with_commas() {
        assert_eq!(group_thousands(105_166.0), "105,166");
        assert_eq!(group_thousands(999.0), "999");
        assert_eq!(group_thousands(1_234_567.0), "1,234,567");
    }

    #[test]
    fn locale_compare_ignores_case_first() {
        assert_eq!(locale_compare("apple", "Banana"), Ordering::Less);
        assert_eq!(locale_compare("a", "A"), Ordering::Less);
    }
}
