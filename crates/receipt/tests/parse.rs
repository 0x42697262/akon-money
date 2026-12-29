//! The parser on made-up receipts in the PaddleOCR JSON shape (`tests/fixtures/`), one rule each.

#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use chrono::{NaiveDate, NaiveTime};
use receipt::parse::{Discount, Problem, Row, RowKind, TotalSource, VatStatus};
use receipt::{parse, OcrPage, Options, Parse};

fn options() -> Options {
    Options { today: NaiveDate::from_ymd_opt(2026, 12, 30).unwrap(), exponent: 2, symbol: "₱".into() }
}

fn run(layout: &support::Layout) -> Parse {
    parse(&layout.page(), &options())
}

fn ymd(month: u32, day: u32) -> Option<NaiveDate> {
    NaiveDate::from_ymd_opt(2026, month, day)
}

fn summary(rows: &[Row]) -> Vec<(RowKind, &str, i64, bool)> {
    rows.iter().map(|row| (row.kind, row.note.as_str(), row.amount_minor, row.included)).collect()
}

#[test]
fn the_fixture_files_are_the_layouts() {
    let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures");
    for layout in support::all() {
        let path = dir.join(format!("{}.json", layout.name));
        if std::env::var_os("AKON_RECEIPT_WRITE_FIXTURES").is_some() {
            std::fs::create_dir_all(&dir).unwrap();
            std::fs::write(&path, layout.json()).unwrap();
        }
        let on_disk = std::fs::read_to_string(&path).unwrap();
        assert_eq!(on_disk, layout.json(), "{} is stale; rerun with AKON_RECEIPT_WRITE_FIXTURES=1", layout.name);
        assert_eq!(OcrPage::from_json(&on_disk).unwrap(), layout.page());
    }
}

#[test]
fn a_philippine_restaurant_receipt_gives_items_and_service_with_vat_left_out() {
    let parsed = run(&support::restaurant());
    assert_eq!(
        summary(&parsed.rows),
        [
            (RowKind::Item, "CHKN ADOBO · 2 × ₱195", 39_000, true),
            (RowKind::Item, "SINIGANG NA BABOY", 34_500, true),
            (RowKind::Item, "GARLIC RICE", 12_000, true),
            (RowKind::Service, "Service Charge 10%", 8_550, true),
            (RowKind::Tax, "VAT Amount", 9_161, false),
        ]
    );
    assert_eq!(parsed.rows[0].name, "CHKN ADOBO");
    assert_eq!(parsed.rows[0].quantity_matches, Some(true));
    assert_eq!(parsed.vat, VatStatus::Inside);
    assert_eq!(parsed.vat_minor, Some(9_161));
    assert_eq!(parsed.store_name.as_deref(), Some("KUSINA VERDE"));
    assert_eq!(parsed.date, ymd(12, 28));
    assert_eq!(parsed.time, NaiveTime::from_hms_opt(19, 45, 0));
    assert!(parsed.rows.iter().all(|row| row.date == ymd(12, 28)));
    assert!(parsed.problems.is_empty(), "{:?}", parsed.problems);
}

#[test]
fn cash_minus_change_confirms_the_total_and_payments_are_not_rows() {
    let parsed = run(&support::restaurant());
    let reconciliation = &parsed.reconciliation;
    assert_eq!(reconciliation.total_minor, Some(94_050));
    assert_eq!(reconciliation.total_source, Some(TotalSource::CashMinusChange));
    assert_eq!(reconciliation.cash_minus_change_minor, Some(94_050));
    assert_eq!(reconciliation.rows_sum_minor, Some(94_050));
    assert!(reconciliation.rows_match_total);
    assert!(parsed.rows.iter().all(|row| ![100_000, 5_950, 76_339, 85_500].contains(&row.amount_minor)));
}

#[test]
fn a_tax_added_on_top_is_its_own_row() {
    let parsed = run(&support::tax_added());
    assert_eq!(
        summary(&parsed.rows),
        [
            (RowKind::Item, "CLUB SANDWICH", 3_200, true),
            (RowKind::Item, "LEMONADE", 1_800, true),
            (RowKind::Tax, "SALES TAX", 400, true),
        ]
    );
    assert_eq!(parsed.tax_minor, Some(400));
    assert!(parsed.reconciliation.rows_match_total);
    assert_eq!(parsed.vat, VatStatus::NotPrinted);
}

#[test]
fn a_vat_added_on_top_is_an_included_tax_row() {
    let parsed = run(&support::vat_added());
    assert_eq!(parsed.vat, VatStatus::Added);
    assert_eq!(
        parsed.rows.last().map(|row| (row.kind, row.amount_minor, row.included)),
        Some((RowKind::Tax, 1_200, true))
    );
    assert!(parsed.reconciliation.rows_match_total);
}

