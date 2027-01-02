//! The one tag-suggestion core (decisions 39 to 49): note words, payee words and the row kind in,
//! ranked tags out, each with a reason. The memory is the tagged expense history itself.

#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use rusqlite::Connection;
use store::models::{
    NewExpense, PayeeTagMode, ReasonPart, SuggestKind, SuggestQuery, SuggestReason, SuggestSource, SuggestedTag,
};
use store::read::tag_suggestions::{self, Cache};
use store::write::expenses;
use support::{mem, now, scratch_dir, MANILA};

/// The 0.12.0 rule: every test written before decision 50 pins it.
const OLD: PayeeTagMode = PayeeTagMode::MostUsedTag;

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
    SuggestQuery {
        note: note.into(),
        payee: None,
        kind: SuggestKind::Item,
        exclude_expense_id: None,
        source: SuggestSource::Scan,
    }
}

fn scanned(note: &str, payee: &str, kind: SuggestKind) -> SuggestQuery {
    SuggestQuery {
        note: note.into(),
        payee: Some(payee.into()),
        kind,
        exclude_expense_id: None,
        source: SuggestSource::Scan,
    }
}

fn suggest(conn: &Connection, query: SuggestQuery) -> Vec<SuggestedTag> {
    tag_suggestions::suggest(conn, &[query], None, &zone(), OLD).unwrap().remove(0)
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
        SuggestQuery {
            note: "Fee".into(),
            payee: None,
            kind: SuggestKind::Fee,
            exclude_expense_id: None,
            source: SuggestSource::Scan,
        },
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
            source: SuggestSource::Scan,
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
    let learned = SuggestReason::LearnedPayeeFee { payee: "Pag-IBIG MP2".into(), count: 4, set: false };
    assert_eq!(first(&conn, fee()), Some((BANK_FEES, learned)));

    let other = first(&conn, scanned("Fee · Meralco", "Meralco", SuggestKind::Fee));
    assert_eq!(other, Some((FEES, SuggestReason::TagName)), "the memory is per payee");
    let amount = first(&conn, scanned("Transfer · Pag-IBIG MP2", "Pag-IBIG MP2", SuggestKind::Item));
    assert_eq!(amount, Some((MP2, SuggestReason::TagName)), "a fee's memory never tags the amount row");
    let tax = first(
        &conn,
        SuggestQuery {
            note: "VAT".into(),
            payee: None,
            kind: SuggestKind::Tax,
            exclude_expense_id: None,
            source: SuggestSource::Scan,
        },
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
    assert_eq!(found[0].reason, SuggestReason::LearnedPayee { payee: "Meralco".into(), count: 3, set: false });
    assert_eq!(found[1].tag_id, SHOPPING);
    assert_eq!(found[1].reason, SuggestReason::LearnedPayee { payee: "Meralco".into(), count: 1, set: false });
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
        tag_suggestions::suggest(&conn, &[item("CHKN ADOBO · 2 × ₱195"), item("GARLIC RICE")], None, &zone(), OLD)
            .unwrap();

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

    let found = tag_suggestions::suggest(&conn, &[item("LECHON KAWALI"), item("")], Some("KUSINA VERDE"), &zone(), OLD)
        .unwrap();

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
    assert_eq!(cache.suggest(&conn, &query(), None, &zone(), OLD).unwrap(), [vec![]]);

    let id = add(&mut conn, "Payment · Meralco", "2026-12-01", &[ELECTRICITY]);
    let cached = cache.suggest(&conn, &query(), None, &zone(), OLD).unwrap();
    assert_eq!(ids(&cached[0]), [ELECTRICITY]);
    assert_eq!(cached, tag_suggestions::suggest(&conn, &query(), None, &zone(), OLD).unwrap());

    conn.execute("UPDATE expense_tags SET tag_id = ?1 WHERE expense_id = ?2", rusqlite::params![SHOPPING, id]).unwrap();
    assert_eq!(ids(&cache.suggest(&conn, &query(), None, &zone(), OLD).unwrap()[0]), [SHOPPING]);
    conn.execute("UPDATE tags SET name = 'Meralco' WHERE id = ?1", [GROCERIES]).unwrap();
    let renamed = cache.suggest(&conn, &query(), None, &zone(), OLD).unwrap();
    assert_eq!(renamed, tag_suggestions::suggest(&conn, &query(), None, &zone(), OLD).unwrap());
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
            let lone = suggest(&conn, SuggestQuery { note: generic.into(), payee: None, kind, exclude_expense_id: None, source: SuggestSource::Scan });
            proptest::prop_assert!(lone.iter().all(|found| found.reason == SuggestReason::TagName), "{:?}", lone);
            let queries = [
                SuggestQuery { note: query.clone(), payee: None, kind, exclude_expense_id: None, source: SuggestSource::Scan },
                SuggestQuery { note: format!("{generic} · {query}"), payee: Some(query.clone()), kind, exclude_expense_id: None, source: SuggestSource::Scan },
            ];
            let once = tag_suggestions::suggest(&conn, &queries, Some("grab"), &zone(), OLD).unwrap();
            let twice = tag_suggestions::suggest(&conn, &queries, Some("grab"), &zone(), OLD).unwrap();
            proptest::prop_assert_eq!(&once, &twice);
            let mut cache = Cache::default();
            proptest::prop_assert_eq!(&cache.suggest(&conn, &queries, Some("grab"), &zone(), OLD).unwrap(), &once);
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
        let expense = tx.last_insert_rowid();
        tx.execute("INSERT INTO expense_tags (expense_id, tag_id) VALUES (?1, ?2)", [expense, index % 10 + 1]).unwrap();
        if index % 3 == 0 || index % 10 + 1 == GROCERIES {
            tx.execute("INSERT OR IGNORE INTO expense_tags (expense_id, tag_id) VALUES (?1, ?2)", [expense, SNACKS])
                .unwrap();
        }
    }
    tx.commit().unwrap();
    let queries: Vec<SuggestQuery> = (0..BENCH_QUERIES)
        .map(|index| match index % 6 {
            0 => scanned(&format!("Payment · Biller {index}"), &format!("Biller {index}"), SuggestKind::Item),
            1 => scanned(&format!("Fee · Biller {index}"), &format!("Biller {index}"), SuggestKind::Fee),
            2 => item(&format!("ITEM NUMBER {index}")),
            3 => item(&format!("item number {index} small extra words")),
            4 => scanned(&format!("Payment · Groceries {index}"), &format!("Groceries {index}"), SuggestKind::Item),
            _ => item(&format!("nothing like it {index}")),
        })
        .collect();

    let mut cache = Cache::default();
    #[allow(clippy::disallowed_methods)]
    let built = std::time::Instant::now();
    cache.suggest(&conn, &queries[..1], Some("Shop 3"), &zone(), PayeeTagMode::default()).unwrap();
    let build = built.elapsed();
    eprintln!("tag suggestions: index build {build:?} for {BENCH_EXPENSES} expenses");
    for mode in [PayeeTagMode::UsualTags, PayeeTagMode::MostUsedTag, PayeeTagMode::MostCommonSet] {
        #[allow(clippy::disallowed_methods)]
        let started = std::time::Instant::now();
        let found = cache.suggest(&conn, &queries, Some("Shop 3"), &zone(), mode).unwrap();
        let per_query = started.elapsed().as_micros() / BENCH_QUERIES as u128;

        eprintln!("tag suggestions ({mode:?}): {per_query} µs per suggestion");
        assert!(found.iter().take(5).all(|row| !row.is_empty()));
        assert!(
            found
                .get(4)
                .and_then(|row| row.first())
                .is_some_and(|tag| matches!(tag.reason, SuggestReason::Merged { .. })),
            "{mode:?}: the benchmark asks a merged group too"
        );
        assert!(per_query < SUGGESTION_BUDGET_MICROS, "{mode:?}: {per_query} µs per suggestion");
    }
    assert_eq!(cache.builds(), 1);
}

