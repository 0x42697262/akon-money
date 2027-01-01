//! The one tag-suggestion core (decisions 39 to 49): note words, payee words and the row kind in,
//! ranked tags out, each with a reason. The memory is the tagged expense history itself.

#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use rusqlite::Connection;
use store::models::{NewExpense, SuggestKind, SuggestQuery, SuggestReason, SuggestedTag};
use store::read::tag_suggestions::{self, Cache};
use store::write::expenses;
use support::{mem, now, scratch_dir, MANILA};

const MP2: i64 = 1;
const FEES: i64 = 2;
const BANK_FEES: i64 = 3;
const ELECTRICITY: i64 = 4;
const SHOPPING: i64 = 5;
const GROCERIES: i64 = 6;
const TAXES: i64 = 7;
const BILLS_FEE: i64 = 8;
const DINING: i64 = 9;
const SNACKS: i64 = 10;

/// A database with only made-up tags.
fn fresh() -> Connection {
    let conn = mem();
    conn.execute("DELETE FROM tags", []).unwrap();
    for (id, name) in [
        (MP2, "MP2"),
        (FEES, "Fees"),
        (BANK_FEES, "Bank Fees"),
        (ELECTRICITY, "Electricity"),
        (SHOPPING, "Shopping"),
        (GROCERIES, "Groceries"),
        (TAXES, "Taxes"),
        (BILLS_FEE, "Bills Payment Fee"),
        (DINING, "Dining Out"),
        (SNACKS, "Snacks"),
    ] {
        conn.execute(
            "INSERT INTO tags (id, name, color, category, is_transfer, created_at, updated_at)
             VALUES (?1, ?2, '#8E8E93', 'Other', 0, '2026-01-01', '2026-01-01')",
            rusqlite::params![id, name],
        )
        .unwrap();
    }
    conn
}

fn add(conn: &mut Connection, notes: &str, spent_at: &str, tags: &[i64]) -> i64 {
    let expense = NewExpense {
        amount_minor: 1_000,
        notes: notes.into(),
        spent_at: spent_at.into(),
        tag_ids: tags.to_vec(),
        ..Default::default()
    };
    expenses::create(conn, &expense, now()).unwrap().id
}

fn zone() -> zone::DeviceZone {
    zone::DeviceZone::parse(MANILA).unwrap()
}

fn item(note: &str) -> SuggestQuery {
    SuggestQuery { note: note.into(), payee: None, kind: SuggestKind::Item, exclude_expense_id: None }
}

fn scanned(note: &str, payee: &str, kind: SuggestKind) -> SuggestQuery {
    SuggestQuery { note: note.into(), payee: Some(payee.into()), kind, exclude_expense_id: None }
}

fn suggest(conn: &Connection, query: SuggestQuery) -> Vec<SuggestedTag> {
    tag_suggestions::suggest(conn, &[query], None, &zone()).unwrap().remove(0)
}

fn first(conn: &Connection, query: SuggestQuery) -> Option<(i64, SuggestReason)> {
    suggest(conn, query).into_iter().next().map(|found| (found.tag_id, found.reason))
}

fn ids(found: &[SuggestedTag]) -> Vec<i64> {
    found.iter().map(|found| found.tag_id).collect()
}

#[test]
fn generic_words_never_match_past_notes() {
    let mut conn = fresh();
    add(&mut conn, "Transfer", "2026-12-12", &[SHOPPING]);
    add(&mut conn, "Payment · Meralco", "2026-12-20", &[ELECTRICITY]);
    add(&mut conn, "Fee", "2026-12-21", &[GROCERIES]);
    add(&mut conn, "Service charge", "2026-12-22", &[DINING]);

    assert_eq!(suggest(&conn, item("Transfer")), []);
    assert_eq!(suggest(&conn, scanned("Payment · SPX Express", "SPX Express", SuggestKind::Item)), []);
    assert_eq!(suggest(&conn, item("Payment")), []);
    let fee = suggest(
        &conn,
        SuggestQuery { note: "Fee".into(), payee: None, kind: SuggestKind::Fee, exclude_expense_id: None },
    );
    assert!(fee.iter().all(|found| found.reason == SuggestReason::TagName), "{fee:?}");
    assert!(!ids(&fee).contains(&GROCERIES), "{fee:?}");
    let service = suggest(
        &conn,
        SuggestQuery {
            note: "Service charge".into(),
            payee: None,
            kind: SuggestKind::Service,
            exclude_expense_id: None,
        },
    );
    assert!(!ids(&service).contains(&DINING), "{service:?}");
}

