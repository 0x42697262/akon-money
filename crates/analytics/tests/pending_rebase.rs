//! §7.5, §19.1 C10: an expense whose main currency differs from the setting ("pending rebase") is
//! left out of every main-currency sum and counted, so two main currencies are never added. An
//! expense with `amount_minor <= 0` is never pending. The golden is computed by hand.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

mod common;

use std::fs;

use analytics::normalize::{settle, InMainCurrency};
use analytics::report::analyze;
use common::{assert_golden, expenses, fixtures_dir, report_money, zone};
use serde::{Deserialize, Serialize};

#[derive(Deserialize)]
struct Input {
    main_currency_code: String,
    expenses: Vec<InMainCurrency>,
}

#[derive(Serialize)]
struct Summary {
    pending_rebase: usize,
    total_outflows: i64,
    true_spending: i64,
}

fn fixture() -> Vec<InMainCurrency> {
    let path = fixtures_dir().join("synthetic-expenses.json");
    serde_json::from_str(&fs::read_to_string(path).unwrap()).unwrap()
}

fn input() -> Input {
    let path = fixtures_dir().join("goldens/pending-rebase/input.json");
    serde_json::from_str(&fs::read_to_string(path).unwrap()).unwrap()
}

#[test]
fn pending_rebase_expenses_are_left_out_of_the_sums_and_counted() {
    let input = input();
    let settled = settle(&input.expenses, &input.main_currency_code);
    let report = analyze(&settled.counted, zone());
    let summary = Summary {
        pending_rebase: settled.pending_rebase,
        total_outflows: report.baseline.total_outflows,
        true_spending: report.baseline.true_spending,
    };
    assert_golden("pending-rebase/analyze", &summary, report_money);
}

#[test]
fn with_every_expense_in_the_main_currency_nothing_is_pending_and_the_report_is_unchanged() {
    let settled = settle(&fixture(), "PHP");
    assert_eq!(settled.pending_rebase, 0);
    assert_eq!(settled.counted, expenses());
}

#[test]
fn after_a_main_currency_change_every_positive_expense_not_yet_rebased_is_pending() {
    let records = expenses();
    let settled = settle(&fixture(), "USD");
    let positive = records.iter().filter(|expense| expense.amount_minor > 0).count();
    assert_eq!(settled.pending_rebase, positive);
    assert!(settled.counted.iter().all(|expense| expense.amount_minor == 0));
}