fn add_tag(conn: &Connection, id: i64, name: &str) {
    conn.execute(
        "INSERT INTO tags (id, name, color, category, is_transfer, created_at, updated_at)
         VALUES (?1, ?2, '#8E8E93', 'Other', 0, '2026-01-01', '2026-01-01')",
        rusqlite::params![id, name],
    )
    .unwrap();
}

/// A note typed in the editor (Add expense, Edit).
fn typed(note: &str) -> SuggestQuery {
    SuggestQuery { source: SuggestSource::Editor, ..item(note) }
}

fn charge(note: &str, payee: Option<&str>, kind: SuggestKind) -> SuggestQuery {
    SuggestQuery {
        note: note.into(),
        payee: payee.map(String::from),
        kind,
        exclude_expense_id: None,
        source: SuggestSource::Scan,
    }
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
    let learned = SuggestReason::LearnedPayeeFee { payee: "Pag-IBIG MP2".into(), count: 4, set: false };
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
    assert_eq!(
        suggest(&conn, payee)[0].reason,
        SuggestReason::LearnedPayee { payee: "Meralco".into(), count: 3, set: false }
    );
    assert!(suggest(&conn, SuggestQuery { exclude_expense_id: Some(older), ..item("grab to office") })
        .iter()
        .all(|found| found.expense_id != Some(older)));
}

#[test]
fn the_index_is_rebuilt_only_after_an_expense_or_tag_write() {
    let mut conn = fresh();
    let mut cache = Cache::default();
    let query = [item("Meralco")];
    cache.suggest(&conn, &query, None, &zone(), OLD).unwrap();
    assert_eq!(cache.builds(), 1);
    store::write::app_state::put(&mut conn, "akon-money:home-last-page:v1", "pace", now()).unwrap();
    cache.suggest(&conn, &query, None, &zone(), OLD).unwrap();
    assert_eq!(cache.builds(), 1, "a setting write keeps the index");
    let id = add(&mut conn, "Meralco", "2026-12-01", &[ELECTRICITY]);
    assert_eq!(ids(&cache.suggest(&conn, &query, None, &zone(), OLD).unwrap()[0]), [ELECTRICITY]);
    assert_eq!(cache.builds(), 2);
    conn.execute("UPDATE expense_tags SET tag_id = ?1 WHERE expense_id = ?2", rusqlite::params![SHOPPING, id]).unwrap();
    assert_eq!(ids(&cache.suggest(&conn, &query, None, &zone(), OLD).unwrap()[0]), [SHOPPING]);
    conn.execute("UPDATE tags SET name = 'Meralco' WHERE id = ?1", [GROCERIES]).unwrap();
    cache.suggest(&conn, &query, None, &zone(), OLD).unwrap();
    conn.execute("UPDATE expenses SET notes = 'Veco' WHERE id = ?1", [id]).unwrap();
    let after = cache.suggest(&conn, &query, None, &zone(), OLD).unwrap();
    assert_eq!(after, tag_suggestions::suggest(&conn, &query, None, &zone(), OLD).unwrap());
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
    assert!(cache.suggest(&first, &query, None, &zone(), OLD).unwrap()[0].is_empty());
    add(&mut second, "Meralco", "2026-12-01", &[21]);
    let found = cache.suggest(&first, &query, None, &zone(), OLD).unwrap();
    assert_eq!(ids(&found[0]), [21]);
    assert_eq!(found, tag_suggestions::suggest(&first, &query, None, &zone(), OLD).unwrap());
    store::write::app_state::put(&mut first, "akon-money:home-last-page:v1", "pace", now()).unwrap();
    cache.suggest(&first, &query, None, &zone(), OLD).unwrap();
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
    assert_eq!(ids(&cache.suggest(&conn, &query, None, &zone(), OLD).unwrap()[0]), [ELECTRICITY]);
    assert_eq!(conn.total_changes(), before, "the first suggestion");
    cache.suggest(&conn, &query, None, &zone(), OLD).unwrap();
    assert_eq!(conn.total_changes(), before, "a kept index");
    add(&mut conn, "Meralco", "2026-12-02", &[SHOPPING]);
    let written = conn.total_changes();
    cache.suggest(&conn, &query, None, &zone(), OLD).unwrap();
    assert_eq!(conn.total_changes(), written, "a rebuild after a write");
    assert_eq!(cache.builds(), 2);
}

const USUAL: PayeeTagMode = PayeeTagMode::UsualTags;
const COMMON_SET: PayeeTagMode = PayeeTagMode::MostCommonSet;
const ZED: &str = "Zed Cruz";
/// Decision 50: the last this many tagged expenses of a payee decide its usual tags.
const USUAL_WINDOW: usize = 20;
const USUAL_MAX: usize = 4;

fn with_mode(conn: &Connection, query: SuggestQuery, mode: PayeeTagMode) -> Vec<SuggestedTag> {
    tag_suggestions::suggest(conn, &[query], None, &zone(), mode).unwrap().remove(0)
}

fn to_zed() -> SuggestQuery {
    scanned(&format!("Transfer · {ZED}"), ZED, SuggestKind::Item)
}

