//! Each row's currency (decisions 53 and 54) on the currency mockup's samples: codes, words and
//! symbols next to each amount, the page's currency, a bare `$`, one purchase in two currencies
//! and a transfer whose fee comes out of the amount.

#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use chrono::NaiveDate;
use receipt::currency::Source;
use receipt::parse::LineReason;
use receipt::{parse, Options, Parse};

fn options_with(dollar: &str) -> Options {
    Options {
        today: NaiveDate::from_ymd_opt(2027, 1, 2).unwrap(),
        exponent: 2,
        symbol: "₱".into(),
        currency: "PHP".into(),
        dollar: dollar.into(),
    }
}

fn run(layout: &support::Layout) -> Parse {
    parse(&layout.page(), &options_with("USD"))
}

fn rows(parsed: &Parse) -> Vec<(&str, i64, &str, Source, bool)> {
    parsed
        .rows
        .iter()
        .map(|row| (row.note.as_str(), row.amount_minor, row.currency.code.as_str(), row.currency.source, row.included))
        .collect()
}

#[test]
fn each_row_of_a_mixed_list_finds_its_own_currency_and_drops_the_mark_from_its_note() {
    let parsed = run(&support::currency_mixed_list());
    assert_eq!(
        rows(&parsed),
        [
            ("Grab", 24_500, "PHP", Source::Line, true),
            ("Netflix", 1_549, "USD", Source::Line, true),
            ("Spotify", 14_900, "PHP", Source::Line, true),
            ("Steam", 1_200, "JPY", Source::Line, true),
            ("Hotel Paris", 11_800, "EUR", Source::Line, true),
        ]
    );
    assert_eq!(parsed.currency, "PHP");
    assert!(parsed.rows.iter().all(|row| row.main_minor.is_none()));
}

#[test]
fn a_foreign_amount_with_the_main_amount_below_it_is_one_row_with_an_exact_main_amount() {
    for layout in [support::currency_card_two_rows(), support::currency_card_one_row()] {
        let parsed = run(&layout);
        assert_eq!(rows(&parsed), [("Netflix", 1_549, "USD", Source::Line, true)], "{}", layout.name);
        assert_eq!(parsed.rows[0].main_minor, Some(89_900), "{}", layout.name);
        let converted: Vec<i64> = parsed
            .lines
            .iter()
            .filter(|line| line.reason == LineReason::Converted)
            .map(|line| line.amount_minor)
            .collect();
        assert_eq!(converted, [89_900], "{}", layout.name);
    }
}

#[test]
fn a_transfer_whose_fee_comes_out_of_the_amount_is_the_net_transfer_and_the_fee() {
    let parsed = run(&support::currency_wallet_to_bank());
    assert_eq!(
        rows(&parsed),
        [("Transfer", 63_360, "USD", Source::Line, true), ("Fee", 640, "USD", Source::Line, true)]
    );
    assert_eq!(parsed.rows.iter().map(|row| row.amount_minor).sum::<i64>(), 64_000);
    assert!(parsed.lines.iter().any(|line| line.amount_minor == 64_000 && line.reason == LineReason::Total));
    assert_eq!(parsed.currency, "USD");
}

#[test]
fn rows_without_a_mark_take_the_currency_the_page_names() {
    let parsed = run(&support::currency_prices_in());
    assert_eq!(
        rows(&parsed),
        [("Chicken rice", 550, "SGD", Source::Page, true), ("Kopi", 180, "SGD", Source::Page, true)]
    );
    assert_eq!(parsed.currency, "SGD");
    let header = run(&support::currency_column_header());
    assert!(header.rows.iter().all(|row| row.currency.code == "USD" && row.currency.source == Source::Page));
    assert_eq!(header.rows.len(), 2);
}

#[test]
fn rows_without_a_mark_take_the_one_currency_every_marked_amount_uses() {
    let parsed = run(&support::currency_total_marked());
    assert_eq!(
        rows(&parsed),
        [("Laksa", 650, "SGD", Source::Rows, true), ("Teh tarik", 220, "SGD", Source::Rows, true)]
    );
    assert_eq!(parsed.reconciliation.total_minor, Some(870));
    assert!(parsed.reconciliation.rows_match_total);
}

#[test]
fn a_bare_dollar_is_the_most_used_dollar_and_unsure() {
    let parsed = run(&support::currency_bare_dollar());
    assert_eq!(
        rows(&parsed),
        [("Burger", 1_250, "USD", Source::Dollar, true), ("Fries", 400, "USD", Source::Dollar, true)]
    );
    assert!(parsed.rows.iter().all(|row| row.currency.unsure()));
    let singapore = parse(&support::currency_bare_dollar().page(), &options_with("SGD"));
    assert!(singapore.rows.iter().all(|row| row.currency.code == "SGD" && row.currency.unsure()));
    let not_a_dollar = parse(&support::currency_bare_dollar().page(), &options_with("EUR"));
    assert!(not_a_dollar.rows.iter().all(|row| row.currency.code == "USD"));
}

#[test]
fn a_bare_dollar_on_a_page_that_names_a_dollar_is_that_dollar() {
    let parsed = run(&support::currency_dollar_on_a_dollar_page());
    assert_eq!(
        rows(&parsed),
        [("Burger", 1_250, "SGD", Source::Page, true), ("Fries", 400, "SGD", Source::Page, true)]
    );
    assert!(parsed.rows.iter().all(|row| !row.currency.unsure()));
}

#[test]
fn no_mark_anywhere_is_the_main_currency() {
    let parsed = run(&support::currency_none());
    assert_eq!(
        rows(&parsed),
        [("Chicken Adobo", 39_000, "PHP", Source::Main, true), ("Iced Tea", 8_500, "PHP", Source::Main, true)]
    );
    assert_eq!(parsed.currency, "PHP");
}

#[test]
fn the_yen_sign_with_yuan_signs_on_the_page_is_the_yuan() {
    let parsed = run(&support::currency_yuan());
    assert!(parsed.rows.iter().all(|row| row.currency.code == "CNY"), "{:?}", rows(&parsed));
    assert_eq!(parsed.currency, "CNY");
}

#[test]
fn a_yen_page_keeps_its_amounts_and_total_in_yen() {
    let parsed = run(&support::currency_yen_total());
    assert_eq!(rows(&parsed), [("Ramen", 980, "JPY", Source::Line, true), ("Gyoza", 420, "JPY", Source::Line, true)]);
    assert_eq!(parsed.currency, "JPY");
    assert_eq!(parsed.reconciliation.total_minor, Some(1_400));
    assert!(parsed.reconciliation.rows_match_total);
    let total = parsed.lines.iter().find(|line| line.reason == LineReason::Total).unwrap();
    assert_eq!((total.amount_minor, total.printed_minor), (1_400, 140_000));
}
