//! "Usually next" (decisions 57, 58, 62): expenses saved within 30 minutes of each other at least 3
//! times form a group; when part of a group was saved today, the rest is predicted with its usual
//! amount and tag set. A dismissal hides a predicted member for the day; three in a row stop it.

#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use chrono::NaiveDate;
use proptest::prelude::*;
use rusqlite::Connection;
use store::models::{NewExpense, PayeeTagMode, UsualNext};
use store::read::usually_next::{self, Cache, NextIndex};
use store::usually_next_json::{self, Dismissal, Dismissals};
use store::write::expenses;
use support::{mem, now, MANILA};

const MP2: i64 = 1;
const SAVINGS: i64 = 2;
const BANK_FEES: i64 = 3;
const INSTAPAY: i64 = 4;
const COFFEE: i64 = 5;
const SNACKS: i64 = 6;
const EXTRA: i64 = 7;

const TRANSFER: &str = "Transfer · Pag-IBIG MP2";
const FEE_MP2: &str = "Fee · Pag-IBIG MP2";
const FEE_INSTAPAY: &str = "Fee · InstaPay";

fn fresh() -> Connection {
    let conn = mem();
    conn.execute("DELETE FROM tags", []).unwrap();
    for (id, name) in [
        (MP2, "MP2"),
        (SAVINGS, "Savings"),
        (BANK_FEES, "Bank Fees"),
        (INSTAPAY, "InstaPay"),
        (COFFEE, "Coffee"),
        (SNACKS, "Snacks"),
        (EXTRA, "Extra"),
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

fn add_in(conn: &mut Connection, notes: &str, spent_at: &str, amount: u64, currency: Option<&str>, tags: &[i64]) {
    let expense = NewExpense {
        amount_minor: amount,
        notes: notes.into(),
        spent_at: spent_at.into(),
        tag_ids: tags.to_vec(),
        currency_code: currency.map(String::from),
        rate: currency.map(|_| store::models::RateInput {
            rate: "56".into(),
            source: store::models::RateSource::Manual,
            date: "2026-12-01".into(),
        }),
    };
    expenses::create(conn, &expense, now()).unwrap();
}

fn add(conn: &mut Connection, notes: &str, spent_at: &str, amount: u64, tags: &[i64]) {
    add_in(conn, notes, spent_at, amount, None, tags);
}

/// A Manila time on a December 2026 day.
fn at(day: u32, time: &str) -> String {
    format!("2026-12-{day:02}T{time}+08:00")
}

fn date(day: u32) -> NaiveDate {
    NaiveDate::from_ymd_opt(2026, 12, day).unwrap()
}

fn zone() -> zone::DeviceZone {
    zone::DeviceZone::parse(MANILA).unwrap()
}

/// The transfer, its fee and the InstaPay fee, five minutes apart, on one day.
fn habit(conn: &mut Connection, day: u32) {
    add(conn, TRANSFER, &at(day, "09:00:00"), 500_000, &[MP2, SAVINGS]);
    add(conn, FEE_MP2, &at(day, "09:05:00"), 1_500, &[BANK_FEES, MP2]);
    add(conn, FEE_INSTAPAY, &at(day, "09:10:00"), 1_000, &[BANK_FEES, INSTAPAY]);
}

fn predict_in(conn: &Connection, day: u32, mode: PayeeTagMode) -> Vec<UsualNext> {
    usually_next::predict(conn, date(day), &zone(), mode).unwrap()
}

fn predict(conn: &Connection, day: u32) -> Vec<UsualNext> {
    predict_in(conn, day, PayeeTagMode::UsualTags)
}

fn notes(found: &[UsualNext]) -> Vec<&str> {
    found.iter().map(|found| found.note.as_str()).collect()
}

fn dismiss(conn: &mut Connection, day: u32, found: &UsualNext) {
    let index = NextIndex::build(conn).unwrap();
    store::write::usually_next::dismiss(conn, &index, &found.member, date(day), &zone(), now()).unwrap();
}

fn stored(conn: &Connection) -> Option<String> {
    store::read::app_state::get(conn, usually_next_json::KEY).ok().map(|entry| entry.value)
}

#[test]
fn a_group_saved_three_times_predicts_its_missing_members_with_their_usual_amounts_and_tags() {
    let mut conn = fresh();
    for day in 1..=3 {
        habit(&mut conn, day);
    }
    add(&mut conn, TRANSFER, &at(20, "08:00:00"), 500_000, &[MP2, SAVINGS]);

    let found = predict(&conn, 20);

    assert_eq!(notes(&found), [FEE_MP2, FEE_INSTAPAY]);
    let fee = &found[0];
    assert_eq!((fee.amount_minor, fee.currency_code.as_str(), fee.currency_exponent), (1_500, "PHP", 2));
    assert_eq!(fee.tag_ids, [MP2, BANK_FEES]);
    assert_eq!((fee.count, fee.with_note.as_str()), (3, TRANSFER));
    assert_eq!(found[1].tag_ids, [BANK_FEES, INSTAPAY]);
    assert_eq!(found[1].amount_minor, 1_000);
    assert_ne!(fee.member, found[1].member);
    assert!(fee.member.len() == 16 && fee.member.chars().all(|digit| digit.is_ascii_hexdigit()));
}

#[test]
fn fewer_than_three_sessions_together_predict_nothing() {
    let mut conn = fresh();
    for day in 1..=2 {
        habit(&mut conn, day);
    }
    add(&mut conn, TRANSFER, &at(20, "08:00:00"), 500_000, &[MP2, SAVINGS]);
    assert_eq!(predict(&conn, 20), []);

    habit(&mut conn, 3);
    assert_eq!(notes(&predict(&conn, 20)), [FEE_MP2, FEE_INSTAPAY]);
}

#[test]
fn an_expense_joins_a_session_within_thirty_minutes_of_the_previous_one_in_it() {
    let mut conn = fresh();
    for day in 1..=3 {
        add(&mut conn, "Coffee", &at(day, "09:00:00"), 15_000, &[COFFEE]);
        add(&mut conn, "Croissant", &at(day, "09:30:00"), 9_000, &[SNACKS]);
        add(&mut conn, "Water", &at(day, "10:00:00"), 3_000, &[SNACKS]);
        add(&mut conn, "Juice", &at(day, "10:30:01"), 3_000, &[SNACKS]);
    }
    add(&mut conn, "Coffee", &at(20, "07:00:00"), 15_000, &[COFFEE]);

    assert_eq!(notes(&predict(&conn, 20)), ["Croissant", "Water"], "a gap of 30:00 is in, 30:01 is out");
}

#[test]
fn something_saved_just_before_a_habit_does_not_split_it() {
    let mut conn = fresh();
    for (day, errand) in [(1, "Parking"), (2, "Load"), (3, "Bus fare"), (4, "Printing"), (5, "Tricycle"), (6, "Snacks")]
    {
        add(&mut conn, errand, &at(day, "11:40:00"), 2_000, &[EXTRA]);
        add(&mut conn, "Lunch", &at(day, "12:05:00"), 20_000, &[SNACKS]);
        add(&mut conn, "Coffee", &at(day, "12:15:00"), 15_000, &[COFFEE]);
    }
    add(&mut conn, "Lunch", &at(20, "12:00:00"), 20_000, &[SNACKS]);

    assert_eq!(notes(&predict(&conn, 20)), ["Coffee"]);
}

#[test]
fn a_session_spans_at_most_two_hours_from_its_first_expense() {
    let mut conn = fresh();
    for day in 1..=3 {
        add(&mut conn, "Coffee", &at(day, "09:00:00"), 15_000, &[COFFEE]);
        for (minute, filler) in [("09:30:00", "Emails"), ("10:00:00", "Meeting"), ("10:30:00", "Standup")] {
            add(&mut conn, filler, &at(day, minute), 100, &[EXTRA]);
        }
        add(&mut conn, "Croissant", &at(day, "11:00:00"), 9_000, &[SNACKS]);
        add(&mut conn, "Water", &at(day, "11:00:01"), 3_000, &[SNACKS]);
    }
    add(&mut conn, "Coffee", &at(20, "07:00:00"), 15_000, &[COFFEE]);

    let predicted = predict(&conn, 20);
    let found = notes(&predicted);
    assert!(found.contains(&"Croissant"), "{found:?}: two hours exactly is in");
    assert!(!found.contains(&"Water"), "{found:?}: a second more starts a new session");
    assert_eq!(found.len(), 4, "{found:?}: three fillers and the croissant, under the cap of five");
    assert_eq!(usually_next::MAX_SESSION_SPAN_MINUTES, 120);
}

#[test]
fn a_dismissed_member_stops_for_every_trigger_while_an_accepted_one_stays_suggested() {
    let mut conn = fresh();
    for day in 1..=10 {
        habit(&mut conn, day);
    }
    for day in 11..=13 {
        add(&mut conn, TRANSFER, &at(day, "08:00:00"), 500_000, &[MP2, SAVINGS]);
        let found = predict(&conn, day);
        assert_eq!(notes(&found), [FEE_MP2, FEE_INSTAPAY], "day {day}");
        add(&mut conn, FEE_MP2, &at(day, "08:05:00"), 1_500, &[BANK_FEES, MP2]);
        dismiss(&mut conn, day, &found[1]);
    }
    add(&mut conn, TRANSFER, &at(14, "08:00:00"), 500_000, &[MP2, SAVINGS]);

    assert_eq!(notes(&predict(&conn, 14)), [FEE_MP2], "the accepted fee stays suggested");
    add(&mut conn, FEE_MP2, &at(14, "08:05:00"), 1_500, &[BANK_FEES, MP2]);
    assert_eq!(predict(&conn, 14), [], "the MP2 fee as the trigger does not bring InstaPay back");
}

#[test]
fn only_past_sessions_count_so_what_is_saved_today_never_lowers_the_share() {
    let mut conn = fresh();
    for day in 1..=3 {
        habit(&mut conn, day);
    }
    for day in 4..=5 {
        add(&mut conn, TRANSFER, &at(day, "09:00:00"), 500_000, &[MP2, SAVINGS]);
    }
    add(&mut conn, TRANSFER, &at(20, "08:00:00"), 500_000, &[MP2, SAVINGS]);

    assert_eq!(notes(&predict(&conn, 20)), [FEE_MP2, FEE_INSTAPAY], "3 of 5 past sessions");
}

#[test]
fn a_stopped_suggestion_stays_stopped_when_its_group_changes() {
    let mut conn = fresh();
    for day in 1..=10 {
        habit(&mut conn, day);
    }
    for day in 11..=13 {
        add(&mut conn, TRANSFER, &at(day, "08:00:00"), 500_000, &[MP2, SAVINGS]);
        for found in predict(&conn, day) {
            dismiss(&mut conn, day, &found);
        }
    }
    add(&mut conn, TRANSFER, &at(14, "08:00:00"), 500_000, &[MP2, SAVINGS]);
    assert_eq!(predict(&conn, 14), [], "stopped");
    for day in 14..=25 {
        add(&mut conn, TRANSFER, &at(day, "07:59:00"), 500_000, &[MP2, SAVINGS]);
        add(&mut conn, FEE_MP2, &at(day, "08:05:00"), 1_500, &[BANK_FEES, MP2]);
    }
    add(&mut conn, TRANSFER, &at(26, "08:00:00"), 500_000, &[MP2, SAVINGS]);

    assert_eq!(predict(&conn, 26), [], "the group is now the transfer and its own fee: still stopped");
}

#[test]
fn members_saved_today_are_never_predicted() {
    let mut conn = fresh();
    for day in 1..=3 {
        habit(&mut conn, day);
    }
    add(&mut conn, TRANSFER, &at(20, "08:00:00"), 500_000, &[MP2, SAVINGS]);
    add(&mut conn, FEE_MP2, &at(20, "18:00:00"), 1_500, &[BANK_FEES]);
    assert_eq!(notes(&predict(&conn, 20)), [FEE_INSTAPAY]);

    add(&mut conn, "fee  ·  INSTAPAY", &at(20, "21:00:00"), 2_000, &[]);
    assert_eq!(predict(&conn, 20), [], "the same note words are the same member");
}

#[test]
fn only_a_member_saved_today_in_the_device_zone_predicts() {
    let mut conn = fresh();
    for day in 1..=3 {
        habit(&mut conn, day);
    }
    add(&mut conn, TRANSFER, &at(19, "08:00:00"), 500_000, &[MP2, SAVINGS]);
    assert_eq!(predict(&conn, 20), [], "yesterday's transfer predicts nothing today");
    assert_eq!(predict(&conn, 1), [], "a day whose group is complete predicts nothing");

    add(&mut conn, TRANSFER, "2026-12-19T17:30:00Z", 500_000, &[MP2, SAVINGS]);
    assert_eq!(notes(&predict(&conn, 20)), [FEE_MP2, FEE_INSTAPAY], "01:30 in Manila is today");
}

#[test]
fn an_expense_without_a_time_never_joins_a_session() {
    let mut conn = fresh();
    for day in 1..=3 {
        add(&mut conn, "Coffee", &format!("2026-12-{day:02}"), 15_000, &[COFFEE]);
        add(&mut conn, "Croissant", &format!("2026-12-{day:02}"), 9_000, &[SNACKS]);
    }
    add(&mut conn, "Coffee", &at(20, "07:00:00"), 15_000, &[COFFEE]);
    assert_eq!(predict(&conn, 20), []);
}

#[test]
fn a_member_that_comes_in_at_most_half_of_the_sessions_is_not_usual() {
    let mut conn = fresh();
    for day in 1..=3 {
        add(&mut conn, "Coffee", &at(day, "09:00:00"), 15_000, &[COFFEE]);
        add(&mut conn, "Croissant", &at(day, "09:10:00"), 9_000, &[SNACKS]);
    }
    for day in 4..=6 {
        add(&mut conn, "Coffee", &at(day, "09:00:00"), 15_000, &[COFFEE]);
    }
    add(&mut conn, "Coffee", &at(20, "07:00:00"), 15_000, &[COFFEE]);
    assert_eq!(predict(&conn, 20), [], "3 of 6 coffees");

    add(&mut conn, "Croissant", &at(20, "07:05:00"), 9_000, &[SNACKS]);
    assert_eq!(notes(&predict(&conn, 20)), [] as [&str; 0], "saved today");
    let mut conn = fresh();
    for day in 1..=3 {
        add(&mut conn, "Coffee", &at(day, "09:00:00"), 15_000, &[COFFEE]);
        add(&mut conn, "Croissant", &at(day, "09:10:00"), 9_000, &[SNACKS]);
    }
    for day in 4..=6 {
        add(&mut conn, "Coffee", &at(day, "09:00:00"), 15_000, &[COFFEE]);
    }
    add(&mut conn, "Croissant", &at(20, "07:05:00"), 9_000, &[SNACKS]);
    assert_eq!(notes(&predict(&conn, 20)), ["Coffee"], "every croissant came with a coffee");
}

#[test]
fn the_usual_amount_is_the_most_common_the_latest_on_a_tie_in_its_own_currency() {
    let mut conn = fresh();
    for (day, fee) in [(1, 1_500), (2, 2_000), (3, 1_500), (4, 2_500)] {
        add(&mut conn, TRANSFER, &at(day, "09:00:00"), 500_000, &[MP2]);
        add(&mut conn, FEE_MP2, &at(day, "09:05:00"), fee, &[BANK_FEES]);
    }
    for (day, price) in [(5, 499), (6, 999), (7, 1_299)] {
        add(&mut conn, "Netflix", &at(day, "20:00:00"), 100, &[EXTRA]);
        add_in(&mut conn, "Spotify", &at(day, "20:01:00"), price, Some("USD"), &[EXTRA]);
    }
    add(&mut conn, TRANSFER, &at(20, "08:00:00"), 500_000, &[MP2]);
    add(&mut conn, "Netflix", &at(20, "08:00:00"), 100, &[EXTRA]);

    let found = predict(&conn, 20);

    let fee = found.iter().find(|found| found.note == FEE_MP2).unwrap();
    assert_eq!(fee.amount_minor, 1_500, "most common");
    let spotify = found.iter().find(|found| found.note == "Spotify").unwrap();
    assert_eq!((spotify.amount_minor, spotify.currency_code.as_str()), (1_299, "USD"), "all once: the latest");
}

#[test]
fn the_tag_set_follows_the_payee_tag_mode() {
    let mut conn = fresh();
    for (day, tags) in [
        (1, vec![COFFEE, SNACKS, EXTRA]),
        (2, vec![COFFEE, SNACKS, EXTRA]),
        (3, vec![COFFEE, SNACKS]),
        (4, vec![COFFEE, MP2]),
    ] {
        add(&mut conn, "Coffee", &at(day, "09:00:00"), 15_000, &[COFFEE]);
        add(&mut conn, "Croissant", &at(day, "09:10:00"), 9_000, &tags);
    }
    add(&mut conn, "Coffee", &at(20, "07:00:00"), 15_000, &[COFFEE]);

    let tags = |mode| predict_in(&conn, 20, mode).remove(0).tag_ids;
    assert_eq!(tags(PayeeTagMode::UsualTags), [COFFEE, SNACKS]);
    assert_eq!(tags(PayeeTagMode::MostUsedTag), [COFFEE]);
    assert_eq!(tags(PayeeTagMode::MostCommonSet), [COFFEE, SNACKS, EXTRA]);
}

#[test]
fn notes_of_only_generic_words_match_by_their_tag_sets() {
    let mut conn = fresh();
    for day in 1..=3 {
        add(&mut conn, "Transfer", &at(day, "09:00:00"), 500_000, &[SAVINGS]);
        add(&mut conn, "Fee", &at(day, "09:01:00"), 1_500, &[BANK_FEES]);
        add(&mut conn, "", &at(day, "12:00:00"), 20_000, &[COFFEE]);
        add(&mut conn, "", &at(day, "12:02:00"), 5_000, &[SNACKS]);
    }
    add(&mut conn, "Transfer", &at(20, "08:00:00"), 100_000, &[MP2]);
    add(&mut conn, "", &at(20, "08:00:00"), 3_000, &[]);
    assert_eq!(predict(&conn, 20), [], "another transfer, an untagged expense without a note");

    add(&mut conn, "Transfer", &at(20, "09:00:00"), 500_000, &[SAVINGS]);
    add(&mut conn, "", &at(20, "12:00:00"), 20_000, &[COFFEE]);
    let found = predict(&conn, 20);
    assert_eq!(notes(&found), ["Fee", ""]);
    assert_eq!(found[1].tag_ids, [SNACKS]);
}

#[test]
fn a_dismissal_hides_that_prediction_for_the_day_only() {
    let mut conn = fresh();
    for day in 1..=10 {
        habit(&mut conn, day);
    }
    add(&mut conn, TRANSFER, &at(20, "08:00:00"), 500_000, &[MP2, SAVINGS]);
    let found = predict(&conn, 20);

    dismiss(&mut conn, 20, &found[1]);

    assert_eq!(notes(&predict(&conn, 20)), [FEE_MP2]);
    add(&mut conn, TRANSFER, &at(21, "08:00:00"), 500_000, &[MP2, SAVINGS]);
    assert_eq!(notes(&predict(&conn, 21)), [FEE_MP2, FEE_INSTAPAY]);
    let value = stored(&conn).unwrap();
    assert_eq!(usually_next_json::decode(&value).members.len(), 1);
}

#[test]
fn three_dismissals_in_a_row_stop_that_member() {
    let mut conn = fresh();
    for day in 1..=10 {
        habit(&mut conn, day);
    }
    for day in 20..=22 {
        add(&mut conn, TRANSFER, &at(day, "08:00:00"), 500_000, &[MP2, SAVINGS]);
        let found = predict(&conn, day);
        assert_eq!(found.len(), 2, "day {day}");
        dismiss(&mut conn, day, &found[0]);
        dismiss(&mut conn, day, &found[0]);
        dismiss(&mut conn, day, &found[1]);
    }
    add(&mut conn, TRANSFER, &at(23, "08:00:00"), 500_000, &[MP2, SAVINGS]);

    assert_eq!(predict(&conn, 23), []);
    let value = usually_next_json::decode(&stored(&conn).unwrap());
    assert_eq!(
        value.members.iter().map(|kept| kept.streak).collect::<Vec<_>>(),
        [3, 3],
        "two dismissals on one day count once"
    );
}

#[test]
fn a_day_the_member_was_saved_breaks_its_row() {
    let mut conn = fresh();
    for day in 1..=10 {
        habit(&mut conn, day);
    }
    let dismiss_on = |conn: &mut Connection, day: u32| {
        add(conn, TRANSFER, &at(day, "08:00:00"), 500_000, &[MP2, SAVINGS]);
        let found = predict(conn, day);
        dismiss(conn, day, &found[0]);
    };
    dismiss_on(&mut conn, 20);
    dismiss_on(&mut conn, 21);
    habit(&mut conn, 22);
    dismiss_on(&mut conn, 23);
    dismiss_on(&mut conn, 24);
    add(&mut conn, TRANSFER, &at(25, "08:00:00"), 500_000, &[MP2, SAVINGS]);

    assert_eq!(predict(&conn, 25).len(), 2);
    assert_eq!(usually_next_json::decode(&stored(&conn).unwrap()).members[0].streak, 2);
}

#[test]
fn a_dismissal_of_nothing_predicted_today_writes_nothing() {
    let mut conn = fresh();
    for day in 1..=3 {
        habit(&mut conn, day);
    }
    let index = NextIndex::build(&conn).unwrap();
    let write = |conn: &mut Connection, member: &str| {
        store::write::usually_next::dismiss(conn, &index, member, date(20), &zone(), now()).unwrap();
    };
    write(&mut conn, "00000000000000aa");
    write(&mut conn, "not hex");
    assert_eq!(stored(&conn), None);
}

#[test]
fn the_dismissals_value_round_trips_and_anything_else_reads_as_empty() {
    let value = Dismissals {
        members: vec![
            Dismissal { member: 0xab, date: date(20), streak: 2 },
            Dismissal { member: u64::MAX, date: date(19), streak: 3 },
        ],
    };
    let text = usually_next_json::encode(&value);
    assert_eq!(
        text,
        r#"[{"member":"00000000000000ab","date":"2026-12-20","streak":2},{"member":"ffffffffffffffff","date":"2026-12-19","streak":3}]"#
    );
    assert_eq!(usually_next_json::decode(&text), value);
    for corrupt in [
        "",
        "{}",
        "[{]",
        r#"[{"member":"ab","date":"2026-12-20","streak":2}]"#,
        r#"[{"member":"00000000000000AB","date":"2026-12-20","streak":2}]"#,
        r#"[{"member":"00000000000000ab","date":"2026-13-20","streak":2}]"#,
        r#"[{"member":"00000000000000ab","date":"2026-12-20","streak":0}]"#,
        r#"[{"member":"00000000000000ab","date":"2026-12-20","streak":4}]"#,
        r#"[{"member":"00000000000000ab","date":"2026-12-20","streak":1,"extra":1}]"#,
        r#"[{"group":"00000000000000ab","date":"2026-12-20","streak":1,"hidden":[]}]"#,
        r#"[{"member":"00000000000000ab","date":"2026-12-20","streak":1},{"member":"00000000000000ab","date":"2026-12-21","streak":1}]"#,
    ] {
        assert_eq!(usually_next_json::decode(corrupt), Dismissals::default(), "{corrupt}");
    }
}

#[test]
fn the_dismissals_value_stays_bounded() {
    let full = Dismissals {
        members: (0..usually_next_json::MAX_RECORDS as u64)
            .map(|member| Dismissal { member: u64::MAX - member, date: date(20), streak: 3 })
            .collect(),
    };
    let text = usually_next_json::encode(&full);
    assert!(text.len() <= usually_next_json::MAX_BYTES, "{}", text.len());
    assert_eq!(usually_next_json::decode(&text), full);
    let mut over = full.clone();
    over.members.push(Dismissal { member: 1, date: date(20), streak: 1 });
    assert_eq!(usually_next_json::decode(&usually_next_json::encode(&over)), Dismissals::default());
    let padded = format!("{text}{}", " ".repeat(usually_next_json::MAX_BYTES));
    assert_eq!(usually_next_json::decode(&padded), Dismissals::default());
}

#[test]
fn a_full_list_forgets_the_oldest_stopped_member_first_and_never_the_record_just_written() {
    let full = |stopped: &dyn Fn(u64) -> bool| Dismissals {
        members: (0..usually_next_json::MAX_RECORDS as u64)
            .map(|member| Dismissal {
                member: member + 1,
                date: date(2 + u32::try_from(member % 20).unwrap()),
                streak: if stopped(member) { 3 } else { 1 },
            })
            .collect(),
    };
    let new = || Dismissal { member: 999, date: date(25), streak: 1 };

    let mut all_stopped = full(&|_| true);
    all_stopped.record(new());
    assert_eq!(all_stopped.members.len(), usually_next_json::MAX_RECORDS);
    assert_eq!(all_stopped.members[0].member, 999, "the latest first, kept");
    assert!(all_stopped.hides(999, date(25)));
    assert!(!all_stopped.members.iter().any(|kept| kept.member == 1), "the oldest stopped one goes");
    assert!(all_stopped.members.iter().any(|kept| kept.member == 21), "a later stopped one stays");

    let mut some_stopped = full(&|member| member == 5);
    some_stopped.record(new());
    assert!(!some_stopped.members.iter().any(|kept| kept.member == 6), "a stopped member goes before older ones");
    assert!(some_stopped.members.iter().any(|kept| kept.member == 1));

    let mut none_stopped = full(&|_| false);
    none_stopped.record(new());
    assert!(!none_stopped.members.iter().any(|kept| kept.member == 1), "then the oldest by date");
    assert!(none_stopped.members.iter().any(|kept| kept.member == 21));
    assert_eq!(none_stopped.members[0].member, 999);

    let mut behind = full(&|_| false);
    behind.record(Dismissal { member: 998, date: date(1), streak: 1 });
    assert_eq!(behind.members[0].member, 998, "a record older than all the others is still kept");
    assert!(!behind.members.iter().any(|kept| kept.member == 1));
}

/// With the index built, one prediction takes at most this long with 10,000 expenses (release).
const PREDICTION_BUDGET_MICROS: u128 = 5_000;
/// A debug build (no optimizations, a loaded test machine) gets this many times the budget.
const DEBUG_BUDGET_FACTOR: u128 = 10;

fn prediction_budget_micros() -> u128 {
    if cfg!(debug_assertions) {
        PREDICTION_BUDGET_MICROS * DEBUG_BUDGET_FACTOR
    } else {
        PREDICTION_BUDGET_MICROS
    }
}
const BENCH_EXPENSES: u32 = 10_000;
const BENCH_ROUNDS: u32 = 50;

#[test]
fn one_prediction_stays_under_five_milliseconds_with_ten_thousand_expenses() {
    let mut conn = fresh();
    let tx = conn.transaction().unwrap();
    let start = NaiveDate::from_ymd_opt(2024, 1, 1).unwrap().and_hms_opt(0, 0, 0).unwrap().and_utc();
    for index in 0..BENCH_EXPENSES {
        let (note, minutes) = match index % 5 {
            0 => ("Coffee".to_string(), 0),
            1 => ("Croissant".to_string(), 5),
            2 => (format!("Lunch {}", index % 40), 200),
            3 => (format!("Fee · Biller {}", index % 30), 400),
            _ => (format!("Transfer · Person {}", index % 60), 402),
        };
        let spent = start + chrono::Duration::days(i64::from(index / 5)) + chrono::Duration::minutes(minutes);
        tx.execute(
            "INSERT INTO expenses (amount_minor, currency_code, currency_exponent, notes, spent_at, created_at,
                 updated_at, main_amount_minor, main_currency_code, exchange_rate, rate_source, rate_date)
             VALUES (?1, 'PHP', 2, ?2, ?3, '2026-01-01', '2026-01-01', ?1, 'PHP', '1', 'same', '2026-01-01')",
            rusqlite::params![100 + index % 7, note, spent.to_rfc3339()],
        )
        .unwrap();
        tx.execute(
            "INSERT INTO expense_tags (expense_id, tag_id) VALUES (last_insert_rowid(), ?1)",
            [i64::from(index % 7 + 1)],
        )
        .unwrap();
    }
    tx.commit().unwrap();
    let today = (start + chrono::Duration::days(i64::from(BENCH_EXPENSES / 5))).date_naive();
    add(&mut conn, "Coffee", &format!("{today}T00:30:00+00:00"), 100, &[COFFEE]);
    add(&mut conn, "Fee · Biller 3", &format!("{today}T00:40:00+00:00"), 100, &[BANK_FEES]);
    let utc = zone::DeviceZone::parse("Z").unwrap();

    let mut cache = Cache::default();
    #[allow(clippy::disallowed_methods)]
    let built = std::time::Instant::now();
    let first = cache.predict(&conn, today, &utc, PayeeTagMode::UsualTags).unwrap();
    eprintln!("usually next: index build and first prediction {:?} for {BENCH_EXPENSES} expenses", built.elapsed());
    assert_eq!(notes(&first), ["Transfer · Person 39", "Croissant"], "numbers are not note words");
    for mode in [PayeeTagMode::UsualTags, PayeeTagMode::MostUsedTag, PayeeTagMode::MostCommonSet] {
        #[allow(clippy::disallowed_methods)]
        let started = std::time::Instant::now();
        for _ in 0..BENCH_ROUNDS {
            assert_eq!(cache.predict(&conn, today, &utc, mode).unwrap().len(), 2);
        }
        let per_prediction = started.elapsed().as_micros() / u128::from(BENCH_ROUNDS);
        eprintln!("usually next ({mode:?}): {per_prediction} µs per prediction");
        assert!(per_prediction < prediction_budget_micros(), "{mode:?}: {per_prediction} µs");
    }
    assert_eq!(cache.builds(), 1);
}

#[test]
fn the_kept_index_rebuilds_after_an_expense_write_and_not_after_a_dismissal() {
    let mut conn = fresh();
    for day in 1..=10 {
        habit(&mut conn, day);
    }
    let mut cache = Cache::default();
    assert_eq!(cache.predict(&conn, date(20), &zone(), PayeeTagMode::UsualTags).unwrap(), []);
    add(&mut conn, TRANSFER, &at(20, "08:00:00"), 500_000, &[MP2, SAVINGS]);
    let found = cache.predict(&conn, date(20), &zone(), PayeeTagMode::UsualTags).unwrap();
    assert_eq!(found.len(), 2);
    cache.dismiss(&mut conn, &found[0].member, date(20), &zone(), now()).unwrap();

    assert_eq!(notes(&cache.predict(&conn, date(20), &zone(), PayeeTagMode::UsualTags).unwrap()), [FEE_INSTAPAY]);
    assert_eq!(cache.builds(), 2);
}

/// One made-up expense: a member, a day, a minute of that day.
fn arb_history() -> impl Strategy<Value = Vec<(u8, u32, u32)>> {
    prop::collection::vec((0u8..6, 1u32..=8, 0u32..180), 0..60)
}

const MEMBERS: [&str; 6] = ["Coffee", "Croissant", "Fee · Biller", "Transfer · Biller", "Lunch", "Water"];

proptest! {
    #![proptest_config(ProptestConfig::with_cases(64))]

    #[test]
    fn predictions_are_deterministic_and_never_name_what_was_saved_today(history in arb_history()) {
        let mut conn = fresh();
        for (member, day, minute) in &history {
            let note = MEMBERS[usize::from(*member)];
            let time = format!("{:02}:{:02}:00", 8 + minute / 60, minute % 60);
            add(&mut conn, note, &at(*day, &time), 100 + u64::from(*member), &[i64::from(*member) + 1]);
        }
        let today = 8;
        let saved_today: Vec<&str> =
            history.iter().filter(|(_, day, _)| *day == today).map(|(member, _, _)| MEMBERS[usize::from(*member)]).collect();

        let once = predict(&conn, today);
        let again = predict(&conn, today);
        let mut cache = Cache::default();
        let kept = cache.predict(&conn, date(today), &zone(), PayeeTagMode::UsualTags).unwrap();

        prop_assert_eq!(&once, &again);
        prop_assert_eq!(&once, &kept);
        for found in &once {
            prop_assert!(found.count >= 3, "{:?}", found);
            prop_assert!(!saved_today.contains(&found.note.as_str()), "{:?}", found);
            prop_assert!(saved_today.contains(&found.with_note.as_str()), "{:?}", found);
        }
        let mut members: Vec<&str> = once.iter().map(|found| found.member.as_str()).collect();
        members.sort_unstable();
        members.dedup();
        prop_assert_eq!(members.len(), once.len());
    }
}