/// The leading tags a payee's history gave, with their reasons.
fn learned(found: &[SuggestedTag]) -> Vec<(i64, SuggestReason)> {
    found
        .iter()
        .take_while(|found| {
            matches!(found.reason, SuggestReason::LearnedPayee { .. } | SuggestReason::LearnedPayeeFee { .. })
        })
        .map(|found| (found.tag_id, found.reason.clone()))
        .collect()
}

fn zed(count: u32, set: bool) -> SuggestReason {
    SuggestReason::LearnedPayee { payee: ZED.into(), count, set }
}

#[test]
fn usual_tags_are_the_tags_on_more_than_half_of_the_payee_expenses() {
    let mut conn = fresh();
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-12-01", &[ELECTRICITY, SHOPPING, GROCERIES, DINING]);
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-12-02", &[ELECTRICITY, SHOPPING, SNACKS, MP2]);
    assert_eq!(learned(&with_mode(&conn, to_zed(), USUAL)), [(ELECTRICITY, zed(2, true)), (SHOPPING, zed(2, true))]);
}

#[test]
fn a_tag_on_only_some_expenses_stays_out_of_the_usual_tags() {
    let mut conn = fresh();
    for day in 1..=5 {
        add(&mut conn, &format!("Transfer · {ZED}"), &format!("2026-11-0{day}"), &[ELECTRICITY]);
    }
    for day in 1..=2 {
        add(&mut conn, &format!("Transfer · {ZED}"), &format!("2026-12-0{day}"), &[ELECTRICITY, SHOPPING]);
    }
    assert_eq!(learned(&with_mode(&conn, to_zed(), USUAL)), [(ELECTRICITY, zed(7, false))]);
}

#[test]
fn one_past_expense_gives_all_its_tags_and_at_most_four() {
    let mut conn = fresh();
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-12-01", &[ELECTRICITY, SHOPPING, GROCERIES]);
    assert_eq!(
        learned(&with_mode(&conn, to_zed(), USUAL)),
        [(ELECTRICITY, zed(1, true)), (SHOPPING, zed(1, true)), (GROCERIES, zed(1, true))]
    );
    let mut conn = fresh();
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-12-01", &[DINING, SNACKS, ELECTRICITY, SHOPPING, GROCERIES]);
    assert_eq!(
        learned(&with_mode(&conn, to_zed(), USUAL)),
        [(ELECTRICITY, zed(1, true)), (SHOPPING, zed(1, true)), (GROCERIES, zed(1, true)), (DINING, zed(1, true))]
    );
}

#[test]
fn with_no_tag_on_more_than_half_the_usual_tags_are_the_most_used_one() {
    let mut conn = fresh();
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-12-01", &[ELECTRICITY]);
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-12-02", &[SHOPPING]);
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-12-03", &[GROCERIES]);
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-12-04", &[ELECTRICITY]);
    assert_eq!(learned(&with_mode(&conn, to_zed(), USUAL)), [(ELECTRICITY, zed(2, false))]);
}

#[test]
fn only_the_last_twenty_tagged_expenses_make_the_usual_tags() {
    let mut conn = fresh();
    for day in 1..=25 {
        add(&mut conn, &format!("Transfer · {ZED}"), &format!("2026-10-{day:02}"), &[ELECTRICITY]);
    }
    for day in 1..=11 {
        add(&mut conn, &format!("Transfer · {ZED}"), &format!("2026-12-{day:02}"), &[SHOPPING]);
    }
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-12-24", &[]);
    assert_eq!(learned(&with_mode(&conn, to_zed(), USUAL)), [(SHOPPING, zed(11, false))]);
}

#[test]
fn the_most_common_combination_is_the_exact_set_used_most_the_latest_on_a_tie() {
    let mut conn = fresh();
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-11-01", &[ELECTRICITY, SHOPPING]);
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-11-02", &[SHOPPING, ELECTRICITY]);
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-11-03", &[ELECTRICITY]);
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-11-04", &[ELECTRICITY]);
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-11-05", &[ELECTRICITY, GROCERIES, SHOPPING]);
    assert_eq!(learned(&with_mode(&conn, to_zed(), COMMON_SET)), [(ELECTRICITY, zed(2, false))]);
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-11-06", &[ELECTRICITY, SHOPPING]);
    assert_eq!(
        learned(&with_mode(&conn, to_zed(), COMMON_SET)),
        [(ELECTRICITY, zed(3, true)), (SHOPPING, zed(3, true))]
    );
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-10-01", &[ELECTRICITY]);
    assert_eq!(
        learned(&with_mode(&conn, to_zed(), COMMON_SET)),
        [(ELECTRICITY, zed(3, true)), (SHOPPING, zed(3, true))],
        "the latest set wins a tie"
    );
}

#[test]
fn a_fee_row_takes_the_payee_set_and_one_tag_only_by_name() {
    let mut conn = fresh();
    let fee = || scanned(&format!("Fee · {ZED}"), ZED, SuggestKind::Fee);
    assert_eq!(ids(&with_mode(&conn, fee(), USUAL)), [FEES], "by name: one tag");
    for day in 1..=3 {
        add(&mut conn, &format!("Fee · {ZED}"), &format!("2026-12-0{day}"), &[BANK_FEES, ELECTRICITY]);
    }
    let set = |count| SuggestReason::LearnedPayeeFee { payee: ZED.into(), count, set: true };
    let usual = with_mode(&conn, fee(), USUAL);
    assert_eq!(learned(&usual), [(BANK_FEES, set(3)), (ELECTRICITY, set(3))]);
    assert_eq!(usual.len(), 2, "{usual:?}");
    assert_eq!(learned(&with_mode(&conn, fee(), COMMON_SET)), [(BANK_FEES, set(3)), (ELECTRICITY, set(3))]);
    let old = SuggestReason::LearnedPayeeFee { payee: ZED.into(), count: 3, set: false };
    assert_eq!(learned(&with_mode(&conn, fee(), OLD)), [(BANK_FEES, old)]);
}

#[test]
fn a_typed_note_learns_from_the_notes_with_the_same_part() {
    let mut conn = fresh();
    for day in 1..=3 {
        add(&mut conn, "Payment · Meralco", &format!("2026-12-0{day}"), &[ELECTRICITY, SHOPPING]);
    }
    let meralco = |count| SuggestReason::LearnedPayee { payee: "Meralco".into(), count, set: true };
    assert_eq!(learned(&with_mode(&conn, item("Meralco"), USUAL)), [(ELECTRICITY, meralco(3)), (SHOPPING, meralco(3))]);
    assert_eq!(learned(&with_mode(&conn, item("meralco"), COMMON_SET)).len(), 2);
    assert_eq!(learned(&with_mode(&conn, item("Meralco"), OLD)), [], "0.12.0 learned only from a scan's payee");
}