#[test]
fn a_payee_word_matches_a_tag_name_whole_and_in_any_case() {
    let conn = fresh();
    let found = first(&conn, scanned("Transfer · Pag-IBIG MP2", "Pag-IBIG MP2", SuggestKind::Item));
    assert_eq!(found, Some((MP2, SuggestReason::TagName)));
    assert_eq!(first(&conn, item("grocery run")), Some((GROCERIES, SuggestReason::TagName)));
    assert_eq!(first(&conn, item("snack")), Some((SNACKS, SuggestReason::TagName)));
    assert_eq!(first(&conn, item("dining")), None, "every word of a tag name must be there");
    assert_eq!(first(&conn, item("mp")), None, "whole words only");
    assert_eq!(first(&conn, item("Dining out with friends")), Some((DINING, SuggestReason::TagName)));
}

#[test]
fn a_fee_row_suggests_the_tag_named_for_fees_and_then_learns_per_payee() {
    let mut conn = fresh();
    let fee = || scanned("Fee · Pag-IBIG MP2", "Pag-IBIG MP2", SuggestKind::Fee);
    let found = suggest(&conn, fee());
    assert_eq!(found.first().map(|found| (found.tag_id, found.reason.clone())), Some((FEES, SuggestReason::TagName)));
    assert!(!ids(&found).contains(&MP2), "a fee never takes the payee's own tag: {found:?}");

    for day in 1..=4 {
        add(&mut conn, "Fee · Pag-IBIG MP2", &format!("2026-12-0{day}"), &[BANK_FEES]);
    }
    let learned = SuggestReason::LearnedPayeeFee { payee: "Pag-IBIG MP2".into(), count: 4 };
    assert_eq!(first(&conn, fee()), Some((BANK_FEES, learned)));

    let other = first(&conn, scanned("Fee · Meralco", "Meralco", SuggestKind::Fee));
    assert_eq!(other, Some((FEES, SuggestReason::TagName)), "the memory is per payee");
    let amount = first(&conn, scanned("Transfer · Pag-IBIG MP2", "Pag-IBIG MP2", SuggestKind::Item));
    assert_eq!(amount, Some((MP2, SuggestReason::TagName)), "a fee's memory never tags the amount row");
    let tax = first(
        &conn,
        SuggestQuery { note: "VAT".into(), payee: None, kind: SuggestKind::Tax, exclude_expense_id: None },
    );
    assert_eq!(tax, Some((TAXES, SuggestReason::TagName)));
}

#[test]
fn a_payee_suggests_the_tag_used_for_it_most_with_the_count() {
    let mut conn = fresh();
    for day in 1..=3 {
        add(&mut conn, "Payment · Meralco", &format!("2026-11-0{day}"), &[ELECTRICITY]);
    }
    add(&mut conn, "Meralco", "2026-12-01", &[SHOPPING]);
    add(&mut conn, "Payment · Meralco", "2026-12-02", &[]);

    let found = suggest(&conn, scanned("Payment · Meralco", "Meralco", SuggestKind::Item));
    assert_eq!(found[0].tag_id, ELECTRICITY);
    assert_eq!(found[0].reason, SuggestReason::LearnedPayee { payee: "Meralco".into(), count: 3 });
    assert_eq!(found[1].tag_id, SHOPPING);
    assert_eq!(found[1].reason, SuggestReason::LearnedPayee { payee: "Meralco".into(), count: 1 });
}

