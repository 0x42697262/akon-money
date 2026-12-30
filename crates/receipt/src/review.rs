//! The review's live sums (decisions 13 and 19): the included rows' total in the page's currency
//! and the reconciliation against a printed total. Money stays in minor units and every sum is
//! checked; a row in another currency is counted apart, never added in.

/// One included row as the review holds it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Amount {
    pub amount_minor: i64,
    pub currency_code: String,
}

/// What the review header, the reconciliation line and the save button show.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Totals {
    /// Every row passed in, whatever its currency.
    pub count: u32,
    /// The sum of the rows in the page's currency; `None` when it does not fit in an `i64`.
    pub sum_minor: Option<i64>,
    /// Rows in another currency (an edited row), not in `sum_minor`.
    pub other_currency_rows: u32,
    /// `sum_minor` minus the printed total, when a total was printed and the sum fits.
    pub difference_minor: Option<i64>,
    /// The rows add up to the printed total exactly, with no row in another currency.
    pub matches_total: bool,
}

/// The totals of `rows` for a page in `currency_code` with an optional printed total.
pub fn totals(rows: &[Amount], currency_code: &str, printed_total_minor: Option<i64>) -> Totals {
    let mut sum: Option<i64> = Some(0);
    let mut others: u32 = 0;
    for row in rows {
        if row.currency_code.eq_ignore_ascii_case(currency_code) {
            sum = sum.and_then(|total| total.checked_add(row.amount_minor));
        } else {
            others = others.saturating_add(1);
        }
    }
    let difference = printed_total_minor.and_then(|total| sum.and_then(|value| value.checked_sub(total)));
    Totals {
        count: u32::try_from(rows.len()).unwrap_or(u32::MAX),
        sum_minor: sum,
        other_currency_rows: others,
        difference_minor: difference,
        matches_total: difference == Some(0) && others == 0,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn php(amount_minor: i64) -> Amount {
        Amount { amount_minor, currency_code: "PHP".into() }
    }

    #[test]
    fn rows_add_up_and_reconcile_with_the_printed_total() {
        let rows = [php(39_000), php(24_500), php(10_000)];
        let totals = totals(&rows, "PHP", Some(73_500));
        assert_eq!(totals.count, 3);
        assert_eq!(totals.sum_minor, Some(73_500));
        assert_eq!(totals.difference_minor, Some(0));
        assert!(totals.matches_total);
    }

    #[test]
    fn a_difference_is_signed_rows_minus_total() {
        let totals = totals(&[php(123_400)], "PHP", Some(121_400));
        assert_eq!(totals.difference_minor, Some(2_000));
        assert!(!totals.matches_total);
        let under = super::totals(&[php(100_000)], "PHP", Some(121_400));
        assert_eq!(under.difference_minor, Some(-21_400));
    }

    #[test]
    fn without_a_printed_total_there_is_no_difference() {
        let totals = totals(&[php(5_000), php(7_000)], "PHP", None);
        assert_eq!(totals.sum_minor, Some(12_000));
        assert_eq!(totals.difference_minor, None);
        assert!(!totals.matches_total);
    }

    #[test]
    fn a_row_in_another_currency_is_counted_but_never_added() {
        let rows = [php(10_000), Amount { amount_minor: 2_000, currency_code: "USD".into() }];
        let totals = totals(&rows, "php", Some(10_000));
        assert_eq!(totals.count, 2);
        assert_eq!(totals.sum_minor, Some(10_000));
        assert_eq!(totals.other_currency_rows, 1);
        assert_eq!(totals.difference_minor, Some(0));
        assert!(!totals.matches_total);
    }

    #[test]
    fn an_overflowing_sum_is_none_not_a_wrapped_value() {
        let totals = totals(&[php(i64::MAX), php(1)], "PHP", Some(1));
        assert_eq!(totals.sum_minor, None);
        assert_eq!(totals.difference_minor, None);
        assert!(!totals.matches_total);
    }

    #[test]
    fn no_rows_sum_to_zero() {
        let totals = totals(&[], "PHP", Some(0));
        assert_eq!((totals.count, totals.sum_minor), (0, Some(0)));
        assert!(totals.matches_total);
    }
}
