//! Store support for receipt import: tag suggestions from history, the duplicate check and the
//! atomic save of the reviewed rows.

#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use rusqlite::Connection;
use store::models::{DuplicateMatch, DuplicateQuery, NewExpense, TagMatch};
use store::read::receipt_matches;
use store::write::expenses;
use support::{assert_register_matches_tables, count, mem, now, outbox_len, sign_up, DEVICE_A, MANILA};

fn add(conn: &mut Connection, amount_minor: u64, notes: &str, spent_at: &str, tags: &[i64]) -> i64 {
    let expense = NewExpense {
        amount_minor,
        notes: notes.into(),
        spent_at: spent_at.into(),
        tag_ids: tags.to_vec(),
        ..Default::default()
    };
    expenses::create(conn, &expense, now()).unwrap().id
}

fn rows(texts: &[&str]) -> Vec<String> {
    texts.iter().map(|text| (*text).to_string()).collect()
}

fn manila() -> zone::DeviceZone {
    zone::DeviceZone::parse(MANILA).unwrap()
}

#[test]
fn the_last_tags_used_for_the_same_item_are_suggested() {
    let mut conn = mem();
    add(&mut conn, 39_000, "Chkn Adobo", "2026-11-01T12:00:00+08:00", &[3]);
    let latest = add(&mut conn, 39_000, "Kusina Verde · CHKN-ADOBO · 2 × ₱195", "2026-12-01T12:00:00+08:00", &[0, 72]);
    add(&mut conn, 39_000, "chkn adobo", "2026-10-01T12:00:00+08:00", &[14]);

    let found = receipt_matches::tags(&conn, &rows(&["CHKN ADOBO · 2 × ₱195", "GARLIC RICE"]), None).unwrap();

    let first = found[0].as_ref().unwrap();
    assert_eq!((first.tag_ids.as_slice(), first.matched, first.expense_id), (&[0, 72][..], TagMatch::Same, latest));
    assert!(found[1].is_none());
}

#[test]
fn a_similar_item_is_matched_when_no_note_is_the_same() {
    let mut conn = mem();
    let similar = add(&mut conn, 5_000, "Iced tea large", "2026-12-01", &[14]);
    add(&mut conn, 5_000, "Milk tea", "2026-12-02", &[3]);

    let found = receipt_matches::tags(&conn, &rows(&["ICED TEA"]), None).unwrap();

    let suggestion = found[0].as_ref().unwrap();
    assert_eq!(
        (suggestion.tag_ids.as_slice(), suggestion.matched, suggestion.expense_id),
        (&[14][..], TagMatch::Similar, similar)
    );
}

#[test]
fn the_store_name_is_the_fallback_and_untagged_expenses_are_never_suggested() {
    let mut conn = mem();
    let store = add(&mut conn, 10_000, "Kusina Verde · Halo-halo", "2026-12-01", &[72]);
    add(&mut conn, 10_000, "Lechon kawali", "2026-12-05", &[]);

    let found = receipt_matches::tags(&conn, &rows(&["LECHON KAWALI", ""]), Some("KUSINA VERDE")).unwrap();

    for suggestion in &found {
        let suggestion = suggestion.as_ref().unwrap();
        assert_eq!(
            (suggestion.tag_ids.as_slice(), suggestion.matched, suggestion.expense_id),
            (&[72][..], TagMatch::Store, store)
        );
    }
    assert!(receipt_matches::tags(&conn, &rows(&["LECHON KAWALI"]), None).unwrap()[0].is_none());
}

#[test]
fn suggestions_stay_fast_and_deterministic_over_ten_thousand_expenses() {
    let mut conn = mem();
    let tx = conn.transaction().unwrap();
    for index in 0..10_000_i64 {
        tx.execute(
            "INSERT INTO expenses (amount_minor, currency_code, currency_exponent, notes, spent_at, created_at,
                 updated_at, main_amount_minor, main_currency_code, exchange_rate, rate_source, rate_date)
             VALUES (?1, 'PHP', 2, ?2, ?3, '2026-01-01', '2026-01-01', ?1, 'PHP', '1', 'same', '2026-01-01')",
            rusqlite::params![
                100 + index,
                format!("Item number {} shop {}", index % 700, index % 13),
                format!("2026-{:02}-{:02}", index % 12 + 1, index % 28 + 1)
            ],
        )
        .unwrap();
        tx.execute("INSERT INTO expense_tags (expense_id, tag_id) VALUES (last_insert_rowid(), ?1)", [index % 5])
            .unwrap();
    }
    tx.commit().unwrap();
    let queries: Vec<String> = (0..40).map(|index| format!("ITEM NUMBER {index} SHOP {}", index % 13)).collect();

    #[allow(clippy::disallowed_methods)]
    let started = std::time::Instant::now();
    let first = receipt_matches::tags(&conn, &queries, Some("Shop 3")).unwrap();
    let elapsed = started.elapsed();

    assert!(first.iter().all(Option::is_some));
    assert_eq!(first, receipt_matches::tags(&conn, &queries, Some("Shop 3")).unwrap());
    assert!(elapsed.as_secs() < 5, "{elapsed:?}");
}

