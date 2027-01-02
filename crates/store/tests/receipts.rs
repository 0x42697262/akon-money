//! Store support for receipt import: the duplicate check and the atomic save of the reviewed rows
//! (tag suggestions: `tests/tag_suggestions.rs`).

#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use rusqlite::Connection;
use store::models::{BatchDuplicate, DuplicateMatch, DuplicateQuery, NewExpense};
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

fn manila() -> zone::DeviceZone {
    zone::DeviceZone::parse(MANILA).unwrap()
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

fn in_batch(rows: &[DuplicateQuery], photos: &[u32]) -> Vec<(usize, usize, DuplicateMatch)> {
    in_batch_kept(rows, photos, &vec![true; rows.len()])
}

fn in_batch_kept(rows: &[DuplicateQuery], photos: &[u32], kept: &[bool]) -> Vec<(usize, usize, DuplicateMatch)> {
    receipt_matches::within_batch(rows, photos, kept, "PHP", &manila())
        .unwrap()
        .iter()
        .map(|BatchDuplicate { row_index, matched, earlier_row }| (*row_index, *earlier_row, *matched))
        .collect()
}

#[test]
fn a_row_like_one_of_an_earlier_photo_in_the_same_batch_is_flagged_by_the_same_rule() {
    let rows = [
        from_store(39_000, "2026-12-28", "Kusina Verde", "CHKN ADOBO"),
        from_store(13_000, "2026-12-28", "Kusina Verde", "ICED TEA"),
        from_store(39_000, "2026-12-28T19:42:00+08:00", "Kusina Verde", "CHKN ADOBO"),
        query(13_000, "2026-12-29", ""),
        query(39_000, "2026-12-28", "HALO-HALO"),
        query(13_000, "2026-12-31", "ICED TEA"),
        DuplicateQuery { currency_code: Some("USD".into()), ..query(39_000, "2026-12-28", "CHKN ADOBO") },
        DuplicateQuery { currency_code: Some("PHP".into()), ..query(39_000, "2026-12-28", "CHKN ADOBO") },
    ];
    let photos = [0, 0, 1, 1, 2, 2, 2, 3];
    assert_eq!(
        in_batch(&rows, &photos),
        [(2, 0, DuplicateMatch::Likely), (3, 1, DuplicateMatch::Possible), (7, 2, DuplicateMatch::Likely)]
    );
}

#[test]
fn only_an_earlier_row_that_will_be_saved_is_a_candidate() {
    let adobo = || from_store(39_000, "2026-12-28", "Kusina Verde", "CHKN ADOBO");
    let rows = [adobo(), adobo(), adobo()];
    assert_eq!(
        in_batch_kept(&rows, &[0, 1, 2], &[true, true, true]),
        [(1, 0, DuplicateMatch::Likely), (2, 1, DuplicateMatch::Likely)]
    );
    assert_eq!(
        in_batch_kept(&rows, &[0, 1, 2], &[true, false, true]),
        [(1, 0, DuplicateMatch::Likely), (2, 0, DuplicateMatch::Likely)]
    );
    assert_eq!(in_batch_kept(&rows, &[0, 1, 2], &[false, true, true]), [(2, 1, DuplicateMatch::Likely)]);
    assert!(in_batch_kept(&rows, &[0, 1, 2], &[false, false, true]).is_empty());
    assert!(in_batch_kept(&rows[..2], &[0, 1], &[false]).is_empty(), "a row without a flag is never a candidate");
}

#[test]
fn rows_of_the_same_photo_never_flag_each_other() {
    let rows = [query(13_000, "2026-12-28", "ICED TEA"), query(13_000, "2026-12-28", "ICED TEA")];
    assert!(in_batch(&rows, &[4, 4]).is_empty());
    assert_eq!(in_batch(&rows, &[4, 5]), [(1, 0, DuplicateMatch::Likely)]);
    assert_eq!(in_batch(&rows, &[5, 4]), [(0, 1, DuplicateMatch::Likely)], "the later photo's row is the flagged one");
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
