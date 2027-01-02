//! Receipt import through the FFI facade: the OCR page in, rows out with `*_minor` money, the row
//! note, tag suggestions, duplicates and the atomic save.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

use akon_ffi::error::FfiError;
use akon_ffi::receipts::{
    parse_receipt, receipt_note, receipt_readability, receipt_shared_note_max_chars, BatchDuplicateOut,
    DuplicateMatchOut, DuplicateQueryInput, OcrLineInput, OcrPageInput, OcrPointInput, PayeeTagModeInput,
    ReasonPartOut, ReceiptConfirmationOut, ReceiptLineOut, ReceiptLineReasonOut, ReceiptProblemOut, ReceiptRowFlagOut,
    ReceiptRowKindOut, ReceiptTotalSourceOut, SuggestKindInput, SuggestQueryInput, SuggestReasonOut,
    SuggestSourceInput,
};
use akon_ffi::records::{NewExpenseInput, NewTagInput};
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
    let parsed = parse_receipt(page(), MANILA.into(), "PHP".into(), "USD".into()).unwrap();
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
    let zone = parse_receipt(page(), "Mars/Olympus".into(), "PHP".into(), "USD".into()).unwrap_err();
    assert_eq!(code(zone), ErrorCode::ZoneUnknown { zone_id: "Mars/Olympus".into() });
    let currency = parse_receipt(page(), MANILA.into(), "XYZ".into(), "USD".into()).unwrap_err();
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

const LIMIT: u32 = 3;
/// The 0.12.0 rule: every test written before decision 50 pins it.
const OLD: PayeeTagModeInput = PayeeTagModeInput::MostUsedTag;

fn item(note: &str) -> SuggestQueryInput {
    SuggestQueryInput {
        note: note.into(),
        payee: None,
        kind: SuggestKindInput::Item,
        exclude_expense_id: None,
        source: SuggestSourceInput::Scan,
    }
}