fn query(amount_minor: u64, spent_at: &str, note: &str) -> DuplicateQuery {
    DuplicateQuery {
        amount_minor,
        currency_code: None,
        spent_at: spent_at.into(),
        note: note.into(),
        shared_note: None,
    }
}

fn from_store(amount_minor: u64, spent_at: &str, store: &str, note: &str) -> DuplicateQuery {
    DuplicateQuery { shared_note: Some(store.into()), ..query(amount_minor, spent_at, note) }
}

fn flagged(found: &[store::models::Duplicate]) -> Vec<(usize, i64, DuplicateMatch)> {
    found.iter().map(|duplicate| (duplicate.row_index, duplicate.expense.id, duplicate.matched)).collect()
}

#[test]
fn a_row_with_the_same_amount_a_close_date_and_a_similar_note_is_a_duplicate() {
    let mut conn = mem();
    let jollibee = add(&mut conn, 24_500, "Jollibee · Chickenjoy", "2026-12-12T13:00:00+08:00", &[0]);
    add(&mut conn, 24_500, "Jollibee · Chickenjoy", "2026-12-20T13:00:00+08:00", &[0]);
    add(&mut conn, 24_400, "Jollibee · Chickenjoy", "2026-12-12T13:00:00+08:00", &[0]);
    add(&mut conn, 24_500, "Mercury Drug", "2026-12-13", &[0]);

    let found = receipt_matches::duplicates(
        &conn,
        &[
            query(24_500, "2026-12-13", "CHICKENJOY"),
            query(24_500, "2026-12-15", "CHICKENJOY"),
            query(24_500, "2026-12-11T23:30:00+08:00", ""),
            query(99_900, "2026-12-12", "CHICKENJOY"),
        ],
        &manila(),
    )
    .unwrap();

    assert_eq!(flagged(&found), [(0, jollibee, DuplicateMatch::Likely), (2, jollibee, DuplicateMatch::Possible)]);
}

#[test]
fn different_items_from_the_same_store_or_same_priced_subscriptions_are_not_duplicates() {
    let mut conn = mem();
    add(&mut conn, 15_000, "Jollibee · Burger", "2026-12-12T13:00:00+08:00", &[]);
    add(&mut conn, 15_100, "Grab · to office", "2026-12-12T09:00:00+08:00", &[]);
    add(&mut conn, 15_200, "Netflix", "2026-12-12", &[]);
    let fries = add(&mut conn, 15_300, "Jollibee · Fries", "2026-12-12T13:00:00+08:00", &[]);

    let found = receipt_matches::duplicates(
        &conn,
        &[
            from_store(15_000, "2026-12-13", "Jollibee", "Fries"),
            from_store(15_100, "2026-12-13", "Grab", "to home"),
            query(15_200, "2026-12-13", "Spotify"),
            from_store(15_000, "2026-12-13", "Jollibee", "Jollibee · Fries"),
            from_store(15_300, "2026-12-13", "Jollibee", "FRIES"),
        ],
        &manila(),
    )
    .unwrap();

    assert_eq!(flagged(&found), [(4, fries, DuplicateMatch::Likely)]);
}

#[test]
fn a_row_without_item_words_is_only_a_possible_duplicate() {
    let mut conn = mem();
    let load = add(&mut conn, 1_250, "Load", "2026-12-12", &[]);
    let found = receipt_matches::duplicates(
        &conn,
        &[query(1_250, "2026-12-13", "12.5"), from_store(1_250, "2026-12-13", "Globe", "Globe")],
        &manila(),
    )
    .unwrap();
    assert_eq!(flagged(&found), [(0, load, DuplicateMatch::Possible), (1, load, DuplicateMatch::Possible)]);
}