#[test]
fn a_limit_never_cuts_a_payee_set() {
    let mut conn = fresh();
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-12-01", &[ELECTRICITY, SHOPPING, GROCERIES, DINING]);
    let found = with_mode(&conn, to_zed(), USUAL);
    assert_eq!(ids(&tag_suggestions::limited(found.clone(), 3)), [ELECTRICITY, SHOPPING, GROCERIES, DINING]);
    let old = with_mode(&conn, to_zed(), OLD);
    assert_eq!(tag_suggestions::limited(old, 3).len(), 3);
    assert_eq!(tag_suggestions::limited(found, 0), []);
}

/// The 0.12.0 output for a fixed history, in every rule: the "most used tag only" mode keeps it.
#[test]
fn the_most_used_tag_mode_keeps_the_old_output() {
    let mut conn = fresh();
    for day in 1..=3 {
        add(&mut conn, "Payment · Meralco", &format!("2026-11-0{day}"), &[ELECTRICITY, SHOPPING]);
    }
    add(&mut conn, "Payment · Meralco", "2026-12-01", &[GROCERIES, ELECTRICITY]);
    add(&mut conn, "Fee · Meralco", "2026-12-02", &[BANK_FEES, BILLS_FEE]);
    add(&mut conn, "Meralco bill", "2026-12-03", &[DINING]);
    let reasons =
        |found: Vec<SuggestedTag>| found.into_iter().map(|found| (found.tag_id, found.reason)).collect::<Vec<_>>();
    let meralco = |count| SuggestReason::LearnedPayee { payee: "Meralco".into(), count, set: false };
    assert_eq!(
        reasons(with_mode(&conn, scanned("Payment · Meralco", "Meralco", SuggestKind::Item), OLD)),
        [
            (ELECTRICITY, meralco(4)),
            (SHOPPING, meralco(3)),
            (GROCERIES, meralco(1)),
            (DINING, SuggestReason::Similar { note: "Meralco bill".into() }),
        ]
    );
    assert_eq!(
        reasons(with_mode(&conn, scanned("Fee · Meralco", "Meralco", SuggestKind::Fee), OLD)),
        [(BANK_FEES, SuggestReason::LearnedPayeeFee { payee: "Meralco".into(), count: 1, set: false })]
    );
    let date = chrono::NaiveDate::from_ymd_opt(2026, 12, 1).unwrap();
    assert_eq!(
        reasons(with_mode(&conn, item("Meralco"), OLD)),
        [
            (GROCERIES, SuggestReason::SameItem { date }),
            (ELECTRICITY, SuggestReason::SameItem { date }),
            (DINING, SuggestReason::Similar { note: "Meralco bill".into() }),
        ]
    );
}

const POOL: &[i64] = &[ELECTRICITY, SHOPPING, GROCERIES, DINING, SNACKS, MP2];

/// The 0.12.0 ranking of a payee's tags: most used first, the latest first on a tie, then the id.
fn old_ranking(history: &[(Vec<i64>, u32)]) -> Vec<(i64, u32)> {
    let mut latest_first: Vec<(usize, &(Vec<i64>, u32))> = history.iter().enumerate().collect();
    latest_first.sort_by_key(|(id, (_, day))| std::cmp::Reverse((*day, *id)));
    let mut counts: Vec<(i64, u32, usize)> = Vec::new();
    for (position, (_, (tags, _))) in latest_first.iter().filter(|(_, (tags, _))| !tags.is_empty()).enumerate() {
        for tag in tags {
            match counts.iter_mut().find(|(known, _, _)| known == tag) {
                Some((_, count, _)) => *count += 1,
                None => counts.push((*tag, 1, position)),
            }
        }
    }
    counts.sort_by_key(|(tag, count, latest)| (std::cmp::Reverse(*count), *latest, *tag));
    counts.into_iter().map(|(tag, count, _)| (tag, count)).collect()
}

fn tag_sets() -> impl proptest::strategy::Strategy<Value = Vec<(Vec<i64>, u32)>> {
    proptest::collection::vec((proptest::sample::subsequence(POOL, 0..=POOL.len()), 1_u32..29), 1..30)
}

proptest::proptest! {
    #![proptest_config(proptest::prelude::ProptestConfig::with_cases(64))]

    /// Usual tags come from the payee's history, each on more than half of its last twenty tagged
    /// expenses (or the one most used tag when none is), at most four; the "most used tag only"
    /// mode gives the 0.12.0 ranking; the most common combination is a set the payee used.
    #[test]
    fn payee_modes_keep_their_promises(history in tag_sets()) {
        let mut conn = fresh();
        for (tags, day) in &history {
            add(&mut conn, &format!("Transfer · {ZED}"), &format!("2026-12-{day:02}"), tags);
        }
        let old: Vec<(i64, u32)> = learned(&with_mode(&conn, to_zed(), OLD))
            .into_iter()
            .map(|(tag, reason)| match reason {
                SuggestReason::LearnedPayee { count, set: false, .. } => (tag, count),
                other => panic!("{other:?}"),
            })
            .collect();
        let expected = old_ranking(&history);
        proptest::prop_assert_eq!(&old, &expected);

        let mut latest_first: Vec<(usize, &(Vec<i64>, u32))> =
            history.iter().enumerate().filter(|(_, (tags, _))| !tags.is_empty()).collect();
        latest_first.sort_by_key(|(id, (_, day))| std::cmp::Reverse((*day, *id)));
        let window: Vec<&Vec<i64>> = latest_first.iter().take(USUAL_WINDOW).map(|(_, (tags, _))| tags).collect();
        let on = |tag: i64| window.iter().filter(|tags| tags.contains(&tag)).count();
        let union: std::collections::HashSet<i64> = history.iter().flat_map(|(tags, _)| tags.iter().copied()).collect();

        let usual = learned(&with_mode(&conn, to_zed(), USUAL));
        proptest::prop_assert!(usual.len() <= USUAL_MAX, "{:?}", usual);
        proptest::prop_assert!(usual.iter().all(|(tag, _)| union.contains(tag)), "{:?}", usual);
        let clearing = usual.iter().all(|(tag, _)| on(*tag) * 2 > window.len());
        let fallback = usual.len() == 1 && POOL.iter().all(|tag| on(*tag) * 2 <= window.len())
            && usual.first().map(|(tag, _)| *tag) == expected.first().map(|(tag, _)| *tag);
        proptest::prop_assert!(union.is_empty() || clearing || fallback, "{:?} over {:?}", usual, window);
        proptest::prop_assert_eq!(union.is_empty(), usual.is_empty());

        let common = learned(&with_mode(&conn, to_zed(), COMMON_SET));
        let mut picked: Vec<i64> = common.iter().map(|(tag, _)| *tag).collect();
        picked.sort_unstable();
        let used = history.iter().any(|(tags, _)| {
            let mut sorted = tags.clone();
            sorted.sort_unstable();
            sorted == picked
        });
        proptest::prop_assert!(union.is_empty() || used, "{:?}", common);
    }
}