#[test]
fn the_latest_wins_a_tie_and_untagged_expenses_never_count() {
    let mut conn = fresh();
    add(&mut conn, "Payment · Meralco", "2026-11-01", &[SHOPPING]);
    add(&mut conn, "Payment · Meralco", "2026-12-01", &[ELECTRICITY]);
    add(&mut conn, "Payment · Meralco", "2026-12-24", &[]);

    let found = suggest(&conn, scanned("Payment · Meralco", "Meralco", SuggestKind::Item));
    assert_eq!(ids(&found), [ELECTRICITY, SHOPPING]);
}

#[test]
fn the_last_tags_used_for_the_same_item_are_suggested() {
    let mut conn = mem();
    add(&mut conn, "Chkn Adobo", "2026-11-01T12:00:00+08:00", &[3]);
    let latest = add(&mut conn, "Kusina Verde · CHKN-ADOBO · 2 × ₱195", "2026-12-01T12:00:00+08:00", &[0, 72]);
    add(&mut conn, "chkn adobo", "2026-10-01T12:00:00+08:00", &[14]);

    let found =
        tag_suggestions::suggest(&conn, &[item("CHKN ADOBO · 2 × ₱195"), item("GARLIC RICE")], None, &zone()).unwrap();

    let date = chrono::NaiveDate::from_ymd_opt(2026, 12, 1).unwrap();
    let same: Vec<(i64, SuggestReason, Option<i64>)> =
        found[0].iter().take(2).map(|found| (found.tag_id, found.reason.clone(), found.expense_id)).collect();
    assert_eq!(
        same,
        [(0, SuggestReason::SameItem { date }, Some(latest)), (72, SuggestReason::SameItem { date }, Some(latest))]
    );
    assert!(found[1].is_empty(), "{:?}", found[1]);
}

#[test]
fn a_similar_item_is_matched_when_no_note_is_the_same() {
    let mut conn = mem();
    let similar = add(&mut conn, "Iced tea large", "2026-12-01", &[14]);
    add(&mut conn, "Milk tea", "2026-12-02", &[3]);

    let found = suggest(&conn, item("ICED TEA"));

    assert_eq!(
        found.first().map(|found| (found.tag_id, found.reason.clone(), found.expense_id)),
        Some((14, SuggestReason::Similar { note: "Iced tea large".into() }, Some(similar)))
    );
}

#[test]
fn the_store_name_is_the_fallback_and_untagged_expenses_are_never_suggested() {
    let mut conn = mem();
    let store = add(&mut conn, "Kusina Verde · Halo-halo", "2026-12-01", &[72]);
    add(&mut conn, "Lechon kawali", "2026-12-05", &[]);

    let found =
        tag_suggestions::suggest(&conn, &[item("LECHON KAWALI"), item("")], Some("KUSINA VERDE"), &zone()).unwrap();

    for row in &found {
        assert_eq!(
            row.first().map(|found| (found.tag_id, found.reason.clone(), found.expense_id)),
            Some((72, SuggestReason::Store, Some(store)))
        );
    }
    assert!(suggest(&conn, item("LECHON KAWALI")).is_empty());
}