#[test]
fn the_store_words_are_left_out_of_the_past_note_too() {
    let mut conn = mem();
    let bucket = add(&mut conn, 49_900, "Jollibee · Chickenjoy", "2026-12-12", &[]);
    let found = receipt_matches::duplicates(
        &conn,
        &[from_store(49_900, "2026-12-12", "Jollibee", "Chickenjoy Bucket")],
        &manila(),
    )
    .unwrap();
    assert_eq!(flagged(&found), [(0, bucket, DuplicateMatch::Likely)]);
}

#[test]
fn a_likely_match_beats_a_closer_possible_one_and_the_closest_date_wins_among_likely_ones() {
    let mut conn = mem();
    let fries_far = add(&mut conn, 9_900, "Fries", "2026-12-12", &[]);
    add(&mut conn, 9_900, "", "2026-12-13", &[]);
    let closer = add(&mut conn, 7_700, "Taxi", "2026-12-13", &[]);
    add(&mut conn, 7_700, "Taxi", "2026-12-14", &[]);

    let found = receipt_matches::duplicates(
        &conn,
        &[query(9_900, "2026-12-13", "FRIES"), query(7_700, "2026-12-13", "taxi")],
        &manila(),
    )
    .unwrap();

    assert_eq!(flagged(&found), [(0, fries_far, DuplicateMatch::Likely), (1, closer, DuplicateMatch::Likely)]);
}

#[test]
fn a_worded_row_against_a_past_expense_without_words_is_possible() {
    let mut conn = mem();
    let quick = add(&mut conn, 32_000, "", "2026-12-12T19:00:00+08:00", &[]);
    let found =
        receipt_matches::duplicates(&conn, &[from_store(32_000, "2026-12-12", "Kusina Verde", "Sinigang")], &manila())
            .unwrap();
    assert_eq!(flagged(&found), [(0, quick, DuplicateMatch::Possible)]);
}

#[test]
fn a_slip_is_likely_when_its_store_names_the_past_expense_and_possible_otherwise() {
    let mut conn = mem();
    let same_store = add(&mut conn, 125_050, "Mercury Drug · vitamins", "2026-12-12", &[]);
    let other_store = add(&mut conn, 88_800, "SM Supermarket", "2026-12-12", &[]);
    let found = receipt_matches::duplicates(
        &conn,
        &[from_store(125_050, "2026-12-12", "MERCURY DRUG", ""), from_store(88_800, "2026-12-12", "MERCURY DRUG", "")],
        &manila(),
    )
    .unwrap();
    assert_eq!(flagged(&found), [(0, same_store, DuplicateMatch::Likely), (1, other_store, DuplicateMatch::Possible)]);
}

#[test]
fn half_of_a_slips_store_words_in_the_past_note_is_enough_for_likely() {
    let mut conn = mem();
    let half = add(&mut conn, 64_000, "Mercury · vitamins", "2026-12-12", &[]);
    let none = add(&mut conn, 64_100, "Watsons · vitamins", "2026-12-12", &[]);
    let found = receipt_matches::duplicates(
        &conn,
        &[
            from_store(64_000, "2026-12-12", "MERCURY DRUG", ""),
            from_store(64_100, "2026-12-12", "MERCURY DRUG STORE", ""),
        ],
        &manila(),
    )
    .unwrap();
    assert_eq!(flagged(&found), [(0, half, DuplicateMatch::Likely), (1, none, DuplicateMatch::Possible)]);
}

#[test]
fn the_window_ends_one_local_day_either_side() {
    let mut conn = mem();
    add(&mut conn, 100, "Taxi", "2026-12-11T23:59:59+08:00", &[]);
    let start = add(&mut conn, 200, "Taxi", "2026-12-12T00:00:00+08:00", &[]);
    let end = add(&mut conn, 300, "Taxi", "2026-12-14T23:59:59+08:00", &[]);
    add(&mut conn, 400, "Taxi", "2026-12-15T00:00:00+08:00", &[]);

    let rows: Vec<DuplicateQuery> = [100, 200, 300, 400].map(|amount| query(amount, "2026-12-13", "taxi")).into();
    let found = receipt_matches::duplicates(&conn, &rows, &manila()).unwrap();

    assert_eq!(flagged(&found), [(1, start, DuplicateMatch::Likely), (2, end, DuplicateMatch::Likely)]);
}