#[test]
fn tags_and_duplicates_come_from_the_history() {
    let store = store("history");
    let past = store.create_expense(draft(39_000, "Kusina Verde · CHKN ADOBO", vec![0, 72]), MANILA.into()).unwrap();

    let tags = store
        .suggest_tags(vec![item("CHKN ADOBO · 2 × ₱195"), item("HALO-HALO")], None, MANILA.into(), LIMIT, OLD)
        .unwrap();
    let same: Vec<_> = tags[0].iter().map(|found| (found.tag_id, found.reason.clone())).collect();
    let date = SuggestReasonOut::SameItem { date: "2026-12-28".into() };
    assert_eq!(same, [(0, date.clone()), (72, date)]);
    assert!(tags[1].is_empty());
    assert!(past.id > 0);
    let by_store =
        store.suggest_tags(vec![item("HALO-HALO")], Some("Kusina Verde".into()), MANILA.into(), LIMIT, OLD).unwrap();
    assert_eq!(by_store[0][0].reason, SuggestReasonOut::Store);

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
fn a_batch_flags_a_row_like_an_earlier_photo_s_row_and_reads_a_blurry_page() {
    let store = store("batch");
    let row = |note: &str, shared: Option<&str>| DuplicateQueryInput {
        amount_minor: 39_000,
        currency_code: None,
        spent_at: "2026-12-28".into(),
        note: note.into(),
        shared_note: shared.map(Into::into),
    };
    let found = store
        .find_duplicates_in_batch(
            vec![
                row("CHKN ADOBO", Some("Kusina Verde")),
                row("CHKN ADOBO", Some("Kusina Verde")),
                row("HALO-HALO", None),
            ],
            vec![0, 1, 1],
            vec![true, true, true],
            MANILA.into(),
        )
        .unwrap();
    assert_eq!(found, [BatchDuplicateOut { row_index: 1, matched: DuplicateMatchOut::Likely, earlier_row: 0 }]);
    let unchecked = store
        .find_duplicates_in_batch(
            vec![row("CHKN ADOBO", Some("Kusina Verde")), row("CHKN ADOBO", Some("Kusina Verde"))],
            vec![0, 1],
            vec![false, true],
            MANILA.into(),
        )
        .unwrap();
    assert!(unchecked.is_empty(), "an unchecked earlier copy is not a candidate");
    let refused = store.find_duplicates_in_batch(
        vec![DuplicateQueryInput { amount_minor: 0, ..row("CHKN ADOBO", None) }],
        vec![0],
        vec![true],
        MANILA.into(),
    );
    assert_eq!(code(refused.err().unwrap()), ErrorCode::AmountNotPositive);

    let blurry = OcrPageInput {
        width: 400,
        height: 800,
        lines: vec![OcrLineInput {
            text: "TOTAL 120.00".into(),
            score: 0.41,
            corners: vec![
                OcrPointInput { x_px: 10.0, y_px: 10.0 },
                OcrPointInput { x_px: 300.0, y_px: 10.0 },
                OcrPointInput { x_px: 300.0, y_px: 40.0 },
                OcrPointInput { x_px: 10.0, y_px: 40.0 },
            ],
        }],
    };
    let readability = receipt_readability(blurry);
    assert_eq!(readability.median, Some(0.41));
    assert!(readability.minimum > 0.41);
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

fn page_of(rows: &[(&str, Option<&str>)]) -> OcrPageInput {
    let mut lines = Vec::new();
    for (index, (label, amount)) in rows.iter().enumerate() {
        lines.push(line(label, index, 40.0));
        if let Some(amount) = amount {
            lines.push(line(amount, index, 760.0 - 18.0 * amount.chars().count() as f64));
        }
    }
    OcrPageInput { width: 800, height: 600, lines }
}

#[test]
fn the_shared_note_reaches_the_duplicate_check() {
    let store = store("shared");
    let past = store.create_expense(draft(15_500, "Kusina Verde · Halo halo", vec![]), MANILA.into()).unwrap();
    let row = |shared_note: Option<String>| DuplicateQueryInput {
        amount_minor: 15_500,
        currency_code: None,
        spent_at: "2026-12-28".into(),
        note: "HALO HALO".into(),
        shared_note,
    };
    let found = store.find_duplicates(vec![row(Some("Kusina Verde".into())), row(None)], MANILA.into()).unwrap();
    let matched: Vec<_> =
        found.iter().map(|duplicate| (duplicate.row_index, duplicate.expense.id, duplicate.matched)).collect();
    assert_eq!(matched, [(0, past.id, DuplicateMatchOut::Likely)]);
}

#[test]
fn a_row_above_the_printed_total_and_two_receipts_cross_the_boundary() {
    let above = page_of(&[("CAKE HOUSE", None), ("CHOCOLATE CAKE", Some("250.00")), ("TOTAL", Some("200.00"))]);
    let parsed = parse_receipt(above, MANILA.into(), "PHP".into(), "USD".into()).unwrap();
    let rows: Vec<_> = parsed.rows.iter().map(|row| (row.amount_minor, row.included, row.flags.clone())).collect();
    assert_eq!(rows, [(25_000, false, vec![ReceiptRowFlagOut::AboveTotal])]);
    assert!(parsed.problems.contains(&ReceiptProblemOut::RowsDifferFromTotal));

    let two = page_of(&[
        ("FIRST BAKERY", None),
        ("PANDESAL 10PCS", Some("50.00")),
        ("TOTAL", Some("50.00")),
        ("SECOND PHARMACY", None),
        ("BIOGESIC 10S", Some("45.00")),
        ("TOTAL", Some("45.00")),
    ]);
    let parsed = parse_receipt(two, MANILA.into(), "PHP".into(), "USD".into()).unwrap();
    assert!(parsed.problems.contains(&ReceiptProblemOut::SeveralReceipts), "{:?}", parsed.problems);
    let checked: Vec<_> = parsed.rows.iter().filter(|row| row.included).map(|row| row.amount_minor).collect();
    assert_eq!(checked, [5_000]);
    let unchecked: Vec<_> = parsed.rows.iter().filter(|row| !row.included).map(|row| row.amount_minor).collect();
    assert_eq!(unchecked, [4_500]);
}

fn two_columns(rows: &[(&str, &str, &str)]) -> OcrPageInput {
    let mut lines = vec![line("Activity", 0, 40.0)];
    for (index, (label, first, second)) in rows.iter().enumerate() {
        let row = index + 1;
        lines.push(line(label, row, 40.0));
        if !first.is_empty() {
            lines.push(line(first, row, 620.0 - 18.0 * first.chars().count() as f64));
        }
        lines.push(line(second, row, 760.0 - 18.0 * second.chars().count() as f64));
    }
    OcrPageInput { width: 800, height: 600, lines }
}

#[test]
fn the_review_flags_cross_the_boundary() {
    let mixed = two_columns(&[
        ("Dec 20  SM SUPERMARKET", "", "2,345.00"),
        ("Dec 21  LAZADA", "", "-899.00"),
        ("Dec 22  SHOPEE", "", "-300.00"),
    ]);
    let parsed = parse_receipt(mixed, MANILA.into(), "PHP".into(), "USD".into()).unwrap();
    assert!(parsed.problems.contains(&ReceiptProblemOut::AmbiguousSigns), "{:?}", parsed.problems);
    let credits: Vec<_> = parsed.rows.iter().map(|row| (row.amount_minor, row.included, row.flags.clone())).collect();
    assert_eq!(
        credits,
        [
            (234_500, false, vec![ReceiptRowFlagOut::MaybeCredit]),
            (89_900, true, Vec::new()),
            (30_000, true, Vec::new())
        ]
    );

    let balance = two_columns(&[
        ("Dec 20  GROCERY MART", "-1,234.50", "28,765.50"),
        ("Dec 21  INSTAPAY IN", "+25,000.00", "53,765.50"),
        ("Dec 22  MERALCO", "-3,210.00", "50,555.50"),
    ]);
    let parsed = parse_receipt(balance, MANILA.into(), "PHP".into(), "USD".into()).unwrap();
    let checked: Vec<_> = parsed.rows.iter().filter(|row| row.included).map(|row| row.amount_minor).collect();
    assert_eq!(checked, [123_450, 321_000]);
    let mut balances: Vec<_> = parsed
        .rows
        .iter()
        .filter(|row| row.flags == [ReceiptRowFlagOut::MaybeBalance])
        .map(|row| (row.amount_minor, row.included))
        .collect();
    balances.sort_unstable();
    assert_eq!(balances, [(2_876_550, false), (5_055_550, false), (5_376_550, false)]);
    assert!(parsed.problems.contains(&ReceiptProblemOut::PossibleBalances));
    let credit = ReceiptLineOut {
        label: "Dec 21 INSTAPAY IN".into(),
        amount_minor: 2_500_000,
        reason: ReceiptLineReasonOut::Credit,
    };
    assert!(parsed.lines.contains(&credit), "{:?}", parsed.lines);
}

#[test]
fn every_amount_on_the_page_is_a_row_or_a_line_at_the_boundary() {
    let tokens = receipt::parse::money_tokens(&receipt::OcrPage::from(page()), 2);
    let parsed = parse_receipt(page(), MANILA.into(), "PHP".into(), "USD".into()).unwrap();
    assert_eq!(tokens.len(), parsed.rows.len() + parsed.lines.len());
    assert!(parsed.rows.iter().all(|row| row.included == row.flags.is_empty()));
    let reasons: Vec<_> = parsed.lines.iter().map(|line| (line.amount_minor, line.reason)).collect();
    assert_eq!(reasons, [(1_200, ReceiptLineReasonOut::UnitPrice), (3_900, ReceiptLineReasonOut::Total)]);
}

fn confirmation(status: &str) -> OcrPageInput {
    let amount = |text: &str, row: usize| line(text, row, 760.0 - 18.0 * text.chars().count() as f64);
    let lines = vec![
        line(status, 0, 280.0),
        line("PHP 1,250.00", 1, 300.0),
        line("To", 6, 40.0),
        amount("MARIA SANTOS", 6),
        line("Acct. No.: 000111222333", 7, 40.0),
        line("Transfer Amount", 2, 40.0),
        amount("PHP 1,250.00", 2),
        line("Transfer Fee", 3, 40.0),
        amount("PHP 15.00", 3),
        line("Total Amount", 4, 40.0),
        amount("PHP 1,265.00", 4),
        line("Reference Number", 5, 40.0),
        amount("123456", 5),
    ];
    OcrPageInput { width: 800, height: 400, lines }
}

#[test]
fn a_transfer_confirmation_crosses_as_one_row_and_a_fee_row() {
    let parsed =
        parse_receipt(confirmation("Transfer Successful!"), MANILA.into(), "PHP".into(), "USD".into()).unwrap();
    let rows: Vec<_> =
        parsed.rows.iter().map(|row| (row.kind, row.note.as_str(), row.amount_minor, row.included)).collect();
    assert_eq!(
        rows,
        [
            (ReceiptRowKindOut::Item, "Transfer · MARIA SANTOS", 125_000, true),
            (ReceiptRowKindOut::Service, "Fee · MARIA SANTOS", 1_500, true)
        ]
    );
    assert_eq!(parsed.payee.as_deref(), Some("MARIA SANTOS"));
    let reasons: Vec<_> = parsed.lines.iter().map(|line| (line.amount_minor, line.reason)).collect();
    assert_eq!(reasons, [(125_000, ReceiptLineReasonOut::Repeated), (126_500, ReceiptLineReasonOut::Total)]);
    assert!(parsed.total_printed && parsed.rows_match_total);
    assert_eq!(parsed.store_name, None);
    assert_eq!(parsed.confirmation, Some(ReceiptConfirmationOut::Transfer));
    let receipt = parse_receipt(page(), MANILA.into(), "PHP".into(), "USD".into()).unwrap();
    assert_eq!((receipt.confirmation, receipt.payee), (None, None));
}

fn tag(name: &str) -> NewTagInput {
    NewTagInput { id: None, name: name.into(), color: "#8E8E93".into(), category: "Other".into(), is_transfer: false }
}

#[test]
fn a_scanned_fee_learns_per_payee_and_every_reason_crosses_as_a_code() {
    let store = store("fee-memory");
    let fees = store.list_tags().unwrap().into_iter().find(|tag| tag.name == "Fees").unwrap();
    let bank = store.create_tag(tag("Bank Fees")).unwrap();
    let mp2 = store.create_tag(tag("MP2")).unwrap();
    let fee = || SuggestQueryInput {
        note: "Fee · Pag-IBIG MP2".into(),
        payee: Some("Pag-IBIG MP2".into()),
        kind: SuggestKindInput::Fee,
        exclude_expense_id: None,
        source: SuggestSourceInput::Scan,
    };
    let amount = SuggestQueryInput {
        note: "Transfer · Pag-IBIG MP2".into(),
        payee: Some("Pag-IBIG MP2".into()),
        kind: SuggestKindInput::Item,
        exclude_expense_id: None,
        source: SuggestSourceInput::Scan,
    };
    let first = store.suggest_tags(vec![fee(), amount.clone()], None, MANILA.into(), LIMIT, OLD).unwrap();
    assert_eq!((first[0][0].tag_id, first[0][0].reason.clone()), (fees.id, SuggestReasonOut::TagName));
    assert_eq!((first[1][0].tag_id, first[1][0].reason.clone()), (mp2.id, SuggestReasonOut::TagName));
    assert!(first.iter().all(|row| row.len() <= LIMIT as usize));

    store.create_expense(draft(1_500, "Fee · Pag-IBIG MP2", vec![bank.id]), MANILA.into()).unwrap();
    store.create_expense(draft(1_500, "Fee · Pag-IBIG MP2", vec![bank.id]), MANILA.into()).unwrap();
    let learned = store.suggest_tags(vec![fee()], None, MANILA.into(), LIMIT, OLD).unwrap();
    assert_eq!(learned[0][0].tag_id, bank.id);
    assert_eq!(
        learned[0][0].reason,
        SuggestReasonOut::LearnedPayeeFee { payee: "Pag-IBIG MP2".into(), count: 2, set: false }
    );
    let zone = store.suggest_tags(vec![fee()], None, "Mars/Olympus".into(), LIMIT, OLD).unwrap_err();
    assert_eq!(code(zone), ErrorCode::ZoneUnknown { zone_id: "Mars/Olympus".into() });
}

#[test]
fn a_failed_transfer_and_money_received_cross_unchecked_with_their_codes() {
    for (status, flag, problem) in [
        ("Transfer Failed!", ReceiptRowFlagOut::TransferFailed, ReceiptProblemOut::TransferFailed),
        ("Money received", ReceiptRowFlagOut::MoneyReceived, ReceiptProblemOut::MoneyReceived),
    ] {
        let parsed = parse_receipt(confirmation(status), MANILA.into(), "PHP".into(), "USD".into()).unwrap();
        assert!(parsed.rows.iter().all(|row| !row.included && row.flags == [flag]), "{status}");
        assert!(parsed.problems.contains(&problem), "{status}: {:?}", parsed.problems);
    }
}

#[test]
fn a_restored_backup_is_what_the_next_suggestion_reads() {
    let store = store("restore-cache");
    let electricity = 21;
    let internet = 23;
    store.create_expense(draft(312_000, "Meralco", vec![electricity]), MANILA.into()).unwrap();
    let ids = |store: &Store| -> Vec<i64> {
        store.suggest_tags(vec![item("Meralco")], None, MANILA.into(), LIMIT, OLD).unwrap()[0]
            .iter()
            .map(|found| found.tag_id)
            .collect()
    };
    assert_eq!(ids(&store), [electricity]);
    let dir = std::env::temp_dir().join(format!("akon_ffi_receipts_{}_restore-cache-copy", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let backup = dir.join("backup.db").to_string_lossy().to_string();
    if std::path::Path::new(&backup).exists() {
        std::fs::remove_file(&backup).unwrap();
    }
    store.snapshot_db(backup.clone()).unwrap();
    for _ in 0..3 {
        store.create_expense(draft(150_000, "Meralco", vec![internet]), MANILA.into()).unwrap();
    }
    assert_eq!(ids(&store)[0], internet);
    store.restore_db(backup).unwrap();
    assert_eq!(ids(&store), [electricity], "the kept index never outlives a restore");
}

#[test]
fn the_usual_window_crosses_for_the_settings_text() {
    assert_eq!(akon_ffi::receipts::payee_usual_window(), 20);
    assert_eq!(
        usize::try_from(akon_ffi::receipts::payee_usual_window()).unwrap(),
        store::read::tag_suggestions::USUAL_WINDOW
    );
}

#[test]
fn a_payee_set_crosses_whole_with_its_count_in_every_mode() {
    let store = store("payee-sets");
    let ids: Vec<i64> = ["Zed Rent", "Zed Family", "Zed Housing", "Zed Monthly"]
        .into_iter()
        .map(|name| store.create_tag(tag(name)).unwrap().id)
        .collect();
    for _ in 0..2 {
        store.create_expense(draft(900_000, "Transfer · Zed Cruz", ids.clone()), MANILA.into()).unwrap();
    }
    store.create_expense(draft(900_000, "Transfer · Zed Cruz", ids[..1].to_vec()), MANILA.into()).unwrap();
    let query = || SuggestQueryInput {
        note: "Transfer · Zed Cruz".into(),
        payee: Some("Zed Cruz".into()),
        kind: SuggestKindInput::Item,
        exclude_expense_id: None,
        source: SuggestSourceInput::Scan,
    };
    let found = |mode| store.suggest_tags(vec![query()], None, MANILA.into(), LIMIT, mode).unwrap().remove(0);
    let usual = found(PayeeTagModeInput::UsualTags);
    assert_eq!(
        usual.iter().map(|found| found.tag_id).collect::<Vec<_>>(),
        ids,
        "a limit of {LIMIT} never cuts the set"
    );
    let set = SuggestReasonOut::LearnedPayee { payee: "Zed Cruz".into(), count: 2, set: true };
    assert!(usual.iter().all(|found| found.reason == set), "{usual:?}");
    assert_eq!(found(PayeeTagModeInput::MostCommonSet), usual);
    let old = found(OLD);
    assert_eq!(old.len(), LIMIT as usize);
    assert_eq!(old[0].reason, SuggestReasonOut::LearnedPayee { payee: "Zed Cruz".into(), count: 3, set: false });
}

#[test]
fn a_named_tag_and_its_companions_cross_as_one_merged_group() {
    let store = store("merged-group");
    let zed = store.create_tag(tag("Zed")).unwrap();
    let card = store.create_tag(tag("CC Payment")).unwrap();
    for notes in ["Steam wallet", "", "Music plan"] {
        store.create_expense(draft(50_000, notes, vec![zed.id, card.id]), MANILA.into()).unwrap();
    }
    store.create_expense(draft(50_000, "Payment · ZED", vec![card.id]), MANILA.into()).unwrap();
    let query = SuggestQueryInput {
        note: "Payment · ZED".into(),
        payee: Some("ZED".into()),
        kind: SuggestKindInput::Item,
        exclude_expense_id: None,
        source: SuggestSourceInput::Scan,
    };
    let merged = SuggestReasonOut::Merged {
        parts: vec![ReasonPartOut::TagName, ReasonPartOut::Companions { tags: vec!["CC Payment".into()] }],
    };
    for mode in [PayeeTagModeInput::UsualTags, PayeeTagModeInput::MostUsedTag, PayeeTagModeInput::MostCommonSet] {
        let found = store.suggest_tags(vec![query.clone()], None, MANILA.into(), 1, mode).unwrap().remove(0);
        assert_eq!(
            found.into_iter().map(|found| (found.tag_id, found.reason)).collect::<Vec<_>>(),
            [(zed.id, merged.clone()), (card.id, merged.clone())],
            "{mode:?}: a limit of 1 never cuts the group"
        );
    }
}

#[test]
fn only_an_editor_query_lets_a_whole_note_part_stand_in_for_the_payee() {
    let store = store("merged-source");
    let zed = store.create_tag(tag("Zed")).unwrap();
    let card = store.create_tag(tag("CC Payment")).unwrap();
    for notes in ["Steam wallet", "", "Music plan"] {
        store.create_expense(draft(50_000, notes, vec![zed.id, card.id]), MANILA.into()).unwrap();
    }
    let ask = |source| {
        let query = SuggestQueryInput { source, ..item("zed") };
        store.suggest_tags(vec![query], None, MANILA.into(), LIMIT, OLD).unwrap().remove(0)
    };
    let typed = ask(SuggestSourceInput::Editor);
    assert!(typed.iter().take(2).all(|found| matches!(found.reason, SuggestReasonOut::Merged { .. })), "{typed:?}");
    assert_eq!(typed.iter().map(|found| found.tag_id).take(2).collect::<Vec<_>>(), [zed.id, card.id]);
    let receipt_row = ask(SuggestSourceInput::Scan);
    assert_eq!(
        receipt_row.first().map(|found| (found.tag_id, found.reason.clone())),
        Some((zed.id, SuggestReasonOut::TagName))
    );
}

fn statement() -> OcrPageInput {
    let amount = |text: &str, row: usize| line(text, row, 760.0 - 18.0 * text.len() as f64);
    let lines = vec![
        line("Dec 27, 2026", 0, 40.0),
        line("NETFLIX.COM USD 15.49", 1, 40.0),
        amount("899.00", 1),
        line("JOLLIBEE", 2, 40.0),
        amount("245.00", 2),
    ];
    OcrPageInput { width: 800, height: 300, lines }
}

#[test]
fn a_pair_is_decided_by_the_stored_rate_of_its_day() {
    let offline = store("pair_offline");
    let parsed = offline.read_receipt(statement(), MANILA.into()).unwrap();
    let rows: Vec<_> =
        parsed.rows.iter().map(|row| (row.amount_minor, row.currency_code.as_str(), row.included)).collect();
    assert_eq!(rows, [(1_549, "USD", true), (24_500, "PHP", true)]);
    assert!(parsed.rows[0].currency_unsure, "no rate checked the pair: the printed dollars stand, amber");
    assert_eq!(parsed.rows[0].main_amount_minor, None);
    assert!(parsed
        .lines
        .iter()
        .any(|line| line.reason == ReceiptLineReasonOut::Converted && line.amount_minor == 89_900));
    assert_eq!(parsed.rate_needs.len(), 1);
    assert_eq!(
        (parsed.rate_needs[0].from_code.as_str(), parsed.rate_needs[0].rate_date.as_str()),
        ("USD", "2026-12-27")
    );

    let stored = store("pair_stored");
    stored
        .remember_rate(
            "USD".into(),
            "PHP".into(),
            akon_ffi::records::RateInputRecord {
                rate: "58.15".into(),
                source: akon_ffi::records::RateSourceInput::Ecb,
                date: "2026-12-25".into(),
            },
        )
        .unwrap();
    let parsed = stored.read_receipt(statement(), MANILA.into()).unwrap();
    let netflix = &parsed.rows[0];
    assert_eq!((netflix.amount_minor, netflix.currency_code.as_str()), (1_549, "USD"));
    assert_eq!((netflix.main_amount_minor, netflix.exact_rate.as_deref()), (Some(89_900), Some("58.0374")));
    assert!(!netflix.currency_unsure);
    assert_eq!((parsed.rows[1].currency_code.as_str(), parsed.rows[1].currency_unsure), ("PHP", false));
}