#[test]
fn the_cache_sees_every_write_and_gives_what_a_fresh_build_gives() {
    let mut conn = fresh();
    let mut cache = Cache::default();
    let query = || [scanned("Payment · Meralco", "Meralco", SuggestKind::Item)];
    assert_eq!(cache.suggest(&conn, &query(), None, &zone()).unwrap(), [vec![]]);

    let id = add(&mut conn, "Payment · Meralco", "2026-12-01", &[ELECTRICITY]);
    let cached = cache.suggest(&conn, &query(), None, &zone()).unwrap();
    assert_eq!(ids(&cached[0]), [ELECTRICITY]);
    assert_eq!(cached, tag_suggestions::suggest(&conn, &query(), None, &zone()).unwrap());

    conn.execute("UPDATE expense_tags SET tag_id = ?1 WHERE expense_id = ?2", rusqlite::params![SHOPPING, id]).unwrap();
    assert_eq!(ids(&cache.suggest(&conn, &query(), None, &zone()).unwrap()[0]), [SHOPPING]);
    conn.execute("UPDATE tags SET name = 'Meralco' WHERE id = ?1", [GROCERIES]).unwrap();
    let renamed = cache.suggest(&conn, &query(), None, &zone()).unwrap();
    assert_eq!(renamed, tag_suggestions::suggest(&conn, &query(), None, &zone()).unwrap());
    assert!(ids(&renamed[0]).contains(&GROCERIES), "{renamed:?}");
}

const GENERIC_NOTES: &[&str] = &["Transfer", "Payment", "Fee", "Tax", "VAT", "Service charge", "Transfer · Fee"];
const WORDS: &[&str] = &["meralco", "mp2", "adobo", "rice", "grab", "fee", "transfer", "payment", "tea", "pldt"];

fn note_strategy() -> impl proptest::strategy::Strategy<Value = String> {
    use proptest::strategy::Strategy;
    proptest::collection::vec(proptest::sample::select(WORDS), 1..4).prop_map(|words| words.join(" "))
}

proptest::proptest! {
    #![proptest_config(proptest::prelude::ProptestConfig::with_cases(48))]

    /// Whatever the history, a note of generic words alone never matches a past note, the same
    /// query gives the same answer, and the cache gives what a fresh build gives.
    #[test]
    fn suggestions_are_deterministic_and_generic_notes_match_only_tag_names(
        history in proptest::collection::vec(
            (note_strategy(), proptest::sample::select(GENERIC_NOTES), 0_i64..11, 1_u32..28, proptest::bool::ANY),
            0..24,
        ),
        query in note_strategy(),
        generic in proptest::sample::select(GENERIC_NOTES),
    ) {
        let mut conn = fresh();
        for (words, word, tag, day, prefixed) in &history {
            let note = if *prefixed { format!("{word} · {words}") } else { words.clone() };
            let tags: Vec<i64> = (*tag > 0).then_some(*tag).into_iter().collect();
            add(&mut conn, &note, &format!("2026-12-{day:02}"), &tags);
        }
        for kind in [SuggestKind::Item, SuggestKind::Fee, SuggestKind::Tax, SuggestKind::Service] {
            let lone = suggest(&conn, SuggestQuery { note: generic.into(), payee: None, kind, exclude_expense_id: None });
            proptest::prop_assert!(lone.iter().all(|found| found.reason == SuggestReason::TagName), "{:?}", lone);
            let queries = [
                SuggestQuery { note: query.clone(), payee: None, kind, exclude_expense_id: None },
                SuggestQuery { note: format!("{generic} · {query}"), payee: Some(query.clone()), kind, exclude_expense_id: None },
            ];
            let once = tag_suggestions::suggest(&conn, &queries, Some("grab"), &zone()).unwrap();
            let twice = tag_suggestions::suggest(&conn, &queries, Some("grab"), &zone()).unwrap();
            proptest::prop_assert_eq!(&once, &twice);
            let mut cache = Cache::default();
            proptest::prop_assert_eq!(&cache.suggest(&conn, &queries, Some("grab"), &zone()).unwrap(), &once);
            for row in &once {
                let mut seen = std::collections::HashSet::new();
                proptest::prop_assert!(row.iter().all(|found| seen.insert(found.tag_id)), "{:?}", row);
            }
        }
    }
}

/// One suggestion with the index built takes at most this long with 10,000 expenses (decision 48).
const SUGGESTION_BUDGET_MICROS: u128 = 5_000;
const BENCH_EXPENSES: i64 = 10_000;
const BENCH_QUERIES: usize = 200;

