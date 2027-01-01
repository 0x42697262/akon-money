//! Each row's currency (decisions 53 and 54) on the currency mockup's samples: codes, words and
//! symbols next to each amount, the page's currency, a bare `$`, one purchase in two currencies
//! and a transfer whose fee comes out of the amount.

#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use chrono::NaiveDate;
use receipt::currency::Source;
use receipt::parse::DayRate;
use receipt::parse::{LineReason, RowFlag};
use receipt::{parse, Options, Parse};
use support::{left, Layout};

fn options_with(dollar: &str) -> Options {
    Options {
        today: NaiveDate::from_ymd_opt(2027, 1, 2).unwrap(),
        exponent: 2,
        symbol: "₱".into(),
        currency: "PHP".into(),
        dollar: dollar.into(),
        day_rates: Vec::new(),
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
fn an_unmarked_row_beside_foreign_rows_is_in_the_main_currency_and_unsure() {
    let parsed = run(&support::currency_inherited_unsure());
    assert_eq!(
        rows(&parsed),
        [("Laksa", 650, "SGD", Source::Line, true), ("Teh tarik", 220, "PHP", Source::Main, true)]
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

/// One expected row of a probe: note, amount, currency, source, and the rest at their defaults
/// (sure, checked, no main amount, no flag).
#[derive(Debug, Clone, PartialEq)]
struct Want {
    note: &'static str,
    amount: i64,
    code: &'static str,
    source: Source,
    unsure: bool,
    included: bool,
    main: Option<i64>,
    unheld: bool,
}

fn want(note: &'static str, amount: i64, code: &'static str, source: Source) -> Want {
    Want { note, amount, code, source, unsure: false, included: true, main: None, unheld: false }
}

impl Want {
    fn unsure(self) -> Self {
        Self { unsure: true, ..self }
    }

    fn unchecked(self) -> Self {
        Self { included: false, ..self }
    }

    fn main(self, minor: i64) -> Self {
        Self { main: Some(minor), ..self }
    }

    fn unheld(self) -> Self {
        Self { unheld: true, included: false, ..self }
    }
}

fn got(parsed: &Parse) -> Vec<Want> {
    parsed
        .rows
        .iter()
        .map(|row| Want {
            note: Box::leak(row.note.clone().into_boxed_str()),
            amount: row.amount_minor,
            code: Box::leak(row.currency.code.clone().into_boxed_str()),
            source: row.currency.source,
            unsure: row.currency.unsure(),
            included: row.included,
            main: row.main_minor,
            unheld: row.has(RowFlag::FractionNotHeld),
        })
        .collect()
}

fn page(name: &'static str) -> Layout {
    Layout::new(name).text("Dec 27, 2026")
}

/// The store's rates the FFI would pass for the probes' day (and for today, for pages without
/// a date).
fn day_rates() -> Vec<DayRate> {
    let days = [NaiveDate::from_ymd_opt(2026, 12, 27).unwrap(), NaiveDate::from_ymd_opt(2027, 1, 2).unwrap()];
    let rates =
        [("USD", "58.15"), ("EUR", "63.10"), ("SGD", "43.20"), ("JPY", "0.372"), ("MYR", "12.40"), ("AED", "15.80")];
    days.iter()
        .flat_map(|date| {
            rates.iter().map(|(code, rate)| DayRate { code: (*code).into(), date: *date, rate: (*rate).into() })
        })
        .collect()
}

/// With the store's day rates, or offline (no rate for any currency).
#[derive(Clone, Copy)]
enum Rates {
    Stored,
    Offline,
}

/// Every probe of gates G1, G1b and G1c (made-up layouts), each with what rules v2 give
/// (ADR 0032's table).
fn probes() -> Vec<(Layout, Rates, Vec<Want>)> {
    use Rates::{Offline, Stored};
    use Source::{Dollar, Line, Main, Page, Rows};
    let statement = |name| page(name).item("NETFLIX.COM USD 15.49", "899.00").item("JOLLIBEE", "245.00");
    vec![
        (
            statement("g1-h1-statement-column"),
            Stored,
            vec![want("NETFLIX.COM", 1_549, "USD", Line).main(89_900), want("JOLLIBEE", 24_500, "PHP", Main)],
        ),
        (
            page("g1-h1-statement-priced").priced("NETFLIX.COM", "USD 15.49", "899.00").item("JOLLIBEE", "245.00"),
            Stored,
            vec![want("NETFLIX.COM", 1_549, "USD", Line).main(89_900), want("JOLLIBEE", 24_500, "PHP", Main)],
        ),
        (
            statement("g1-h1-statement-offline"),
            Offline,
            vec![want("NETFLIX.COM", 1_549, "USD", Line).unsure(), want("JOLLIBEE", 24_500, "PHP", Main).unsure()],
        ),
        (
            statement("g1c-h3-statement-total").item("TOTAL", "1,144.00"),
            Stored,
            vec![want("NETFLIX.COM", 1_549, "USD", Line).main(89_900), want("JOLLIBEE", 24_500, "PHP", Main)],
        ),
        (
            page("g1c-h3-two-pairs")
                .item("AMAZON USD 25.00", "1,452.50")
                .item("STEAM USD 9.99", "580.42")
                .item("GRAB", "245.00"),
            Stored,
            vec![
                want("AMAZON", 2_500, "USD", Line).main(145_250),
                want("STEAM", 999, "USD", Line).main(58_042),
                want("GRAB", 24_500, "PHP", Main),
            ],
        ),
        (
            page("g1-h1-statement-both")
                .segments(&[left(40.0, "NETFLIX.COM"), support::right(760.0, "USD 15.49 · PHP 899.00")])
                .item("JOLLIBEE", "245.00"),
            Offline,
            vec![want("NETFLIX.COM", 1_549, "USD", Line).main(89_900), want("JOLLIBEE", 24_500, "PHP", Main)],
        ),
        (
            page("g1-h1-peso-below").item("Netflix USD", "15.49").item("PHP", "899.00").item("Spotify", "149.00"),
            Offline,
            vec![want("Netflix", 1_549, "USD", Line).main(89_900), want("Spotify", 14_900, "PHP", Main)],
        ),
        (
            page("statement-declared-main")
                .segments(&[left(40.0, "Date"), left(240.0, "Description"), support::right(760.0, "Amount (PHP)")])
                .item("NETFLIX.COM USD 15.49", "899.00")
                .item("JOLLIBEE", "245.00"),
            Stored,
            vec![want("NETFLIX.COM", 1_549, "USD", Line).main(89_900), want("JOLLIBEE", 24_500, "PHP", Page)],
        ),
        (
            page("statement-peso-mark").item("Lunch", "Php 250.00").item("NETFLIX.COM USD 15.49", "899.00"),
            Stored,
            vec![want("Lunch", 25_000, "PHP", Line), want("NETFLIX.COM", 1_549, "USD", Line).main(89_900)],
        ),
        (
            page("g1-fix3-unmarked-total").item("Laksa", "S$6.50").item("Teh tarik", "2.20").item("TOTAL", "8.70"),
            Stored,
            vec![want("Laksa", 650, "SGD", Line), want("Teh tarik", 220, "PHP", Main).unsure()],
        ),
        (
            page("g1-m1-yuan-cents").item("Tea", "¥12.50").item("Cake", "¥8.00").item("TOTAL", "¥20.50"),
            Stored,
            vec![want("Tea", 1_250, "CNY", Line), want("Cake", 800, "CNY", Line)],
        ),
        (
            Layout::new("g1-m1-jpy-cents").text("Prices in JPY").text("Dec 27, 2026").item("Tea", "800.50"),
            Stored,
            vec![want("Tea", 80_050, "PHP", Main).unheld()],
        ),
        (
            page("g1-l1-names")
                .item("1 Pound Cake", "150.00")
                .item("2 Dollar Socks", "99.00")
                .item("TRY 2 FOR", "100.00"),
            Stored,
            vec![
                want("Pound Cake", 15_000, "PHP", Main),
                want("Dollar Socks", 9_900, "PHP", Main),
                want("TRY 2 FOR", 10_000, "PHP", Main),
            ],
        ),
        (
            page("g1-l1-no-number").item("We won a Pound Cake", "150.00"),
            Stored,
            vec![want("We won a Pound Cake", 15_000, "PHP", Main)],
        ),
        (
            page("g1-l2-spaced-dollar").item("Taxi", "US $12.00").item("Lunch", "S $3.50"),
            Stored,
            vec![want("Taxi", 1_200, "USD", Line), want("Lunch", 350, "SGD", Line)],
        ),
        (
            page("g1-l2-hot-dogs").item("HOT DOGS $", "5.00"),
            Stored,
            vec![want("HOT DOGS", 500, "USD", Dollar).unsure()],
        ),
        (
            page("g1-l2-kwd")
                .item("Shawarma", "KWD 1.250")
                .item("Kebab", "KWD 2.500")
                .item("Tea", "KWD 1.25")
                .item("Juice", "KWD 1.255"),
            Stored,
            vec![
                want("Shawarma", 1_250, "KWD", Line),
                want("Kebab", 2_500, "KWD", Line),
                want("Tea", 1_250, "KWD", Line),
                want("Juice", 1_250, "KWD", Line).unheld(),
            ],
        ),
        (
            Layout::new("g1-l2-no-declaration")
                .text("(RON)")
                .text("DINE IN TRY")
                .text("Dec 27, 2026")
                .item("Burger", "150.00"),
            Stored,
            vec![want("Burger", 15_000, "PHP", Main)],
        ),
        (
            Layout::new("g1-l2-declaration").text("All prices in SGD").text("Dec 27, 2026").item("Kopi", "1.80"),
            Stored,
            vec![want("Kopi", 180, "SGD", Page)],
        ),
        (
            page("g1-l2-stray-signs")
                .segments(&[left(40.0, "Refund Amazon"), support::right(760.0, "-USD 12.00")])
                .item("Refund", "(USD 12.00)"),
            Stored,
            vec![want("Refund Amazon", 1_200, "USD", Line).unchecked(), want("Refund", 1_200, "USD", Line).unchecked()],
        ),
        (page("g1-l2-lowercase").item("Lunch usd", "12.00"), Stored, vec![want("Lunch usd", 1_200, "PHP", Main)]),
        (
            page("g1-clean-marks").item("Nasi lemak", "RM 12.50").item("Satay", "Rp 45.000"),
            Stored,
            vec![want("Nasi lemak", 1_250, "MYR", Line), want("Satay", 4_500_000, "IDR", Line)],
        ),
        (page("g1-clean-p-prefix").item("Bread", "P245.00"), Stored, vec![want("Bread", 24_500, "PHP", Main)]),
        (
            page("g1-clean-page-dollar").item("Kaya toast", "S$3.50").item("Kopi", "$1.80"),
            Stored,
            vec![want("Kaya toast", 350, "SGD", Line), want("Kopi", 180, "SGD", Rows)],
        ),
        (
            page("g1-clean-code-after").item("Lunch", "12.00 USD").item("Cake", "8.00 EUR"),
            Stored,
            vec![want("Lunch", 1_200, "USD", Line), want("Cake", 800, "EUR", Line)],
        ),
        (
            page("g1-clean-letters")
                .item("FARM FRESH", "120.00")
                .item("WARM BREAD", "45.00")
                .item("Rpm meter", "30.00"),
            Stored,
            vec![
                want("FARM FRESH", 12_000, "PHP", Main),
                want("WARM BREAD", 4_500, "PHP", Main),
                want("Rpm meter", 3_000, "PHP", Main),
            ],
        ),
        (
            Layout::new("g1-clean-date-time").text("₱ 12/28/2026").text("USD 10:15").item("Iced Tea", "85.00"),
            Stored,
            vec![want("Iced Tea", 8_500, "PHP", Main)],
        ),
        (page("g1-clean-yen").item("Steam", "¥1,200"), Stored, vec![want("Steam", 1_200, "JPY", Line)]),
        (
            page("g1b-h2-pasta").priced("Pasta", "€12.00", "13.20").priced("Vino", "€6.00", "6.60"),
            Stored,
            vec![
                want("Pasta", 1_320, "EUR", Rows).unsure(),
                want("Vino", 660, "EUR", Rows).unsure(),
                want("Pasta", 1_200, "EUR", Line).unchecked(),
                want("Vino", 600, "EUR", Line).unchecked(),
            ],
        ),
        (
            page("g1b-h2-burger-tip").priced("Burger", "US$10.00", "12.50").item("TOTAL", "US$12.50"),
            Stored,
            vec![want("Burger", 1_250, "USD", Rows), want("Burger", 1_000, "USD", Line).unchecked()],
        ),
        (
            page("g1b-h2-kopi").priced("Kopi", "S$1.80", "3.50").item("Toast", "S$2.20"),
            Stored,
            vec![
                want("Kopi", 350, "SGD", Rows).unsure(),
                want("Toast", 220, "SGD", Line),
                want("Kopi", 180, "SGD", Line).unchecked(),
            ],
        ),
        (
            page("h2-peso-page-foreign-total")
                .item("Lunch", "₱250.00")
                .priced("Burger", "US$10.00", "12.50")
                .item("TOTAL", "US$12.50"),
            Stored,
            vec![
                want("Lunch", 25_000, "PHP", Line).unchecked(),
                want("Burger", 1_250, "USD", Rows),
                want("Burger", 1_000, "USD", Line).unchecked(),
            ],
        ),
        (
            page("g1b-m3-total-sgd").item("Kopi", "1.80").item("Toast", "3.50").item("TOTAL", "S$5.30"),
            Stored,
            vec![want("Kopi", 180, "SGD", Rows), want("Toast", 350, "SGD", Rows)],
        ),
        (
            page("g1c-m3-total-sgd-off").item("Kopi", "1.80").item("Toast", "3.50").item("TOTAL", "S$6.00"),
            Stored,
            vec![want("Kopi", 180, "PHP", Main).unsure(), want("Toast", 350, "PHP", Main).unsure()],
        ),
        (
            page("g1b-m3-total-usd").item("Burger", "10.00").item("Fries", "4.00").item("TOTAL", "USD 14.00"),
            Stored,
            vec![want("Burger", 1_000, "USD", Rows), want("Fries", 400, "USD", Rows)],
        ),
        (
            page("g1b-m3-unit-column").priced("Cable", "3 @ USD 4.99", "14.97"),
            Stored,
            vec![want("Cable 3 @ · 3 × $4.99", 1_497, "USD", Line)],
        ),
        (
            page("g1c-l8-quantity-near-the-rate").priced("Cable ties 12 @", "RM 1.00", "12.00"),
            Stored,
            vec![want("Cable ties 12 @ · 12 × RM 1", 1_200, "MYR", Line)],
        ),
        (
            page("g1b-m3-croissant")
                .priced("Croissant 2 x", "€2.40", "4.80")
                .priced("Espresso 1 x", "€1.90", "1.90")
                .item("TOTAL", "€6.70"),
            Stored,
            vec![want("Croissant 2 x · 2 × €2.40", 480, "EUR", Line), want("Espresso 1 x", 190, "EUR", Line)],
        ),
        (
            page("rule-c-several-foreign")
                .item("Netflix", "USD 15.49")
                .item("Hotel", "118.00 EUR")
                .item("Snacks", "50.00"),
            Stored,
            vec![
                want("Netflix", 1_549, "USD", Line),
                want("Hotel", 11_800, "EUR", Line),
                want("Snacks", 5_000, "PHP", Main).unsure(),
            ],
        ),
        (
            page("rule-main-evidence-several-foreign")
                .item("Taxi", "250 pesos")
                .item("Netflix", "USD 15.49")
                .item("Hotel", "118.00 EUR")
                .item("Snacks", "50.00"),
            Stored,
            vec![
                want("Taxi", 25_000, "PHP", Line),
                want("Netflix", 1_549, "USD", Line),
                want("Hotel", 11_800, "EUR", Line),
                want("Snacks", 5_000, "PHP", Main),
            ],
        ),
        (
            page("g1c-l7-promo")
                .item("Adobo", "390.00")
                .item("Iced tea", "85.00")
                .item("TOTAL", "475.00")
                .text("Win a trip worth US$500"),
            Stored,
            vec![
                want("Adobo", 39_000, "PHP", Main),
                want("Iced tea", 8_500, "PHP", Main),
                want("Win a trip worth", 50_000, "USD", Line).unchecked(),
            ],
        ),
        (
            page("g1c-l7-loyalty")
                .item("Adobo", "390.00")
                .item("Iced tea", "85.00")
                .item("TOTAL", "475.00")
                .text("Earn 1 pt per $1 spent"),
            Stored,
            vec![
                want("Adobo", 39_000, "PHP", Main),
                want("Iced tea", 8_500, "PHP", Main),
                want("Earn 1 pt per", 100, "USD", Dollar).unsure().unchecked(),
            ],
        ),
        (
            page("g1d-n1-aed-statement").item("LULU HYPERMARKET AED 50.00", "790.00").item("7-ELEVEN", "120.00"),
            Stored,
            vec![want("LULU HYPERMARKET", 5_000, "AED", Line).main(79_000), want("7-ELEVEN", 12_000, "PHP", Main)],
        ),
        (
            page("g1d-l10-aed-statement-without-rate")
                .item("LULU HYPERMARKET AED 50.00", "790.00")
                .item("7-ELEVEN", "120.00"),
            Offline,
            vec![want("LULU HYPERMARKET", 5_000, "AED", Line).unsure(), want("7-ELEVEN", 12_000, "PHP", Main).unsure()],
        ),
        (
            page("g1c-l9-perfume").priced("Perfume", "USD 50.00", "45.00").item("TOTAL", "PHP 2,610.00"),
            Stored,
            vec![want("Perfume", 4_500, "USD", Rows).unsure(), want("Perfume", 5_000, "USD", Line).unchecked()],
        ),
    ]
}

#[test]
fn every_gate_probe_gives_what_rules_v2_say() {
    let mut wrong = Vec::new();
    for (layout, rates, expected) in probes() {
        let mut options = options_with("USD");
        if matches!(rates, Rates::Stored) {
            options.day_rates = day_rates();
        }
        let parsed = parse(&layout.page(), &options);
        let actual = got(&parsed);
        if actual != expected {
            wrong.push(format!("{}:\n  got  {actual:?}\n  want {expected:?}", layout.name));
        }
    }
    assert!(wrong.is_empty(), "{} probes differ:\n{}", wrong.len(), wrong.join("\n"));
}

#[test]
fn a_pair_needs_the_rate_of_its_currency_on_its_day() {
    let parsed = parse(&page("rate-needs").item("NETFLIX.COM USD 15.49", "899.00").page(), &options_with("USD"));
    assert_eq!(
        parsed.rate_needs,
        [receipt::parse::RateNeed { code: "USD".into(), date: NaiveDate::from_ymd_opt(2026, 12, 27).unwrap() }]
    );
}

#[test]
fn a_pair_without_a_rate_keeps_the_printed_foreign_amount_and_offers_the_main_one_as_not_used() {
    let parsed = parse(&page("l10").item("NETFLIX.COM USD 15.49", "899.00").page(), &options_with("USD"));
    assert_eq!(got(&parsed), [want("NETFLIX.COM", 1_549, "USD", Source::Line).unsure()]);
    let converted: Vec<(&str, i64)> = parsed
        .lines
        .iter()
        .filter(|line| line.reason == LineReason::Converted)
        .map(|line| (line.label.as_str(), line.amount_minor))
        .collect();
    assert_eq!(converted, [("NETFLIX.COM", 89_900)]);
}

#[test]
fn only_a_rate_of_the_pairs_own_currency_and_day_decides_it() {
    let other_day =
        DayRate { code: "USD".into(), date: NaiveDate::from_ymd_opt(2026, 12, 10).unwrap(), rate: "58.15".into() };
    let other_code =
        DayRate { code: "EUR".into(), date: NaiveDate::from_ymd_opt(2026, 12, 27).unwrap(), rate: "58.15".into() };
    let mut options = options_with("USD");
    options.day_rates = vec![other_day, other_code];
    let parsed = parse(&page("l12").item("NETFLIX.COM USD 15.49", "899.00").page(), &options);
    assert_eq!(got(&parsed), [want("NETFLIX.COM", 1_549, "USD", Source::Line).unsure()]);
}
