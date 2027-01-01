//! Each row's currency (ADR 0032, decisions 53 and 54), once the rows are made: one evidence
//! model for the whole page.
//!
//! - **Main evidence**: a main-currency mark, code or word next to an amount (₱, PHP, Php, peso; a
//!   pair's main side included) or a declared main currency. **Foreign evidence**: every foreign
//!   currency named anywhere on the page (rows, totals, unit-price columns, a declaration).
//! - A row with a mark next to its own amount is in that currency (`Line`); `¥` is the yuan on a
//!   page that prints `元` or `RMB`, or `¥` with cents anywhere (the yen has no minor unit).
//! - A row without one takes the declared currency (`Page`); else, with main evidence, the main
//!   currency; else the one foreign currency the page names (`Rows`: sure only when the rows add
//!   up to a printed total marked with it, amber otherwise); else with several foreign
//!   currencies, the main currency, amber; else the main currency.
//! - A bare `$` is the declared or the one named dollar, else the user's most used dollar,
//!   amber.
//!
//! A row in a currency with another exponent is rescaled exactly (`¥1,200` read as `120000`
//! hundredths is `1200` yen). An amount its currency cannot hold keeps the main currency's units,
//! unchecked with `FractionNotHeld`. The page's own amounts (totals, charges, lines) follow the
//! page's currency the same way, or all stay in the main one.

use crate::currency::{is_dollar, lookup, Mark, Names, RowCurrency, Source, DEFAULT_DOLLAR};
use crate::note::{quantity_part, row_note};
use crate::parse::{Info, LineReason, Options, Parse, Row, RowFlag};
use crate::rows::Row as VisualRow;

const DECIMAL_BASE: i64 = 10;

/// `minor` in minor units of `from` decimals, in minor units of `to` decimals; `None` when a
/// fraction would be lost or it does not fit.
pub(crate) fn rescale_between(minor: i64, from: u32, to: u32) -> Option<i64> {
    match to.cmp(&from) {
        std::cmp::Ordering::Equal => Some(minor),
        std::cmp::Ordering::Greater => minor.checked_mul(DECIMAL_BASE.checked_pow(to.checked_sub(from)?)?),
        std::cmp::Ordering::Less => {
            let divisor = DECIMAL_BASE.checked_pow(from.checked_sub(to)?)?;
            (minor.checked_rem(divisor)? == 0).then(|| minor.checked_div(divisor)).flatten()
        }
    }
}

/// The page's own declared currency ("Prices in SGD", "Amount (USD)"), when exactly one.
fn declared(rows: &[VisualRow], infos: &[Info]) -> Option<&'static str> {
    let mut found: Vec<&'static str> = rows
        .iter()
        .zip(infos)
        .filter(|(_, info)| info.amounts.is_empty() && info.set_aside.is_empty())
        .filter_map(|(row, _)| crate::currency::declared(&row.text()))
        .collect();
    found.dedup();
    match found.as_slice() {
        [one] => Some(*one),
        _ => None,
    }
}

/// Main-currency evidence (rule 1): a main-currency mark, code or word next to an amount (a
/// pair's main side included) or a declared main currency.
pub(crate) fn main_evidence(rows: &[VisualRow], infos: &[Info], main: &str) -> bool {
    let marked = infos
        .iter()
        .flat_map(|info| info.amounts.iter())
        .any(|amount| amount.mark.and_then(|mark| mark.code(false)) == Some(main));
    let paired =
        infos.iter().flat_map(|info| info.set_aside.iter()).any(|(_, _, reason)| *reason == LineReason::Converted);
    marked || paired || declared(rows, infos) == Some(main)
}

/// What the page says about its currency: the evidence model of decision 53 (ADR 0032's table).
struct Page {
    /// The currency the page names.
    declared: Option<&'static str>,
    /// Main-currency evidence anywhere on the page.
    main_seen: bool,
    /// Every foreign currency named on the page (rows, totals, unit-price columns).
    foreign: Vec<&'static str>,
    /// Some amounts are marked only with a bare `$`, none with a currency.
    only_dollars: bool,
    /// The included rows add up to a printed total marked with the one foreign currency.
    reconciled: bool,
    yuan: bool,
    dollar: String,
    main: String,
}

