//! The review's live sums (decisions 13, 19 and 53): the included rows' total in the page's
//! currency and the reconciliation against a printed total, each currency's own sum, and the
//! main-currency total of rows already converted. Money stays in minor units and every sum is
//! checked; a row in another currency is never added into another currency's sum.

/// One included row as the review holds it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Amount {
    pub amount_minor: i64,
    pub currency_code: String,
    /// The row in the main currency (its conversion, done by the caller); `None` when it has no
    /// rate yet.
    pub main_minor: Option<i64>,
}

/// One currency's sum, in the order the rows first use it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CurrencySum {
    pub currency_code: String,
    /// `None` when it does not fit in an `i64`.
    pub sum_minor: Option<i64>,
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
    /// Each currency's own sum ("$15.49 + ₱245.00").
    pub by_currency: Vec<CurrencySum>,
    /// Every row in the main currency ("≈ ₱1,234.00"); `None` when a row has no main amount yet
    /// or the sum does not fit.
    pub main_minor: Option<i64>,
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
        by_currency: by_currency(rows),
        main_minor: rows.iter().try_fold(0_i64, |total, row| total.checked_add(row.main_minor?)),
    }
}

fn by_currency(rows: &[Amount]) -> Vec<CurrencySum> {
    let mut sums: Vec<CurrencySum> = Vec::new();
    for row in rows {
        match sums.iter_mut().find(|sum| sum.currency_code.eq_ignore_ascii_case(&row.currency_code)) {
            Some(sum) => sum.sum_minor = sum.sum_minor.and_then(|total| total.checked_add(row.amount_minor)),
            None => {
                sums.push(CurrencySum { currency_code: row.currency_code.clone(), sum_minor: Some(row.amount_minor) })
            }
        }
    }
    sums
}

#[cfg(test)]
mod tests {
    use super::*;

    fn php(amount_minor: i64) -> Amount {
        Amount { amount_minor, currency_code: "PHP".into(), main_minor: Some(amount_minor) }
    }

    fn foreign(amount_minor: i64, code: &str, main_minor: Option<i64>) -> Amount {
        Amount { amount_minor, currency_code: code.into(), main_minor }
    }

    fn sum(code: &str, sum_minor: i64) -> CurrencySum {
        CurrencySum { currency_code: code.into(), sum_minor: Some(sum_minor) }
    }

    #[test]
    fn each_currency_sums_apart_in_the_order_rows_first_use_it() {
        let rows = [php(24_500), foreign(1_549, "USD", Some(89_900)), php(14_900), foreign(1_200, "JPY", Some(44_640))];
        let totals = totals(&rows, "PHP", None);
        assert_eq!(totals.by_currency, [sum("PHP", 39_400), sum("USD", 1_549), sum("JPY", 1_200)]);
        assert_eq!(totals.main_minor, Some(173_940));
    }

    #[test]
    fn the_main_total_waits_for_every_rate() {
        let totals = totals(&[php(100), foreign(1_000, "USD", None)], "PHP", None);
        assert_eq!(totals.main_minor, None);
        assert_eq!(totals.by_currency, [sum("PHP", 100), sum("USD", 1_000)]);
        let overflow = super::totals(&[php(i64::MAX), php(1)], "PHP", None);
        assert_eq!(overflow.main_minor, None);
        assert_eq!(overflow.by_currency, [CurrencySum { currency_code: "PHP".into(), sum_minor: None }]);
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
        let rows = [php(10_000), foreign(2_000, "USD", None)];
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