#[test]
fn one_suggestion_stays_under_five_milliseconds_with_ten_thousand_expenses() {
    let mut conn = fresh();
    let tx = conn.transaction().unwrap();
    for index in 0..BENCH_EXPENSES {
        let note = match index % 4 {
            0 => format!("Payment · Biller {}", index % 300),
            1 => format!("Fee · Biller {}", index % 300),
            2 => format!("Shop {} · Item number {} large", index % 13, index % 700),
            _ => format!("Transfer · Person {} Santos", index % 500),
        };
        tx.execute(
            "INSERT INTO expenses (amount_minor, currency_code, currency_exponent, notes, spent_at, created_at,
                 updated_at, main_amount_minor, main_currency_code, exchange_rate, rate_source, rate_date)
             VALUES (?1, 'PHP', 2, ?2, ?3, '2026-01-01', '2026-01-01', ?1, 'PHP', '1', 'same', '2026-01-01')",
            rusqlite::params![100 + index, note, format!("2026-{:02}-{:02}", index % 12 + 1, index % 28 + 1)],
        )
        .unwrap();
        tx.execute("INSERT INTO expense_tags (expense_id, tag_id) VALUES (last_insert_rowid(), ?1)", [index % 10 + 1])
            .unwrap();
    }
    tx.commit().unwrap();
    let queries: Vec<SuggestQuery> = (0..BENCH_QUERIES)
        .map(|index| match index % 5 {
            0 => scanned(&format!("Payment · Biller {index}"), &format!("Biller {index}"), SuggestKind::Item),
            1 => scanned(&format!("Fee · Biller {index}"), &format!("Biller {index}"), SuggestKind::Fee),
            2 => item(&format!("ITEM NUMBER {index}")),
            3 => item(&format!("item number {index} small extra words")),
            _ => item(&format!("nothing like it {index}")),
        })
        .collect();

    let mut cache = Cache::default();
    #[allow(clippy::disallowed_methods)]
    let built = std::time::Instant::now();
    cache.suggest(&conn, &queries[..1], Some("Shop 3"), &zone()).unwrap();
    let build = built.elapsed();
    #[allow(clippy::disallowed_methods)]
    let started = std::time::Instant::now();
    let found = cache.suggest(&conn, &queries, Some("Shop 3"), &zone()).unwrap();
    let per_query = started.elapsed().as_micros() / BENCH_QUERIES as u128;

    eprintln!("tag suggestions: index build {build:?} for {BENCH_EXPENSES} expenses, {per_query} µs per suggestion");
    assert!(found.iter().take(4).all(|row| !row.is_empty()));
    assert!(per_query < SUGGESTION_BUDGET_MICROS, "{per_query} µs per suggestion");
}

fn add_tag(conn: &Connection, id: i64, name: &str) {
    conn.execute(
        "INSERT INTO tags (id, name, color, category, is_transfer, created_at, updated_at)
         VALUES (?1, ?2, '#8E8E93', 'Other', 0, '2026-01-01', '2026-01-01')",
        rusqlite::params![id, name],
    )
    .unwrap();
}

fn charge(note: &str, payee: Option<&str>, kind: SuggestKind) -> SuggestQuery {
    SuggestQuery { note: note.into(), payee: payee.map(String::from), kind, exclude_expense_id: None }
}

const STREAMING: i64 = 11;
const PHONE_CHARGES: i64 = 12;
const CUSTOMER_SERVICE: i64 = 13;
const SERVICE_CHARGE: i64 = 14;

