//! Receipt import through the FFI facade: the OCR page in, rows out with `*_minor` money, the row
//! note, tag suggestions, duplicates and the atomic save.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

use akon_ffi::error::FfiError;
use akon_ffi::receipts::{
    parse_receipt, receipt_note, receipt_shared_note_max_chars, DuplicateMatchOut, DuplicateQueryInput, OcrLineInput,
    OcrPageInput, OcrPointInput, ReceiptProblemOut, ReceiptRowKindOut, ReceiptTotalSourceOut, TagMatchOut,
};
use akon_ffi::records::NewExpenseInput;
use akon_ffi::store_object::Store;
use store::error::ErrorCode;

const MANILA: &str = "Asia/Manila";

fn store(name: &str) -> Store {
    let dir = std::env::temp_dir().join(format!("akon_ffi_receipts_{}_{name}", std::process::id()));
    if dir.exists() {
        std::fs::remove_dir_all(&dir).unwrap();
    }
    std::fs::create_dir_all(&dir).unwrap();
    Store::open(dir.join("akon.db").to_string_lossy().to_string()).unwrap()
}

fn line(text: &str, row: usize, left: f64) -> OcrLineInput {
    let top = 60.0 + 44.0 * row as f64;
    let right = left + 18.0 * text.chars().count() as f64;
    let corner = |x_px: f64, y_px: f64| OcrPointInput { x_px, y_px };
    OcrLineInput {
        text: text.into(),
        score: 0.97,
        corners: vec![corner(left, top), corner(right, top), corner(right, top + 30.0), corner(left, top + 30.0)],
    }
}

fn page() -> OcrPageInput {
    let amount = |text: &str, row: usize| line(text, row, 760.0 - 18.0 * text.len() as f64);
    let lines = vec![
        line("SARI-SARI NI ALING ROSA", 0, 40.0),
        line("PANCIT CANTON", 1, 40.0),
        amount("15.00", 1),
        line("SKYFLAKES", 2, 40.0),
        line("2 @", 3, 40.0),
        line("12.00", 3, 400.0),
        amount("24.00", 3),
        line("TOTAL", 4, 40.0),
        amount("39.00", 4),
    ];
    OcrPageInput { width: 800, height: 400, lines }
}

fn draft(amount_minor: i64, notes: &str, tag_ids: Vec<i64>) -> NewExpenseInput {
    NewExpenseInput {
        amount_minor,
        notes: notes.into(),
        spent_at: "2026-12-28T19:45:00+08:00".into(),
        tag_ids,
        currency_code: None,
        rate: None,
    }
}

fn code(error: FfiError) -> ErrorCode {
    match error {
        FfiError::Validation { code, .. } | FfiError::NotFound { code, .. } | FfiError::Storage { code, .. } => code,
    }
}

#[test]
fn a_page_of_ocr_lines_parses_to_rows_in_minor_units() {
    let parsed = parse_receipt(page(), MANILA.into(), "PHP".into()).unwrap();
    let rows: Vec<_> = parsed.rows.iter().map(|row| (row.kind, row.note.as_str(), row.amount_minor)).collect();
    assert_eq!(
        rows,
        [(ReceiptRowKindOut::Item, "PANCIT CANTON", 1_500), (ReceiptRowKindOut::Item, "SKYFLAKES · 2 × ₱12", 2_400)]
    );
    assert_eq!((parsed.rows[1].quantity_milli, parsed.rows[1].unit_price_minor), (Some(2_000), Some(1_200)));
    assert_eq!(parsed.total_minor, Some(3_900));
    assert_eq!(parsed.total_source, Some(ReceiptTotalSourceOut::Printed));
    assert!(parsed.total_printed && parsed.rows_match_total);
    assert_eq!(parsed.currency_code, "PHP");
    assert_eq!(parsed.store_name.as_deref(), Some("SARI-SARI NI ALING ROSA"));
    assert_eq!(parsed.problems, [ReceiptProblemOut::NoDate]);
}

#[test]
fn an_unknown_zone_or_currency_is_a_code() {
    let zone = parse_receipt(page(), "Mars/Olympus".into(), "PHP".into()).unwrap_err();
    assert_eq!(code(zone), ErrorCode::ZoneUnknown { zone_id: "Mars/Olympus".into() });
    let currency = parse_receipt(page(), MANILA.into(), "XYZ".into()).unwrap_err();
    assert_eq!(code(currency), ErrorCode::UnknownCurrency { code: "XYZ".into() });
}