impl Page {
    fn read(rows: &[VisualRow], infos: &[Info], parsed: &Parse, options: &Options) -> Self {
        let text = rows.iter().map(VisualRow::text).collect::<Vec<_>>().join(" ");
        let amounts = || infos.iter().flat_map(|info| info.amounts.iter());
        let yen_cents = amounts().any(|amount| {
            amount.mark.is_some_and(|mark| mark.names == Names::Yen)
                && rescale_between(amount.minor, options.exponent, 0).is_none()
        });
        let yuan = crate::currency::yuan_sign(&text) || yen_cents;
        let main = options.currency.as_str();
        let declared = declared(rows, infos);
        let mut foreign: Vec<&'static str> = amounts()
            .filter_map(|amount| amount.mark.and_then(|mark| mark.code(yuan)))
            .chain(declared)
            .filter(|code| *code != main)
            .collect();
        foreign.sort_unstable();
        foreign.dedup();
        let main_seen = main_evidence(rows, infos, main);
        let dollars = amounts().any(|amount| amount.mark.is_some_and(|mark| mark.names == Names::Dollar));
        let total = parsed.reconciliation.total_minor.filter(|_| parsed.reconciliation.rows_match_total);
        let reconciled = match (foreign.as_slice(), total) {
            ([code], Some(total)) => amounts()
                .any(|amount| amount.minor == total && amount.mark.and_then(|mark| mark.code(yuan)) == Some(*code)),
            _ => false,
        };
        let dollar = if is_dollar(&options.dollar) { options.dollar.clone() } else { DEFAULT_DOLLAR.to_string() };
        Self {
            declared,
            main_seen,
            only_dollars: foreign.is_empty() && dollars && !main_seen,
            foreign,
            reconciled,
            yuan,
            dollar,
            main: options.currency.clone(),
        }
    }

    /// The one foreign currency the page names, on a page without main-currency evidence.
    fn inherited(&self) -> Option<&'static str> {
        match self.foreign.as_slice() {
            [one] if !self.main_seen => Some(*one),
            _ => None,
        }
    }

    /// The currency of an unmarked amount and whether it is a guess (rule 2).
    fn unmarked(&self) -> (String, Source, bool) {
        if let Some(code) = self.declared {
            (code.to_string(), Source::Page, false)
        } else if self.main_seen {
            (self.main.clone(), Source::Main, false)
        } else if let Some(code) = self.inherited() {
            (code.to_string(), Source::Rows, !self.reconciled)
        } else if self.foreign.len() > 1 {
            (self.main.clone(), Source::Main, true)
        } else if self.only_dollars {
            (self.dollar.clone(), Source::Dollar, true)
        } else {
            (self.main.clone(), Source::Main, false)
        }
    }

    /// The currency of an amount marked with a bare `$`.
    fn dollar(&self) -> (String, Source, bool) {
        match (self.declared, self.inherited()) {
            (Some(code), _) if is_dollar(code) => (code.to_string(), Source::Page, false),
            (_, Some(code)) if is_dollar(code) => (code.to_string(), Source::Rows, false),
            _ => (self.dollar.clone(), Source::Dollar, true),
        }
    }

    fn of(&self, mark: Option<Mark>) -> (String, Source, bool) {
        match mark {
            None => self.unmarked(),
            Some(mark) => match mark.code(self.yuan) {
                Some(code) => (code.to_string(), Source::Line, false),
                None => self.dollar(),
            },
        }
    }
}

/// A row whose printed decimals its currency cannot hold: unchecked, with the reason.
fn flag_unheld(row: &mut Row) {
    if !row.has(RowFlag::FractionNotHeld) {
        row.flags.push(RowFlag::FractionNotHeld);
    }
    row.included = false;
}