#[test]
fn a_fee_tax_or_service_row_suggests_exactly_one_tag() {
    let mut conn = fresh();
    add_tag(&conn, STREAMING, "Streaming Service");
    add_tag(&conn, PHONE_CHARGES, "Phone Charges");
    add_tag(&conn, CUSTOMER_SERVICE, "Customer Service");
    let one = |conn: &Connection, query: SuggestQuery| {
        suggest(conn, query).into_iter().map(|found| (found.tag_id, found.reason)).collect::<Vec<_>>()
    };
    let fee = || charge("Fee · Pag-IBIG MP2", Some("Pag-IBIG MP2"), SuggestKind::Fee);
    assert_eq!(one(&conn, fee()), [(FEES, SuggestReason::TagName)]);
    assert_eq!(one(&conn, charge("Service charge", None, SuggestKind::Service)), [(FEES, SuggestReason::TagName)]);
    assert_eq!(one(&conn, charge("VAT", None, SuggestKind::Tax)), [(TAXES, SuggestReason::TagName)]);
    add_tag(&conn, SERVICE_CHARGE, "Service Charge");
    assert_eq!(
        one(&conn, charge("Service charge", None, SuggestKind::Service)),
        [(SERVICE_CHARGE, SuggestReason::TagName)]
    );
    assert_eq!(one(&conn, fee()), [(FEES, SuggestReason::TagName)], "a fee is not a service charge");
    for day in 1..=4 {
        add(&mut conn, "Fee · Pag-IBIG MP2", &format!("2026-12-0{day}"), &[BANK_FEES]);
    }
    let learned = SuggestReason::LearnedPayeeFee { payee: "Pag-IBIG MP2".into(), count: 4 };
    assert_eq!(one(&conn, fee()), [(BANK_FEES, learned)]);
    let streaming = one(&conn, item("Streaming Service"));
    assert!(streaming.iter().all(|(tag, _)| *tag != FEES), "{streaming:?}");
}

#[test]
fn the_row_kind_alone_makes_a_charge() {
    let conn = fresh();
    assert_eq!(ids(&suggest(&conn, charge("SVC CHG", None, SuggestKind::Service))), [FEES]);
    assert_eq!(ids(&suggest(&conn, charge("TX 12%", None, SuggestKind::Tax))), [TAXES]);
    assert_eq!(ids(&suggest(&conn, charge("CONV", None, SuggestKind::Fee))), [FEES]);
    assert!(suggest(&conn, item("SVC CHG")).is_empty());
}

#[test]
fn a_suggestion_never_comes_from_the_expense_being_edited() {
    let mut conn = fresh();
    let older = add(&mut conn, "Grab to office", "2026-11-01", &[GROCERIES]);
    let edited = add(&mut conn, "Grab to office", "2026-12-01", &[SHOPPING]);
    let query = |exclude| SuggestQuery { exclude_expense_id: exclude, ..item("Grab to office") };
    assert_eq!(suggest(&conn, query(None))[0].expense_id, Some(edited));
    let found = suggest(&conn, query(Some(edited)));
    assert_eq!(found.first().map(|found| (found.tag_id, found.expense_id)), Some((GROCERIES, Some(older))));
    assert!(!ids(&found).contains(&SHOPPING), "{found:?}");
    for day in 1..=3 {
        add(&mut conn, "Payment · Meralco", &format!("2026-11-0{day}"), &[ELECTRICITY]);
    }
    let last = add(&mut conn, "Payment · Meralco", "2026-11-04", &[ELECTRICITY]);
    let payee =
        SuggestQuery { exclude_expense_id: Some(last), ..scanned("Payment · Meralco", "Meralco", SuggestKind::Item) };
    assert_eq!(suggest(&conn, payee)[0].reason, SuggestReason::LearnedPayee { payee: "Meralco".into(), count: 3 });
    assert!(suggest(&conn, SuggestQuery { exclude_expense_id: Some(older), ..item("grab to office") })
        .iter()
        .all(|found| found.expense_id != Some(older)));
}