#[test]
fn the_row_note_puts_the_shared_note_first_and_shortens_only_the_row() {
    let note = receipt_note("Kusina Verde".into(), "CHKN ADOBO · 2 × ₱195".into());
    assert_eq!((note.text.as_str(), note.shortened, note.fits), ("Kusina Verde · CHKN ADOBO · 2 × ₱195", false, true));
    let long = receipt_note("Kusina Verde".into(), "A".repeat(70));
    assert!(long.shortened && long.text.starts_with("Kusina Verde · ") && long.text.chars().count() == 64);
    assert_eq!(receipt_shared_note_max_chars(), 59);
}

#[test]
fn tags_and_duplicates_come_from_the_history() {
    let store = store("history");
    let past = store.create_expense(draft(39_000, "Kusina Verde · CHKN ADOBO", vec![0, 72]), MANILA.into()).unwrap();

    let tags = store.suggest_tags(vec!["CHKN ADOBO · 2 × ₱195".into(), "HALO-HALO".into()], None).unwrap();
    let first = tags[0].clone().unwrap();
    assert_eq!((first.tag_ids, first.matched, first.expense_id), (vec![0, 72], TagMatchOut::Same, past.id));
    assert!(tags[1].is_none());
    let by_store = store.suggest_tags(vec!["HALO-HALO".into()], Some("Kusina Verde".into())).unwrap();
    assert_eq!(by_store[0].clone().unwrap().matched, TagMatchOut::Store);

    let query = |spent_at: &str| DuplicateQueryInput {
        amount_minor: 39_000,
        currency_code: None,
        spent_at: spent_at.into(),
        note: "CHKN ADOBO".into(),
        shared_note: Some("Kusina Verde".into()),
    };
    let found = store.find_duplicates(vec![query("2026-12-20"), query("2026-12-29")], MANILA.into()).unwrap();
    assert_eq!(found.len(), 1);
    assert_eq!(
        (found[0].row_index, found[0].expense.id, found[0].expense.spent_on.as_str()),
        (1, past.id, "2026-12-28")
    );
    assert_eq!(found[0].matched, DuplicateMatchOut::Likely);
    let other_item = DuplicateQueryInput { note: "HALO-HALO".into(), ..query("2026-12-28") };
    let no_words = DuplicateQueryInput { note: String::new(), shared_note: None, ..query("2026-12-28") };
    let found = store.find_duplicates(vec![other_item, no_words], MANILA.into()).unwrap();
    let matched: Vec<_> = found.iter().map(|duplicate| (duplicate.row_index, duplicate.matched)).collect();
    assert_eq!(matched, [(1, DuplicateMatchOut::Possible)]);

    for amount_minor in [0, -39_000] {
        let row = DuplicateQueryInput { amount_minor, ..query("2026-12-28") };
        let refused = store.find_duplicates(vec![row], MANILA.into());
        assert_eq!(code(refused.err().unwrap()), ErrorCode::AmountNotPositive);
    }
}

#[test]
fn saving_drafts_is_all_or_nothing() {
    let store = store("save");
    let saved = store
        .save_expense_drafts(
            vec![
                draft(39_000, "Kusina Verde · CHKN ADOBO", vec![0]),
                draft(8_550, "Kusina Verde · Service Charge", vec![]),
            ],
            MANILA.into(),
        )
        .unwrap();
    assert_eq!(saved.iter().map(|record| record.amount_minor).collect::<Vec<_>>(), [39_000, 8_550]);
    assert_eq!(store.db_stats().unwrap().expense_count, 2);

    let refused = store.save_expense_drafts(vec![draft(100, "first", vec![]), draft(0, "zero", vec![])], MANILA.into());
    assert_eq!(code(refused.err().unwrap()), ErrorCode::AmountNotPositive);
    let too_long = store
        .save_expense_drafts(vec![draft(100, "first", vec![]), draft(100, &"x".repeat(65), vec![])], MANILA.into());
    assert_eq!(code(too_long.err().unwrap()), ErrorCode::NoteTooLong { max_chars: 64 });
    assert_eq!(store.db_stats().unwrap().expense_count, 2);
}