#[test]
fn stored_expenses_are_dated_in_the_device_zone() {
    let mut conn = mem();
    let late = add(&mut conn, 9_900, "Taxi", "2026-12-11T17:00:00Z", &[]);
    let row = [query(9_900, "2026-12-13", "taxi")];

    assert_eq!(
        flagged(&receipt_matches::duplicates(&conn, &row, &manila()).unwrap()),
        [(0, late, DuplicateMatch::Likely)]
    );
    let utc = zone::DeviceZone::parse("UTC").unwrap();
    assert!(receipt_matches::duplicates(&conn, &row, &utc).unwrap().is_empty());
}

#[test]
fn the_store_and_the_receipt_note_share_one_length_limit() {
    let mut conn = mem();
    let limit = receipt::note::MAX_NOTE_CHARS;
    let fits = expenses::create_many(&mut conn, &[draft(100, &"n".repeat(limit), &[])], now());
    assert!(fits.is_ok());
    let over = expenses::create_many(&mut conn, &[draft(100, &"n".repeat(limit + 1), &[])], now());
    assert!(matches!(
        over.err().map(|error| error.code()),
        Some(store::error::ErrorCode::NoteTooLong { max_chars }) if max_chars == i64::try_from(limit).unwrap()
    ));
}

#[test]
fn the_duplicate_check_compares_amounts_in_the_rows_currency() {
    let mut conn = mem();
    let php = add(&mut conn, 10_000, "Taxi", "2026-12-12", &[]);
    let mut usd = query(10_000, "2026-12-12", "Taxi");
    usd.currency_code = Some("USD".into());

    assert!(receipt_matches::duplicates(&conn, &[usd], &manila()).unwrap().is_empty());
    let found = receipt_matches::duplicates(&conn, &[query(10_000, "2026-12-12", "taxi")], &manila()).unwrap();
    assert_eq!(found[0].expense.id, php);
    assert!(receipt_matches::duplicates(&conn, &[query(10_000, "someday", "taxi")], &manila()).is_err());
}

fn draft(amount_minor: u64, notes: &str, tags: &[i64]) -> NewExpense {
    NewExpense {
        amount_minor,
        notes: notes.into(),
        spent_at: "2026-12-28T19:45:00+08:00".into(),
        tag_ids: tags.to_vec(),
        ..Default::default()
    }
}

#[test]
fn saving_drafts_creates_every_row_in_one_transaction() {
    let mut conn = mem();
    let saved = expenses::create_many(
        &mut conn,
        &[
            draft(39_000, "Kusina Verde · CHKN ADOBO · 2 × ₱195", &[0]),
            draft(8_550, "Kusina Verde · Service Charge", &[]),
        ],
        now(),
    )
    .unwrap();

    assert_eq!(
        saved.iter().map(|record| (record.amount_minor, record.notes.as_str())).collect::<Vec<_>>(),
        [(39_000, "Kusina Verde · CHKN ADOBO · 2 × ₱195"), (8_550, "Kusina Verde · Service Charge")]
    );
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM expenses"), 2);
}

#[test]
fn a_draft_that_fails_midway_saves_nothing() {
    let mut conn = mem();
    for bad in [draft(0, "zero", &[]), draft(100, &"x".repeat(65), &[]), draft(100, "unknown tag", &[999_999])] {
        let result =
            expenses::create_many(&mut conn, &[draft(39_000, "first", &[0]), bad, draft(500, "third", &[])], now());
        assert!(result.is_err());
        assert_eq!(count(&conn, "SELECT COUNT(*) FROM expenses"), 0);
        assert_eq!(count(&conn, "SELECT COUNT(*) FROM expense_tags"), 0);
    }
}

#[test]
fn saved_drafts_are_captured_for_sync_like_any_create() {
    let mut conn = mem();
    sign_up(&mut conn, DEVICE_A);
    let before = outbox_len(&conn);

    expenses::create_many(&mut conn, &[draft(100, "one", &[0]), draft(200, "two", &[])], now()).unwrap();

    assert_eq!(outbox_len(&conn) - before, 2);
    assert_register_matches_tables(&conn);
    assert!(expenses::create_many(&mut conn, &[draft(300, "three", &[]), draft(0, "zero", &[])], now()).is_err());
    assert_eq!(outbox_len(&conn) - before, 2);
}