/// Gives every row its currency and the page its own, rescaling amounts between exponents. An
/// amount its currency cannot hold keeps the main currency's units, flagged and unchecked.
pub(crate) fn settle(parsed: &mut Parse, rows: &[VisualRow], infos: &[Info], options: &Options) {
    let page = Page::read(rows, infos, parsed, options);
    let from = options.exponent;
    for row in &mut parsed.rows {
        let (code, source, unsure) = page.of(row.mark);
        if row.inexact {
            flag_unheld(row);
        }
        let currency = lookup(&code).filter(|_| code != options.currency);
        let Some(currency) = currency else {
            row.currency = RowCurrency { code: options.currency.clone(), source, unsure };
            row.main_minor = None;
            row.main_candidate = false;
            continue;
        };
        let amount = rescale_between(row.amount_minor, from, currency.exponent);
        let unit = row.quantity.map(|quantity| rescale_between(quantity.unit_minor, from, currency.exponent));
        let (Some(amount), false) = (amount, unit.is_some_and(|unit| unit.is_none())) else {
            row.currency = RowCurrency::main(&options.currency);
            row.main_minor = None;
            row.main_candidate = false;
            flag_unheld(row);
            continue;
        };
        row.amount_minor = amount;
        if let (Some(quantity), Some(Some(unit))) = (row.quantity.as_mut(), unit) {
            quantity.unit_minor = unit;
            let part = quantity_part(quantity.milli, unit, currency.exponent, currency.symbol);
            row.note = row_note(&row.name, Some(&part));
        }
        row.currency = RowCurrency { code: currency.code.to_string(), source, unsure };
    }
    let (page_code, _, _) = page.unmarked();
    settle_page(parsed, &page_code, options);
}

/// The page's amounts in the page's currency, or all left in the main one.
fn settle_page(parsed: &mut Parse, code: &str, options: &Options) {
    let to = lookup(code).filter(|_| code != options.currency).map(|currency| currency.exponent);
    let from = options.exponent;
    let all_fit = to.is_none_or(|to| {
        let mut amounts = [
            parsed.subtotal_minor,
            parsed.service_minor,
            parsed.tax_minor,
            parsed.vat_minor,
            parsed.reconciliation.total_minor,
            parsed.reconciliation.cash_minus_change_minor,
        ]
        .into_iter()
        .flatten()
        .chain(parsed.discounts.iter().map(|discount| discount.amount_minor))
        .chain(parsed.lines.iter().map(|line| line.amount_minor));
        amounts.all(|minor| rescale_between(minor, from, to).is_some())
    });
    let (code, to) = match to {
        Some(to) if all_fit => (code.to_string(), to),
        _ => (options.currency.clone(), from),
    };
    let scale = |minor: &mut i64| {
        *minor = rescale_between(*minor, from, to).unwrap_or(*minor);
    };
    for value in [
        &mut parsed.subtotal_minor,
        &mut parsed.service_minor,
        &mut parsed.tax_minor,
        &mut parsed.vat_minor,
        &mut parsed.reconciliation.total_minor,
        &mut parsed.reconciliation.cash_minus_change_minor,
    ]
    .into_iter()
    .flatten()
    {
        scale(value);
    }
    parsed.discounts.iter_mut().for_each(|discount| scale(&mut discount.amount_minor));
    parsed.lines.iter_mut().for_each(|line| scale(&mut line.amount_minor));
    if let Some(confirmation) = parsed.confirmation.as_mut() {
        scale(&mut confirmation.amount_minor);
        confirmation.fee_minor.iter_mut().for_each(scale);
        confirmation.total_minor.iter_mut().for_each(scale);
    }
    let included_elsewhere = parsed.rows.iter().any(|row| row.included && row.currency.code != code);
    let sum = parsed
        .rows
        .iter()
        .filter(|row| row.included && row.currency.code == code)
        .try_fold(0_i64, |sum, row| sum.checked_add(row.amount_minor));
    parsed.reconciliation.rows_sum_minor = sum;
    if included_elsewhere {
        parsed.reconciliation.rows_match_total = false;
    } else if parsed.reconciliation.rows_match_total {
        parsed.reconciliation.rows_match_total = sum.is_some() && sum == parsed.reconciliation.total_minor;
    }
    parsed.currency = code;
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn amounts_rescale_exactly_between_exponents_or_not_at_all() {
        assert_eq!(rescale_between(120_000, 2, 0), Some(1_200));
        assert_eq!(rescale_between(120_050, 2, 0), None);
        assert_eq!(rescale_between(1_549, 2, 3), Some(15_490));
        assert_eq!(rescale_between(1_549, 2, 2), Some(1_549));
        assert_eq!(rescale_between(i64::MAX, 2, 3), None);
    }
}
