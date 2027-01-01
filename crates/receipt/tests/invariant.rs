//! Decision 33, by construction: every money token the parser reads on a page ends up in exactly
//! one place, a row (checked, or unchecked with a flag) or a recognized line with its reason.
//! Nothing is dropped and no two amounts merge into one row.

#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use chrono::NaiveDate;
use proptest::prelude::*;
use receipt::parse::{money_tokens, LineReason};
use receipt::{parse, OcrLine, OcrPage, Options, Point};

fn options() -> Options {
    Options {
        today: NaiveDate::from_ymd_opt(2026, 12, 30).unwrap(),
        exponent: 2,
        symbol: "₱".into(),
        currency: "PHP".into(),
        dollar: "USD".into(),
        day_rates: Vec::new(),
    }
}

fn sorted(mut values: Vec<i64>) -> Vec<i64> {
    values.sort_unstable();
    values
}

/// The magnitudes of the page's tokens equal the magnitudes of its rows and lines, one for one.
fn assert_accounted(page: &OcrPage) -> Result<(), TestCaseError> {
    let parsed = parse(page, &options());
    let tokens = sorted(money_tokens(page, 2).into_iter().map(i64::unsigned_abs).map(|value| value as i64).collect());
    let placed = sorted(
        parsed
            .rows
            .iter()
            .map(|row| row.printed_minor)
            .chain(parsed.lines.iter().map(|line| line.printed_minor.unsigned_abs() as i64))
            .collect(),
    );
    prop_assert_eq!(
        tokens.len(),
        parsed.rows.len() + parsed.lines.len(),
        "rows {:?} lines {:?}",
        parsed.rows,
        parsed.lines
    );
    prop_assert_eq!(tokens, placed);
    let fee = parsed.confirmation.and_then(|confirmation| confirmation.fee_minor).unwrap_or(0);
    for row in &parsed.rows {
        let exponent = receipt::currency::lookup(&row.currency.code).map(|currency| currency.exponent).unwrap();
        let printed = receipt::money::rescale(row.printed_minor, exponent);
        let read_from_a_total = fee > 0 && row.amount_minor.checked_add(fee) == printed;
        prop_assert!(Some(row.amount_minor) == printed || read_from_a_total, "{:?}", row);
    }
    Ok(())
}

#[test]
fn every_fixture_accounts_for_every_amount() {
    for layout in support::all() {
        assert_accounted(&layout.page()).unwrap_or_else(|error| panic!("{}: {error}", layout.name));
    }
}

fn piece() -> impl Strategy<Value = String> {
    prop_oneof![
        Just("TOTAL".to_string()),
        Just("TOTAL AMOUNT DUE".to_string()),
        Just("SUBTOTAL".to_string()),
        Just("CASH".to_string()),
        Just("CHANGE".to_string()),
        Just("VAT".to_string()),
        Just("VATable Sales".to_string()),
        Just("SERVICE CHARGE".to_string()),
        Just("SALES TAX".to_string()),
        Just("DISCOUNT".to_string()),
        Just("BALANCE".to_string()),
        Just("CREDIT LIMIT".to_string()),
        Just("PAYMENT".to_string()),
        Just("THANK YOU".to_string()),
        Just("4 Item(s)".to_string()),
        Just("2 @".to_string()),
        Just("Dec 28".to_string()),
        Just("12/28/2026 10:15".to_string()),
        Just("DEBIT".to_string()),
        Just("CREDIT".to_string()),
        Just("CR".to_string()),
        Just("USD".to_string()),
        Just("¥".to_string()),
        Just("$".to_string()),
        Just("円".to_string()),
        Just("yen".to_string()),
        Just("PHP".to_string()),
        Just("Prices in SGD".to_string()),
        Just("Fee".to_string()),
        Just("Transfer amount".to_string()),
        Just("+".to_string()),
        Just("-".to_string()),
        Just("₱".to_string()),
        Just("Transfer Amount".to_string()),
        Just("Amounting to".to_string()),
        Just("Transfer Fee".to_string()),
        Just("Fee".to_string()),
        Just("FREE".to_string()),
        Just("Total Amount Deducted".to_string()),
        Just("Transfer Successful".to_string()),
        Just("Transfer Failed".to_string()),
        Just("Paid to merchant".to_string()),
        Just("Purchased from".to_string()),
        Just("You received".to_string()),
        Just("Available Balance".to_string()),
        "[A-Z]{3,9}".prop_map(String::from),
        "-?[0-9]{1,3}(,[0-9]{3}){0,2}[.][0-9]{2}".prop_map(String::from),
        "[0-9]{1,4}".prop_map(String::from),
    ]
}