#[test]
fn discount_lines_are_seen_and_ignored() {
    let parsed = run(&support::discounts());
    assert_eq!(
        summary(&parsed.rows),
        [(RowKind::Item, "VITAMIN C 500MG", 50_000, true), (RowKind::Item, "PARACETAMOL 10S", 30_000, true)]
    );
    assert_eq!(
        parsed.discounts,
        [
            Discount { label: "DISCOUNT 10%".into(), amount_minor: -8_000 },
            Discount { label: "LESS 20% SC DISC".into(), amount_minor: -8_000 },
        ]
    );
    assert_eq!(parsed.reconciliation.total_minor, Some(64_000));
    assert_eq!(parsed.reconciliation.rows_sum_minor, Some(80_000));
    assert!(!parsed.reconciliation.rows_match_total);
    assert_eq!(parsed.problems, [Problem::RowsDifferFromTotal]);
}

#[test]
fn a_card_slip_without_items_is_one_row_with_the_total() {
    let parsed = run(&support::slip());
    assert!(parsed.slip);
    assert_eq!(summary(&parsed.rows), [(RowKind::Item, "SARI BAY TRADING", 125_000, true)]);
    assert_eq!(parsed.date, ymd(12, 20));
    assert_eq!(parsed.time, NaiveTime::from_hms_opt(13, 2, 0));
}

#[test]
fn quantities_go_in_the_note_and_the_item_count_is_not_the_total() {
    let parsed = run(&support::quantities());
    assert_eq!(
        summary(&parsed.rows),
        [
            (RowKind::Item, "MAGNOLIA FRESH MILK 1L · 2 × ₱95.50", 19_100, true),
            (RowKind::Item, "EGGS LARGE · 2 × ₱60", 12_000, true),
            (RowKind::Item, "BANANA LAKATAN", 15_433, true),
            (RowKind::Item, "SPANISH BREAD", 4_500, true),
        ]
    );
    assert_eq!(parsed.rows[1].quantity.map(|quantity| (quantity.milli, quantity.unit_minor)), Some((2_000, 6_000)));
    assert_eq!(parsed.reconciliation.total_minor, Some(51_033));
    assert!(parsed.reconciliation.rows_match_total);
    assert_eq!(parsed.date, ymd(12, 22));
}

#[test]
fn letters_read_for_digits_are_repaired_and_flagged() {
    let parsed = run(&support::confusions());
    assert_eq!(
        parsed.rows.iter().map(|row| (row.note.as_str(), row.amount_minor, row.repaired)).collect::<Vec<_>>(),
        [("ICED COFFEE", 10_500, true), ("CROISSANT", 12_500, true)]
    );
    assert!(parsed.reconciliation.rows_match_total);
}

#[test]
fn a_tilted_photo_reads_like_a_straight_one() {
    let parsed = run(&support::tilted());
    assert_eq!(
        summary(&parsed.rows),
        [
            (RowKind::Item, "ENSAYMADA", 3_500, true),
            (RowKind::Item, "PANDESAL 10PCS", 5_000, true),
            (RowKind::Item, "HOT CHOCOLATE", 6_500, true),
        ]
    );
    assert!(parsed.reconciliation.rows_match_total);
    assert_eq!(parsed.date, ymd(12, 24));
}

#[test]
fn a_receipt_without_a_date_leaves_every_row_undated() {
    let parsed = run(&support::no_date());
    assert_eq!(parsed.rows.len(), 2);
    assert!(parsed.rows.iter().all(|row| row.date.is_none()));
    assert_eq!(parsed.date, None);
    assert_eq!(parsed.problems, [Problem::NoDate]);
}

#[test]
fn a_card_purchases_list_keeps_each_rows_date_and_drops_the_payment() {
    let parsed = run(&support::card_list());
    assert_eq!(
        parsed.rows.iter().map(|row| (row.note.as_str(), row.amount_minor, row.date)).collect::<Vec<_>>(),
        [
            ("PUREGOLD GROCERY", 123_450, ymd(12, 28)),
            ("WATSONS", 150_000, ymd(12, 27)),
            ("CLOUDFLARE", 230_000, ymd(12, 26)),
        ]
    );
    assert_eq!(parsed.date, None);
    assert!(!parsed.slip);
    assert_eq!(parsed.store_name, None);
    assert!(!parsed.reconciliation.total_source.is_some_and(TotalSource::printed));
}

#[test]
fn a_blurry_photo_is_unreadable() {
    let parsed = run(&support::blurry());
    assert!(parsed.problems.contains(&Problem::Unreadable));
}

#[test]
fn nothing_to_read_gives_no_rows() {
    let empty = OcrPage { width: 0, height: 0, lines: Vec::new() };
    let parsed = parse(&empty, &options());
    assert!(parsed.rows.is_empty());
    assert_eq!(parsed.problems, [Problem::Unreadable, Problem::NoRows, Problem::NoDate]);
    let words = support::Layout::new("words").text("HELLO").text("WORLD");
    assert!(run(&words).problems.contains(&Problem::NoRows));
}