#[test]
fn a_usual_set_counts_the_uses_of_its_least_used_tag() {
    let mut conn = fresh();
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-12-01", &[ELECTRICITY, SHOPPING]);
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-12-02", &[SHOPPING, GROCERIES]);
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-12-03", &[ELECTRICITY, GROCERIES]);
    let usual = learned(&with_mode(&conn, to_zed(), USUAL));
    assert_eq!(
        usual,
        [(ELECTRICITY, zed(2, true)), (GROCERIES, zed(2, true)), (SHOPPING, zed(2, true))],
        "no expense has all three, yet each was used twice"
    );

    let mut conn = fresh();
    for day in 1..=3 {
        add(&mut conn, &format!("Transfer · {ZED}"), &format!("2026-12-0{day}"), &[ELECTRICITY, SHOPPING]);
    }
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-12-04", &[ELECTRICITY]);
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-12-05", &[SHOPPING, GROCERIES]);
    assert_eq!(
        learned(&with_mode(&conn, to_zed(), USUAL)),
        [(SHOPPING, zed(4, true)), (ELECTRICITY, zed(4, true))],
        "each tag on 4 of the 5 expenses, both on only 3"
    );
}

#[test]
fn the_twenty_first_latest_expense_is_outside_the_window() {
    let mut conn = fresh();
    add(&mut conn, &format!("Transfer · {ZED}"), "2026-11-01", &[ELECTRICITY]);
    let newest: Vec<&[i64]> = [
        vec![&[ELECTRICITY, SHOPPING][..]; 9],
        vec![&[ELECTRICITY][..]; 1],
        vec![&[SHOPPING][..]; 2],
        vec![&[GROCERIES][..]; 8],
    ]
    .concat();
    assert_eq!(newest.len(), USUAL_WINDOW);
    for (day, tags) in newest.iter().enumerate() {
        add(&mut conn, &format!("Transfer · {ZED}"), &format!("2026-12-{:02}", day + 1), tags);
    }
    assert_eq!(
        learned(&with_mode(&conn, to_zed(), USUAL)),
        [(SHOPPING, zed(11, false))],
        "Electricity is on exactly half of the last twenty; the twenty-first would make it more"
    );
}

#[test]
fn a_typed_note_takes_its_first_part_with_a_memory_as_the_payee_in_the_set_modes() {
    let mut conn = fresh();
    for day in 1..=3 {
        add(&mut conn, "Lunch", &format!("2026-12-0{day}"), &[DINING, SNACKS]);
        add(&mut conn, &format!("Transfer · {ZED}"), &format!("2026-12-1{day}"), &[ELECTRICITY, SHOPPING]);
    }
    let reasons = |found: Vec<SuggestedTag>| {
        found.into_iter().take(4).map(|found| (found.tag_id, found.reason)).collect::<Vec<_>>()
    };
    let lunch = SuggestReason::LearnedPayee { payee: "Lunch".into(), count: 3, set: true };
    let zed_day = SuggestReason::SameItem { date: chrono::NaiveDate::from_ymd_opt(2026, 12, 13).unwrap() };
    let typed = item(&format!("Lunch · {ZED}"));
    for mode in [USUAL, COMMON_SET] {
        assert_eq!(
            reasons(with_mode(&conn, typed.clone(), mode)),
            [
                (DINING, lunch.clone()),
                (SNACKS, lunch.clone()),
                (ELECTRICITY, zed_day.clone()),
                (SHOPPING, zed_day.clone())
            ],
            "{mode:?}"
        );
    }
    let lunch_day = SuggestReason::SameItem { date: chrono::NaiveDate::from_ymd_opt(2026, 12, 3).unwrap() };
    assert_eq!(
        reasons(with_mode(&conn, typed, OLD)),
        [(DINING, lunch_day.clone()), (SNACKS, lunch_day), (ELECTRICITY, zed_day.clone()), (SHOPPING, zed_day)],
        "0.12.0 named the same item"
    );
    let receipt_row = tag_suggestions::suggest(&conn, &[item("LUNCH")], Some("Kusina Verde"), &zone(), USUAL).unwrap();
    let row_reason = SuggestReason::LearnedPayee { payee: "LUNCH".into(), count: 3, set: true };
    assert_eq!(
        receipt_row[0].iter().take(2).map(|found| (found.tag_id, found.reason.clone())).collect::<Vec<_>>(),
        [(DINING, row_reason.clone()), (SNACKS, row_reason)],
        "a receipt's item row learns the same way"
    );
}

const ZED_TAG: i64 = 21;
const CC_PAYMENT: i64 = 22;
const GAMES: i64 = 23;
const SUBSCRIPTIONS: i64 = 24;
const ALL_MODES: [PayeeTagMode; 3] = [PayeeTagMode::UsualTags, PayeeTagMode::MostUsedTag, PayeeTagMode::MostCommonSet];

/// Decision 67, made up: a tag named after a payee, always saved with "CC Payment" (often with a
/// third tag that varies), and older scans of the payee saved with "CC Payment" alone.
fn owner_pattern() -> Connection {
    let mut conn = fresh();
    add_tag(&conn, ZED_TAG, "Zed");
    add_tag(&conn, CC_PAYMENT, "CC Payment");
    add_tag(&conn, GAMES, "Games");
    add_tag(&conn, SUBSCRIPTIONS, "Subscriptions");
    for index in 0..34_u32 {
        let (notes, third) = match index % 3 {
            0 => ("Steam wallet", Some(GAMES)),
            1 => ("Music plan", Some(SUBSCRIPTIONS)),
            _ => ("", None),
        };
        let mut tags = vec![ZED_TAG, CC_PAYMENT];
        tags.extend(third);
        add(&mut conn, notes, &format!("2026-{:02}-{:02}", index % 11 + 1, index % 27 + 1), &tags);
    }
    for day in 1..=7 {
        add(&mut conn, "Payment · ZED", &format!("2026-12-{day:02}"), &[CC_PAYMENT]);
    }
    conn
}