#[test]
fn the_index_is_rebuilt_only_after_an_expense_or_tag_write() {
    let mut conn = fresh();
    let mut cache = Cache::default();
    let query = [item("Meralco")];
    cache.suggest(&conn, &query, None, &zone()).unwrap();
    assert_eq!(cache.builds(), 1);
    store::write::app_state::put(&mut conn, "akon-money:home-last-page:v1", "pace", now()).unwrap();
    cache.suggest(&conn, &query, None, &zone()).unwrap();
    assert_eq!(cache.builds(), 1, "a setting write keeps the index");
    let id = add(&mut conn, "Meralco", "2026-12-01", &[ELECTRICITY]);
    assert_eq!(ids(&cache.suggest(&conn, &query, None, &zone()).unwrap()[0]), [ELECTRICITY]);
    assert_eq!(cache.builds(), 2);
    conn.execute("UPDATE expense_tags SET tag_id = ?1 WHERE expense_id = ?2", rusqlite::params![SHOPPING, id]).unwrap();
    assert_eq!(ids(&cache.suggest(&conn, &query, None, &zone()).unwrap()[0]), [SHOPPING]);
    conn.execute("UPDATE tags SET name = 'Meralco' WHERE id = ?1", [GROCERIES]).unwrap();
    cache.suggest(&conn, &query, None, &zone()).unwrap();
    conn.execute("UPDATE expenses SET notes = 'Veco' WHERE id = ?1", [id]).unwrap();
    let after = cache.suggest(&conn, &query, None, &zone()).unwrap();
    assert_eq!(after, tag_suggestions::suggest(&conn, &query, None, &zone()).unwrap());
    assert_eq!(cache.builds(), 5);
}

#[test]
fn a_write_from_another_connection_rebuilds_the_index() {
    let dir = scratch_dir("tag_suggestions_other_connection");
    let path = dir.join("akon.db");
    let path = path.to_str().unwrap();
    let mut first = store::db::open(path, now()).unwrap();
    let mut second = store::db::open(path, now()).unwrap();
    let mut cache = Cache::default();
    let query = [item("Meralco")];
    assert!(cache.suggest(&first, &query, None, &zone()).unwrap()[0].is_empty());
    add(&mut second, "Meralco", "2026-12-01", &[21]);
    let found = cache.suggest(&first, &query, None, &zone()).unwrap();
    assert_eq!(ids(&found[0]), [21]);
    assert_eq!(found, tag_suggestions::suggest(&first, &query, None, &zone()).unwrap());
    store::write::app_state::put(&mut first, "akon-money:home-last-page:v1", "pace", now()).unwrap();
    cache.suggest(&first, &query, None, &zone()).unwrap();
    assert_eq!(cache.builds(), 2, "this connection's setting write keeps the index");
}

#[test]
fn between_equal_fee_names_the_one_with_the_note_word_wins() {
    let conn = mem();
    conn.execute("DELETE FROM tags", []).unwrap();
    add_tag(&conn, 71, "ATM Fees");
    add_tag(&conn, 79, "Bank Fee");
    assert_eq!(ids(&suggest(&conn, item("InstaPay fee"))), [79]);
    assert_eq!(ids(&suggest(&conn, item("ATM fees"))), [71]);
}

#[test]
fn a_suggestion_changes_nothing_a_sign_in_counts() {
    let mut conn = fresh();
    add(&mut conn, "Meralco", "2026-12-01", &[ELECTRICITY]);
    let before = conn.total_changes();
    let mut cache = Cache::default();
    let query = [item("Meralco")];
    assert_eq!(ids(&cache.suggest(&conn, &query, None, &zone()).unwrap()[0]), [ELECTRICITY]);
    assert_eq!(conn.total_changes(), before, "the first suggestion");
    cache.suggest(&conn, &query, None, &zone()).unwrap();
    assert_eq!(conn.total_changes(), before, "a kept index");
    add(&mut conn, "Meralco", "2026-12-02", &[SHOPPING]);
    let written = conn.total_changes();
    cache.suggest(&conn, &query, None, &zone()).unwrap();
    assert_eq!(conn.total_changes(), written, "a rebuild after a write");
    assert_eq!(cache.builds(), 2);
}