fn segment_text() -> impl Strategy<Value = String> {
    prop::collection::vec(piece(), 1..4).prop_map(|parts| parts.join(" "))
}

fn page_of(rows: Vec<Vec<(f64, String)>>, degrees: f64) -> OcrPage {
    let (sin, cos) = degrees.to_radians().sin_cos();
    let mut lines = Vec::new();
    for (index, row) in rows.into_iter().enumerate() {
        let top = 60.0 + 44.0 * index as f64;
        for (left, text) in row {
            let width = 18.0 * text.chars().count().max(1) as f64;
            let corners = [(left, top), (left + width, top), (left + width, top + 30.0), (left, top + 30.0)]
                .map(|(x_px, y_px)| Point { x_px: x_px * cos - y_px * sin, y_px: x_px * sin + y_px * cos });
            lines.push(OcrLine { text, score: 0.97, corners: corners.to_vec() });
        }
    }
    OcrPage { width: 800, height: 1400, lines }
}

proptest! {
    #![proptest_config(ProptestConfig::with_cases(300))]

    #[test]
    fn every_generated_page_accounts_for_every_amount(
        rows in prop::collection::vec(prop::collection::vec((0.0..760.0_f64, segment_text()), 1..4), 0..28),
        degrees in prop_oneof![4 => Just(0.0), 1 => -8.0..8.0_f64],
    ) {
        assert_accounted(&page_of(rows, degrees))?;
    }
}

const KEYWORD_WORDS: &[&str] = &[
    "TOTAL",
    "SALES",
    "BALANCE",
    "CASH",
    "CHANGE",
    "CREDIT CARD",
    "AMOUNT",
    "POINTS",
    "DISCOUNT",
    "VOUCHER",
    "GCASH",
    "PAYMENT",
    "SUBTOTAL",
    "VAT",
    "TAX",
    "SERVICE CHARGE",
    "PROMO",
    "DEBIT",
    "MAYA",
    "ROUNDING",
];
const PLAIN_ITEMS: &[&str] = &["SPANISH BREAD", "RICE 5KG", "COFFEE", "NOODLES", "EGGS LARGE", "SHAMPOO 1L"];
const NOUNS: &[&str] = &["BOX", "PURSE", "CAFE LATTE", "BIKE", "YOGA CLASS", "HOLDER", "TOY", "SOAP", "GIFT", "FEE"];

fn purchase() -> impl Strategy<Value = String> {
    (prop::sample::select(KEYWORD_WORDS), prop::sample::select(NOUNS)).prop_map(|(word, noun)| format!("{word} {noun}"))
}

fn money_text(minor: i64) -> String {
    format!("{}.{:02}", minor / 100, minor % 100)
}

proptest! {
    #![proptest_config(ProptestConfig::with_cases(300))]

    /// Decision 33's classification side: a purchase whose name starts with a keyword word is a
    /// row (checked or unchecked), never a recognized line, with or without a printed total.
    #[test]
    fn purchases_named_after_keywords_are_rows_never_lines(
        names in prop::collection::vec(purchase(), 1..6),
        plain in prop::collection::vec(prop::sample::select(PLAIN_ITEMS), 0..3),
        with_total in any::<bool>(),
    ) {
        let mut rows: Vec<Vec<(f64, String)>> = vec![vec![(40.0, "CORNER SHOP".to_string())]];
        let mut purchases = Vec::new();
        let mut sum = 0_i64;
        for (index, name) in names.iter().map(String::as_str).chain(plain.iter().copied()).enumerate() {
            let minor = 10_000 + 1_337 * (index as i64 + 1);
            sum += minor;
            let text = money_text(minor);
            let right = 760.0 - 18.0 * text.chars().count() as f64;
            rows.push(vec![(40.0, name.to_string()), (right, text)]);
            if index < names.len() {
                purchases.push(minor);
            }
        }
        if with_total {
            let text = money_text(sum);
            rows.push(vec![(40.0, "TOTAL".to_string()), (760.0 - 18.0 * text.chars().count() as f64, text)]);
        }
        let parsed = parse(&page_of(rows, 0.0), &options());
        for minor in purchases {
            prop_assert!(
                parsed.rows.iter().any(|row| row.amount_minor == minor),
                "{minor} is not a row: rows {:?} lines {:?}", parsed.rows, parsed.lines
            );
            prop_assert!(
                !parsed.lines.iter().any(|line| line.amount_minor.abs() == minor && line.reason != LineReason::Total),
                "{minor} is a line: {:?}", parsed.lines
            );
        }
        if with_total {
            prop_assert!(parsed.reconciliation.rows_match_total, "rows {:?} lines {:?}", parsed.rows, parsed.lines);
        }
    }
}