fn pay_zed() -> SuggestQuery {
    scanned("Payment · ZED", "ZED", SuggestKind::Item)
}

/// The leading tags that share the first reason: what Scan applies as one group.
fn group(found: &[SuggestedTag]) -> Vec<(i64, SuggestReason)> {
    let Some(first) = found.first() else { return Vec::new() };
    found
        .iter()
        .take_while(|found| found.reason == first.reason)
        .map(|found| (found.tag_id, found.reason.clone()))
        .collect()
}

fn merged(parts: Vec<ReasonPart>) -> SuggestReason {
    SuggestReason::Merged { parts }
}

fn usually_with(tags: &[&str]) -> ReasonPart {
    ReasonPart::Companions { tags: tags.iter().map(|tag| (*tag).to_string()).collect() }
}

#[test]
fn a_tag_named_for_the_payee_comes_with_its_usual_companions() {
    let conn = owner_pattern();
    let reason = merged(vec![ReasonPart::TagName, usually_with(&["CC Payment"])]);
    for mode in ALL_MODES {
        let found = with_mode(&conn, pay_zed(), mode);
        assert_eq!(group(&found), [(ZED_TAG, reason.clone()), (CC_PAYMENT, reason.clone())], "{mode:?}: {found:?}");
        assert_eq!(found.len(), 2, "{mode:?}: {found:?}");
    }
}

#[test]
fn the_editor_gets_the_same_group_from_the_same_core() {
    let conn = owner_pattern();
    let reason = merged(vec![ReasonPart::TagName, usually_with(&["CC Payment"])]);
    for mode in ALL_MODES {
        for note in ["Payment · ZED", "zed", "Steam top-up · Zed"] {
            let found = with_mode(&conn, typed(note), mode);
            assert_eq!(group(&found), [(ZED_TAG, reason.clone()), (CC_PAYMENT, reason.clone())], "{mode:?} {note}");
            assert_eq!(ids(&tag_suggestions::limited(found, 1)), [ZED_TAG, CC_PAYMENT], "a limit never cuts the group");
        }
    }
}

#[test]
fn a_payee_without_a_same_named_tag_keeps_its_learned_tags() {
    let mut conn = owner_pattern();
    for day in 1..=3 {
        add(&mut conn, "Payment · Meralco", &format!("2026-11-0{day}"), &[ELECTRICITY, SHOPPING]);
    }
    let meralco = || scanned("Payment · Meralco", "Meralco", SuggestKind::Item);
    let set = SuggestReason::LearnedPayee { payee: "Meralco".into(), count: 3, set: true };
    assert_eq!(group(&with_mode(&conn, meralco(), USUAL)), [(ELECTRICITY, set.clone()), (SHOPPING, set.clone())]);
    assert_eq!(group(&with_mode(&conn, meralco(), COMMON_SET)), [(ELECTRICITY, set.clone()), (SHOPPING, set)]);
    let one = |count| SuggestReason::LearnedPayee { payee: "Meralco".into(), count, set: false };
    assert_eq!(learned(&with_mode(&conn, meralco(), OLD)), [(ELECTRICITY, one(3)), (SHOPPING, one(3))]);
}

#[test]
fn a_same_named_tag_without_a_strong_companion_comes_alone() {
    let mut conn = fresh();
    add_tag(&conn, ZED_TAG, "Zed");
    add_tag(&conn, CC_PAYMENT, "CC Payment");
    add_tag(&conn, GAMES, "Games");
    for (day, tags) in
        [(1, vec![ZED_TAG, CC_PAYMENT]), (2, vec![ZED_TAG, GAMES]), (3, vec![ZED_TAG]), (4, vec![ZED_TAG, CC_PAYMENT])]
    {
        add(&mut conn, "", &format!("2026-12-0{day}"), &tags);
    }
    for mode in ALL_MODES {
        assert_eq!(group(&with_mode(&conn, pay_zed(), mode)), [(ZED_TAG, SuggestReason::TagName)], "{mode:?}");
    }
    add(&mut conn, "", "2026-12-05", &[ZED_TAG, CC_PAYMENT]);
    let reason = merged(vec![ReasonPart::TagName, usually_with(&["CC Payment"])]);
    assert_eq!(
        group(&with_mode(&conn, pay_zed(), USUAL)),
        [(ZED_TAG, reason.clone()), (CC_PAYMENT, reason)],
        "three of five is more than half"
    );
}

#[test]
fn a_transfer_tag_is_a_companion_only_above_half_like_any_other() {
    let mut conn = fresh();
    add_tag(&conn, ZED_TAG, "Zed");
    conn.execute(
        "INSERT INTO tags (id, name, color, category, is_transfer, created_at, updated_at)
         VALUES (?1, 'To Savings', '#8E8E93', 'Transfers', 1, '2026-01-01', '2026-01-01')",
        [CC_PAYMENT],
    )
    .unwrap();
    for day in 1..=4 {
        let tags = if day % 2 == 0 { vec![ZED_TAG, CC_PAYMENT] } else { vec![ZED_TAG] };
        add(&mut conn, "", &format!("2026-12-0{day}"), &tags);
    }
    assert_eq!(group(&with_mode(&conn, pay_zed(), USUAL)), [(ZED_TAG, SuggestReason::TagName)], "two of four");
    add(&mut conn, "", "2026-12-05", &[ZED_TAG, CC_PAYMENT]);
    assert_eq!(ids(&with_mode(&conn, pay_zed(), USUAL)), [ZED_TAG, CC_PAYMENT], "three of five");
}

#[test]
fn only_the_last_twenty_expenses_with_the_named_tag_make_its_companions() {
    let mut conn = fresh();
    add_tag(&conn, ZED_TAG, "Zed");
    add_tag(&conn, CC_PAYMENT, "CC Payment");
    add_tag(&conn, GAMES, "Games");
    for day in 1..=25 {
        add(&mut conn, "", &format!("2026-10-{day:02}"), &[ZED_TAG, CC_PAYMENT]);
    }
    for day in 1..=11 {
        add(&mut conn, "", &format!("2026-12-{day:02}"), &[ZED_TAG, GAMES]);
    }
    let reason = merged(vec![ReasonPart::TagName, usually_with(&["Games"])]);
    assert_eq!(group(&with_mode(&conn, pay_zed(), USUAL)), [(ZED_TAG, reason.clone()), (GAMES, reason)]);
}

