//! Each row's currency (decisions 53 and 54) on the currency mockup's samples: codes, words and
//! symbols next to each amount, the page's currency, a bare `$`, one purchase in two currencies
//! and a transfer whose fee comes out of the amount.

#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use chrono::NaiveDate;
use receipt::currency::Source;
use receipt::parse::{LineReason, RowFlag};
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
fn a_mark_only_on_a_total_line_does_not_move_the_rows() {
    let parsed = run(&support::currency_total_marked());
    assert_eq!(
        rows(&parsed),
        [("Laksa", 650, "PHP", Source::Main, true), ("Teh tarik", 220, "PHP", Source::Main, true)]
    );
}

#[test]
fn an_unmarked_amount_beside_a_foreign_one_is_the_main_side_and_never_inherits() {
    for layout in
        [support::currency_statement_column(), support::currency_statement_priced(), support::currency_statement_both()]
    {
        let parsed = run(&layout);
        assert_eq!(
            rows(&parsed),
            [("NETFLIX.COM", 1_549, "USD", Source::Line, true), ("JOLLIBEE", 24_500, "PHP", Source::Main, true)],
            "{}",
            layout.name
        );
        assert_eq!(parsed.rows[0].main_minor, Some(89_900), "{}", layout.name);
        assert!(
            parsed.lines.iter().any(|line| line.reason == LineReason::Converted && line.amount_minor == 89_900),
            "{}",
            layout.name
        );
        assert!(parsed.rows.iter().all(|row| !row.currency.unsure()), "{}", layout.name);
    }
}

#[test]
fn a_row_that_inherits_a_currency_beside_an_unmarked_total_is_unsure() {
    let parsed = run(&support::currency_inherited_unsure());
    assert_eq!(
        rows(&parsed),
        [("Laksa", 650, "SGD", Source::Line, true), ("Teh tarik", 220, "SGD", Source::Rows, true)]
    );
    assert_eq!(parsed.rows.iter().map(|row| row.currency.unsure()).collect::<Vec<_>>(), [false, true]);
}

#[test]
fn the_yen_sign_with_cents_is_the_yuan_for_the_whole_page() {
    let parsed = run(&support::currency_yuan_decimals());
    assert_eq!(rows(&parsed), [("Tea", 1_250, "CNY", Source::Line, true), ("Cake", 800, "CNY", Source::Line, true)]);
    assert_eq!(parsed.currency, "CNY");
}

#[test]
fn an_amount_its_currency_cannot_hold_is_flagged_never_silently_in_the_main_currency() {
    let parsed = run(&support::currency_prices_in_jpy_decimals());
    let tea = &parsed.rows[0];
    assert!(!tea.included);
    assert!(tea.has(RowFlag::FractionNotHeld), "{tea:?}");
}

#[test]
fn currency_words_and_codes_inside_item_names_stay_in_the_note() {
    let parsed = run(&support::currency_leading_words());
    assert_eq!(
        rows(&parsed),
        [
            ("Pound Cake", 15_000, "PHP", Source::Main, true),
            ("Dollar Socks", 9_900, "PHP", Source::Main, true),
            ("TRY 2 FOR", 10_000, "PHP", Source::Main, true),
        ]
    );
    assert!(parsed.lines.iter().all(|line| line.reason != LineReason::Quantity), "{:?}", parsed.lines);
}

#[test]
fn a_dollar_prefix_a_space_away_from_its_sign_still_names_the_dollar() {
    let parsed = run(&support::currency_spaced_dollar());
    assert_eq!(rows(&parsed), [("Taxi", 1_200, "USD", Source::Line, true), ("Lunch", 800, "SGD", Source::Line, true)]);
}

#[test]
fn a_three_decimal_currency_reads_its_own_exponent_and_flags_what_it_cannot_hold() {
    let parsed = run(&support::currency_three_decimals());
    let shawarma = &parsed.rows[0];
    assert_eq!(
        (shawarma.note.as_str(), shawarma.amount_minor, shawarma.currency.code.as_str()),
        ("Shawarma", 1_250, "KWD")
    );
    assert!(shawarma.included);
    let juice = &parsed.rows[1];
    assert_eq!(juice.note, "Juice");
    assert!(!juice.included && juice.has(RowFlag::FractionNotHeld), "{juice:?}");
    assert!(parsed.rows.iter().all(|row| row.amount_minor < 1_000_000), "never scaled a thousand times");
}

#[test]
fn a_code_without_a_header_word_never_declares_the_page() {
    let parsed = run(&support::currency_not_declared());
    assert_eq!(rows(&parsed), [("Burger", 15_000, "PHP", Source::Main, true)]);
}

#[test]
fn a_removed_mark_leaves_no_stray_sign_in_the_note() {
    let parsed = run(&support::currency_stray_signs());
    assert_eq!(parsed.rows.iter().map(|row| row.note.as_str()).collect::<Vec<_>>(), ["Refund Amazon", "Refund"]);
}

#[test]
fn a_quantity_in_yen_has_its_unit_price_in_yen() {
    let parsed = run(&support::currency_yen_quantity());
    let gyoza = &parsed.rows[0];
    assert_eq!(
        (gyoza.note.as_str(), gyoza.amount_minor, gyoza.currency.code.as_str()),
        ("Gyoza · 2 × ¥600", 1_200, "JPY")
    );
    assert_eq!(gyoza.quantity.map(|quantity| quantity.unit_minor), Some(600));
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
