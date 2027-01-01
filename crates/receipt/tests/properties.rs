//! Arbitrary OCR input never makes the parser panic, and money sums are checked.

#![allow(clippy::unwrap_used, clippy::expect_used)]

use chrono::NaiveDate;
use proptest::prelude::*;
use receipt::note::{compose, MAX_NOTE_CHARS};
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

fn coordinate() -> impl Strategy<Value = f64> {
    prop_oneof![
        8 => -50.0..2_000.0_f64,
        1 => Just(f64::NAN),
        1 => Just(f64::INFINITY),
        1 => Just(f64::MAX),
        1 => Just(0.0),
    ]
}

fn receipt_text() -> impl Strategy<Value = String> {
    let pieces = prop_oneof![
        Just("TOTAL".to_string()),
        Just("CASH".to_string()),
        Just("CHANGE".to_string()),
        Just("VAT".to_string()),
        Just("SERVICE CHARGE".to_string()),
        Just("Dec 28".to_string()),
        Just("12/28/2026".to_string()),
        Just("₱".to_string()),
        Just("-".to_string()),
        Just("+".to_string()),
        "[0-9]{1,20}".prop_map(String::from),
        "[0-9]{1,3}(,[0-9]{3}){0,6}[.,][0-9]{2}".prop_map(String::from),
        "[A-Za-z0-9 .,:@x×()/%|!−-]{0,12}".prop_map(String::from),
        any::<char>().prop_map(String::from),
    ];
    prop::collection::vec(pieces, 0..6).prop_map(|parts| parts.join(" "))
}

fn line() -> impl Strategy<Value = OcrLine> {
    let corners = prop::collection::vec((coordinate(), coordinate()), 0..6);
    let score = prop_oneof![4 => 0.0..1.0_f64, 1 => Just(f64::NAN), 1 => Just(-3.0)];
    (receipt_text(), score, corners).prop_map(|(text, score, corners)| OcrLine {
        text,
        score,
        corners: corners.into_iter().map(|(x_px, y_px)| Point { x_px, y_px }).collect(),
    })
}

fn wide_line(text: String, row: usize, left: f64) -> OcrLine {
    let top = 40.0 * row as f64;
    let width = 18.0 * text.chars().count().max(1) as f64;
    let corners = vec![
        Point { x_px: left, y_px: top },
        Point { x_px: left + width, y_px: top },
        Point { x_px: left + width, y_px: top + 30.0 },
        Point { x_px: left, y_px: top + 30.0 },
    ];
    OcrLine { text, score: 0.99, corners }
}

proptest! {
    #![proptest_config(ProptestConfig::with_cases(200))]

    #[test]
    fn arbitrary_ocr_lines_never_panic(lines in prop::collection::vec(line(), 0..40)) {
        let parsed = parse(&OcrPage { width: 800, height: 1200, lines }, &options());
        prop_assert!(parsed.rows.iter().all(|row| row.amount_minor > 0));
    }

    #[test]
    fn laid_out_receipts_sum_their_rows_with_checked_math(
        rows in prop::collection::vec((receipt_text(), receipt_text()), 0..30),
    ) {
        let lines = rows
            .into_iter()
            .enumerate()
            .flat_map(|(index, (label, amount))| [wide_line(label, index, 40.0), wide_line(amount, index, 520.0)])
            .collect();
        let parsed = parse(&OcrPage { width: 800, height: 1200, lines }, &options());
        let expected = parsed
            .rows
            .iter()
            .filter(|row| row.included && row.currency.code == parsed.currency)
            .try_fold(0_i64, |sum, row| sum.checked_add(row.amount_minor));
        prop_assert_eq!(parsed.reconciliation.rows_sum_minor, expected);
        prop_assert!(parsed.rows.iter().all(|row| row.amount_minor > 0));
    }

    #[test]
    fn composed_notes_fit_and_keep_the_shared_part(shared in "[A-Za-z ·]{0,70}", row in "[A-Za-z0-9 ·×₱]{0,90}") {
        let composed = compose(&shared, &row);
        let collapsed = shared.split_whitespace().collect::<Vec<_>>().join(" ");
        prop_assert!(composed.text.starts_with(&collapsed));
        if composed.fits {
            prop_assert!(composed.text.chars().count() <= MAX_NOTE_CHARS);
        }
    }
}

#[test]
fn rows_too_large_to_add_give_no_sum_instead_of_overflowing() {
    let huge = "92,233,720,368,547,758.07";
    let lines = vec![
        wide_line("GOLD BAR".into(), 0, 40.0),
        wide_line(huge.into(), 0, 300.0),
        wide_line("SILVER BAR".into(), 1, 40.0),
        wide_line(huge.into(), 1, 300.0),
    ];
    let parsed = parse(&OcrPage { width: 800, height: 200, lines }, &options());
    assert_eq!(parsed.rows.len(), 2);
    assert_eq!(parsed.reconciliation.rows_sum_minor, None);
}