#[test]
fn the_learned_tags_the_name_leaves_out_join_the_group_and_its_reason() {
    let mut conn = owner_pattern();
    for day in 8..=11 {
        add(&mut conn, "Payment · ZED", &format!("2026-12-{day:02}"), &[SHOPPING, CC_PAYMENT]);
    }
    for day in 12..=15 {
        add(&mut conn, "Payment · ZED", &format!("2026-12-{day:02}"), &[SHOPPING]);
    }
    let found = with_mode(&conn, pay_zed(), USUAL);
    let reason = merged(vec![
        ReasonPart::TagName,
        usually_with(&["CC Payment"]),
        ReasonPart::LearnedPayee { payee: "ZED".into(), count: 8, set: true },
    ]);
    assert_eq!(
        group(&found),
        [(ZED_TAG, reason.clone()), (CC_PAYMENT, reason.clone()), (SHOPPING, reason)],
        "{found:?}"
    );
    let most_used = with_mode(&conn, pay_zed(), OLD);
    let one = merged(vec![ReasonPart::TagName, usually_with(&["CC Payment"])]);
    assert_eq!(group(&most_used), [(ZED_TAG, one.clone()), (CC_PAYMENT, one)], "the most used tag is CC Payment");
    assert_eq!(
        most_used.get(2).map(|found| (found.tag_id, found.reason.clone())),
        Some((SHOPPING, SuggestReason::LearnedPayee { payee: "ZED".into(), count: 8, set: false }))
    );
}

#[test]
fn a_named_tag_with_only_a_learned_tag_to_add_names_the_payee() {
    let mut conn = fresh();
    add_tag(&conn, ZED_TAG, "Zed");
    add_tag(&conn, CC_PAYMENT, "CC Payment");
    for day in 1..=3 {
        add(&mut conn, "Payment · ZED", &format!("2026-12-0{day}"), &[CC_PAYMENT]);
    }
    let reason =
        merged(vec![ReasonPart::TagName, ReasonPart::LearnedPayee { payee: "ZED".into(), count: 3, set: false }]);
    for mode in ALL_MODES {
        assert_eq!(
            group(&with_mode(&conn, pay_zed(), mode)),
            [(ZED_TAG, reason.clone()), (CC_PAYMENT, reason.clone())],
            "{mode:?}"
        );
    }
}

#[test]
fn a_merged_group_holds_at_most_four_tags() {
    let mut conn = fresh();
    add_tag(&conn, ZED_TAG, "Zed");
    add(&mut conn, "", "2026-12-01", &[ZED_TAG, ELECTRICITY, SHOPPING, GROCERIES, DINING, SNACKS]);
    assert_eq!(
        group(&with_mode(&conn, pay_zed(), USUAL)),
        [(ZED_TAG, SuggestReason::TagName)],
        "one expense makes no companions"
    );
    for day in 2..=3 {
        add(&mut conn, "", &format!("2026-12-0{day}"), &[ZED_TAG, ELECTRICITY, SHOPPING, GROCERIES, DINING, SNACKS]);
    }
    let found = with_mode(&conn, pay_zed(), USUAL);
    let reason = merged(vec![ReasonPart::TagName, usually_with(&["Electricity", "Shopping", "Groceries"])]);
    assert_eq!(
        group(&found),
        [(ZED_TAG, reason.clone()), (ELECTRICITY, reason.clone()), (SHOPPING, reason.clone()), (GROCERIES, reason)]
    );
}

#[test]
fn a_charge_row_keeps_its_one_tag_and_generic_names_never_match() {
    let conn = owner_pattern();
    for mode in ALL_MODES {
        let fee = with_mode(&conn, scanned("Fee · ZED", "ZED", SuggestKind::Fee), mode);
        assert_eq!(
            fee.iter().map(|found| (found.tag_id, found.reason.clone())).collect::<Vec<_>>(),
            [(FEES, SuggestReason::TagName)],
            "{mode:?}"
        );
        let payment = with_mode(&conn, item("Payment"), mode);
        assert!(!ids(&payment).contains(&CC_PAYMENT), "{mode:?}: {payment:?}");
    }
}

#[test]
fn the_companions_leave_out_the_expense_being_edited() {
    let mut conn = fresh();
    add_tag(&conn, ZED_TAG, "Zed");
    add_tag(&conn, CC_PAYMENT, "CC Payment");
    add(&mut conn, "", "2026-12-01", &[ZED_TAG, CC_PAYMENT]);
    add(&mut conn, "", "2026-12-02", &[ZED_TAG, CC_PAYMENT]);
    let edited = add(&mut conn, "", "2026-12-03", &[ZED_TAG, CC_PAYMENT]);
    add(&mut conn, "", "2026-12-04", &[ZED_TAG]);
    add(&mut conn, "", "2026-12-05", &[ZED_TAG]);
    assert_eq!(ids(&with_mode(&conn, typed("Zed"), USUAL)), [ZED_TAG, CC_PAYMENT], "three of five");
    let editing = SuggestQuery { exclude_expense_id: Some(edited), ..typed("Zed") };
    assert_eq!(group(&with_mode(&conn, editing, USUAL)), [(ZED_TAG, SuggestReason::TagName)], "two of four");
}

const NOVA: i64 = 25;

/// Review probe (M1): a receipt item with its own history and a named tag with a companion.
fn nova_snacks() -> Connection {
    let mut conn = fresh();
    for (day, notes) in [(1, "Chips"), (2, "Popcorn"), (3, "Crackers")] {
        add(&mut conn, notes, &format!("2026-12-0{day}"), &[SNACKS, DINING]);
    }
    add(&mut conn, "nova snacks", "2026-12-04", &[SNACKS, GROCERIES]);
    conn
}

#[test]
fn a_receipt_item_keeps_its_own_history_first_without_companions() {
    let conn = nova_snacks();
    let learned = SuggestReason::LearnedPayee { payee: "nova snacks".into(), count: 1, set: true };
    let day = SuggestReason::SameItem { date: chrono::NaiveDate::from_ymd_opt(2026, 12, 4).unwrap() };
    for query in [item("nova snacks"), typed("nova snacks")] {
        for mode in [USUAL, COMMON_SET] {
            let found = with_mode(&conn, query.clone(), mode);
            assert_eq!(group(&found), [(GROCERIES, learned.clone()), (SNACKS, learned.clone())], "{mode:?} {query:?}");
        }
        let found = with_mode(&conn, query.clone(), OLD);
        assert_eq!(group(&found), [(SNACKS, day.clone()), (GROCERIES, day.clone())], "{query:?}");
        for mode in ALL_MODES {
            let found = with_mode(&conn, query.clone(), mode);
            assert!(found.iter().all(|found| !matches!(found.reason, SuggestReason::Merged { .. })), "{found:?}");
        }
    }
}

#[test]
fn only_the_editor_lets_a_whole_note_part_stand_in_for_the_payee() {
    let conn = nova_snacks();
    for mode in ALL_MODES {
        let receipt_row = with_mode(&conn, item("SNACKS"), mode);
        assert_eq!(group(&receipt_row), [(SNACKS, SuggestReason::TagName)], "{mode:?}: a receipt row never merges");
        let reason = merged(vec![ReasonPart::TagName, usually_with(&["Dining Out"])]);
        let typed_row = with_mode(&conn, typed("Snacks"), mode);
        assert_eq!(group(&typed_row), [(SNACKS, reason.clone()), (DINING, reason)], "{mode:?}");
        let part = with_mode(&conn, typed("Store run · snack"), mode);
        assert_eq!(ids(&part).get(..2), Some(&[SNACKS, DINING][..]), "{mode:?}: a whole part, either plural");
        let split = with_mode(&conn, typed("out · dining"), mode);
        assert!(
            split.iter().all(|found| !matches!(found.reason, SuggestReason::Merged { .. })),
            "{mode:?}: a tag name split over two parts is no whole part: {split:?}"
        );
    }
}

#[test]
fn a_named_tag_needs_three_carrying_expenses_for_companions() {
    let mut conn = fresh();
    add_tag(&conn, ZED_TAG, "Zed");
    add_tag(&conn, CC_PAYMENT, "CC Payment");
    for day in 1..=2 {
        add(&mut conn, "", &format!("2026-12-0{day}"), &[ZED_TAG, CC_PAYMENT]);
        for mode in ALL_MODES {
            assert_eq!(group(&with_mode(&conn, pay_zed(), mode)), [(ZED_TAG, SuggestReason::TagName)], "{day}");
        }
    }
    add(&mut conn, "", "2026-12-03", &[ZED_TAG, CC_PAYMENT]);
    for mode in ALL_MODES {
        assert_eq!(ids(&with_mode(&conn, pay_zed(), mode)), [ZED_TAG, CC_PAYMENT], "{mode:?}");
    }
}

#[test]
fn a_limit_stops_at_the_merged_group_when_the_cap_cuts_the_learned_set() {
    let mut conn = fresh();
    add_tag(&conn, ZED_TAG, "Zed");
    for day in 1..=2 {
        add(&mut conn, "Payment · ZED", &format!("2026-12-0{day}"), &[ELECTRICITY, SHOPPING, GROCERIES, DINING]);
    }
    let found = with_mode(&conn, pay_zed(), USUAL);
    let reason =
        merged(vec![ReasonPart::TagName, ReasonPart::LearnedPayee { payee: "ZED".into(), count: 2, set: true }]);
    assert_eq!(
        group(&found),
        [(ZED_TAG, reason.clone()), (ELECTRICITY, reason.clone()), (SHOPPING, reason.clone()), (GROCERIES, reason)]
    );
    assert_eq!(ids(&found).get(4), Some(&DINING), "{found:?}");
    for limit in [1, 3, 4] {
        assert_eq!(ids(&tag_suggestions::limited(found.clone(), limit)), [ZED_TAG, ELECTRICITY, SHOPPING, GROCERIES]);
    }
    assert_eq!(tag_suggestions::limited(found, 5).len(), 5);
}

#[test]
fn the_twenty_first_expense_with_the_named_tag_is_outside_its_window() {
    let mut conn = fresh();
    add_tag(&conn, ZED_TAG, "Zed");
    add_tag(&conn, CC_PAYMENT, "CC Payment");
    add(&mut conn, "", "2026-10-01", &[ZED_TAG, CC_PAYMENT]);
    for day in 1..=20 {
        let tags = if day % 2 == 0 { vec![ZED_TAG, CC_PAYMENT] } else { vec![ZED_TAG] };
        add(&mut conn, "", &format!("2026-12-{day:02}"), &tags);
    }
    assert_eq!(group(&with_mode(&conn, pay_zed(), USUAL)), [(ZED_TAG, SuggestReason::TagName)], "10 of the last 20");
}

#[test]
fn an_edit_still_leaves_a_full_window_of_twenty() {
    let mut conn = fresh();
    add_tag(&conn, ZED_TAG, "Zed");
    add_tag(&conn, CC_PAYMENT, "CC Payment");
    add(&mut conn, "", "2026-10-01", &[ZED_TAG]);
    let mut edited = 0;
    for day in 1..=20 {
        let tags = if day <= 11 { vec![ZED_TAG, CC_PAYMENT] } else { vec![ZED_TAG] };
        let id = add(&mut conn, "", &format!("2026-12-{day:02}"), &tags);
        if day == 11 {
            edited = id;
        }
    }
    assert_eq!(ids(&with_mode(&conn, pay_zed(), USUAL)), [ZED_TAG, CC_PAYMENT], "11 of the last 20");
    let editing = SuggestQuery { exclude_expense_id: Some(edited), ..pay_zed() };
    assert_eq!(
        group(&with_mode(&conn, editing, USUAL)),
        [(ZED_TAG, SuggestReason::TagName)],
        "10 of 20: the 21st latest fills the window"
    );
}

#[test]
fn every_named_tag_brings_its_own_companions() {
    let mut conn = fresh();
    add_tag(&conn, ZED_TAG, "Zed");
    add_tag(&conn, CC_PAYMENT, "CC Payment");
    add_tag(&conn, GAMES, "Games");
    add_tag(&conn, NOVA, "Nova");
    for day in 1..=3 {
        add(&mut conn, "", &format!("2026-12-0{day}"), &[ZED_TAG, CC_PAYMENT]);
        add(&mut conn, "", &format!("2026-12-1{day}"), &[NOVA, GAMES]);
    }
    let found = with_mode(&conn, scanned("Payment · Zed Nova", "Zed Nova", SuggestKind::Item), USUAL);
    let reason = merged(vec![ReasonPart::TagName, usually_with(&["Games", "CC Payment"])]);
    assert_eq!(
        group(&found),
        [(NOVA, reason.clone()), (ZED_TAG, reason.clone()), (GAMES, reason.clone()), (CC_PAYMENT, reason)]
    );
}
