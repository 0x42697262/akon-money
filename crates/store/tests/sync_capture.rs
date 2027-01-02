#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use rusqlite::Connection;
use store::error::StoreError;
use store::models::{NewExpense, NewTag, RateInput, RateSource, SavedScenario};
use support::{
    assert_dense_outbox, assert_register_matches_tables, count, fixture, later, mem, now, outbox, outbox_len,
    scratch_dir, sign_up, DEVICE_A, MANILA,
};
use sync::error::SyncError;
use sync::kind::EntityKind;

fn expense(amount_minor: u64, tags: &[i64]) -> NewExpense {
    NewExpense {
        amount_minor,
        notes: "jeepney".into(),
        spent_at: "2026-07-07T12:00:00+08:00".into(),
        tag_ids: tags.to_vec(),
        ..Default::default()
    }
}

fn foreign(amount_minor: u64, date: &str) -> NewExpense {
    NewExpense {
        amount_minor,
        spent_at: format!("{date}T12:00:00+08:00"),
        currency_code: Some("USD".into()),
        rate: Some(rate("56.5", date)),
        ..Default::default()
    }
}

fn rate(value: &str, date: &str) -> RateInput {
    RateInput { rate: value.into(), source: RateSource::Manual, date: date.into() }
}

fn tag(name: &str, id: Option<i64>) -> NewTag {
    NewTag { id, name: name.into(), color: "#112233".into(), category: "Custom".into(), is_transfer: false }
}

fn signed_in() -> Connection {
    let mut conn = mem();
    sign_up(&mut conn, DEVICE_A);
    conn
}

fn ops_of(conn: &Connection, before: i64) -> Vec<(String, bool)> {
    outbox(conn)
        .into_iter()
        .skip(before as usize)
        .map(|(_, kind, _, payload)| (kind, payload.contains("\"deleted\":true")))
        .collect()
}

fn step(conn: &Connection, before: i64, expected: &[(&str, bool)]) -> i64 {
    let ops = ops_of(conn, before);
    let expected: Vec<(String, bool)> = expected.iter().map(|(kind, dead)| (kind.to_string(), *dead)).collect();
    assert_eq!(ops, expected);
    assert_register_matches_tables(conn);
    assert_dense_outbox(conn);
    outbox_len(conn)
}

#[test]
fn sign_up_fills_the_register_for_every_synced_row_without_outbox_rows() {
    let dir = scratch_dir("sign-up");
    let path = dir.join("akon-money.db");
    std::fs::copy(fixture("synthetic-v8.db"), &path).unwrap();
    let mut conn = store::db::open(path.to_str().unwrap(), now()).unwrap();
    store::write::app_state::put(&mut conn, "akon-money:home-last-page:v1", "3", now()).unwrap();
    store::write::expenses::create(&mut conn, &expense(100, &[0]), now()).unwrap();
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_dirty"), 0, "nothing is captured before sign-up");
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_entity"), 0);

    sign_up(&mut conn, DEVICE_A);

    assert_eq!(outbox_len(&conn), 0);
    let entities = count(&conn, "SELECT COUNT(*) FROM sync_entity WHERE deleted = 0");
    let rows = count(
        &conn,
        "SELECT (SELECT COUNT(*) FROM expenses) + (SELECT COUNT(*) FROM tags) + (SELECT COUNT(*) FROM exchange_rates)
              + (SELECT COUNT(*) FROM app_state WHERE key <> 'akon-money:home-last-page:v1')",
    );
    assert_eq!(entities, rows);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_entity WHERE payload LIKE '%home-last-page%'"), 0);
    assert_eq!(count(&conn, &format!("SELECT COUNT(*) FROM sync_account WHERE device_id = '{DEVICE_A}'")), 1);
    let foreign_stamps =
        count(&conn, &format!("SELECT COUNT(*) FROM sync_entity WHERE hlc NOT LIKE '%{}'", DEVICE_A.simple()));
    assert_eq!(foreign_stamps, 0);
    assert_register_matches_tables(&conn);
    drop(conn);
    std::fs::remove_dir_all(&dir).unwrap();
}

#[test]
fn every_write_path_captures_one_op_per_changed_entity() {
    let mut conn = signed_in();
    let zone = zone::DeviceZone::parse(MANILA).unwrap();
    let mut seen = 0;

    let first = store::write::expenses::create(&mut conn, &expense(24_500, &[0, 1]), now()).unwrap();
    seen = step(&conn, seen, &[("expense", false)]);
    store::write::expenses::update(&mut conn, first.id, &expense(30_000, &[1]), later(1)).unwrap();
    seen = step(&conn, seen, &[("expense", false)]);
    store::write::expenses::set_spent_at(&mut conn, first.id, "2026-07-08", later(2)).unwrap();
    seen = step(&conn, seen, &[("expense", false)]);
    let more = store::write::expenses::restore_many(&mut conn, &[expense(1, &[]), expense(2, &[3])], now()).unwrap();
    seen = step(&conn, seen, &[("expense", false), ("expense", false)]);
    let ids: Vec<i64> = more.iter().map(|record| record.id).collect();
    store::write::expenses::retag_many(&mut conn, &ids, &[4], &[3], later(3)).unwrap();
    seen = step(&conn, seen, &[("expense", false), ("expense", false)]);
    store::write::expenses::delete_many(&mut conn, &ids, later(4)).unwrap();
    seen = step(&conn, seen, &[("expense", true), ("expense", true)]);
    store::write::expenses::delete(&mut conn, first.id, later(5)).unwrap();
    seen = step(&conn, seen, &[("expense", true)]);

    let created = store::write::tags::create(&mut conn, &tag("Ferry", None), now()).unwrap();
    seen = step(&conn, seen, &[("tag", false)]);
    store::write::tags::update(&mut conn, created.id, &tag("Boat", None), later(6)).unwrap();
    seen = step(&conn, seen, &[("tag", false)]);
    let renamed = store::write::tags::rename_category(&mut conn, "Bills", "Utilities", later(7)).unwrap();
    let expected: Vec<(&str, bool)> = (0..renamed).map(|_| ("tag", false)).collect();
    seen = step(&conn, seen, &expected);
    store::write::tags::delete(&mut conn, created.id, later(8)).unwrap();
    seen = step(&conn, seen, &[("tag", true)]);

    store::write::app_state::put(&mut conn, "akon-money:theme-mode:v1", "dark", now()).unwrap();
    seen = step(&conn, seen, &[("setting", false)]);
    let scenario = SavedScenario { name: "Less".into(), rules: Vec::new() };
    store::write::saved_scenarios::replace(&mut conn, &[scenario], now()).unwrap();
    seen = step(&conn, seen, &[("setting", false)]);
    store::write::currency::remember_rate(&conn, "USD", "PHP", &rate("56.5", "2026-07-07"), now()).unwrap();
    seen = step(&conn, seen, &[("rate", false)]);

    let rows =
        store::write::csv_import::expenses_from_csv("tags,spent_at,amount_minor\nKayak,2026-07-07,250\n").unwrap();
    store::write::csv_import::import_rows_summary(&mut conn, rows, now()).unwrap();
    seen = step(&conn, seen, &[("tag", false), ("expense", false)]);

    store::write::expenses::create(&mut conn, &foreign(1_000, "2026-07-09"), now()).unwrap();
    seen = step(&conn, seen, &[("expense", false)]);
    let provisional = RateInput { rate: "57".into(), source: RateSource::EcbProvisional, date: "2026-07-10".into() };
    let mut pending = foreign(2_000, "2026-07-10");
    pending.rate = Some(provisional);
    store::write::expenses::create(&mut conn, &pending, now()).unwrap();
    seen = step(&conn, seen, &[("expense", false)]);
    store::write::currency::apply_rate(
        &mut conn,
        "USD",
        &RateInput { rate: "58".into(), source: RateSource::Ecb, date: "2026-07-10".into() },
        now(),
    )
    .unwrap();
    seen = step(&conn, seen, &[("rate", false), ("expense", false)]);

    let expenses = count(&conn, "SELECT COUNT(*) FROM expenses");
    let rates =
        vec![("PHP".to_string(), rate("0.0177", "2026-07-07")), ("PHP".to_string(), rate("0.0176", "2026-07-08"))];
    store::write::currency::rebase_main_currency(&mut conn, "USD", &rates, &zone, later(9)).unwrap();
    let ops = ops_of(&conn, seen);
    assert_eq!(ops.iter().filter(|(kind, _)| kind == "expense").count() as i64, expenses);
    assert_eq!(ops.iter().filter(|(kind, _)| kind == "setting").count(), 1);
    assert!(ops.iter().all(|(_, dead)| !dead));
    assert_register_matches_tables(&conn);
    assert_dense_outbox(&conn);
}

#[test]
fn deleting_or_renumbering_a_tag_writes_no_expense_ops() {
    let mut conn = signed_in();
    store::write::expenses::create(&mut conn, &expense(100, &[0, 1]), now()).unwrap();
    store::write::expenses::create(&mut conn, &expense(200, &[0]), now()).unwrap();
    let before = outbox_len(&conn);

    store::write::tags::update(&mut conn, 0, &tag("Daily Food", Some(500)), later(1)).unwrap();
    assert_eq!(ops_of(&conn, before), vec![("tag".to_string(), false)]);
    assert_register_matches_tables(&conn);
    store::write::tags::delete(&mut conn, 500, later(2)).unwrap();
    assert_eq!(ops_of(&conn, before + 1), vec![("tag".to_string(), true)]);
    assert_register_matches_tables(&conn);
}

#[test]
fn a_renumber_rewrites_the_tag_number_settings_this_device_wrote() {
    let mut conn = signed_in();
    store::write::app_state::put(&mut conn, "akon-money:tag-order:v1", "[3,0,1]", now()).unwrap();
    let before = outbox_len(&conn);

    store::write::tags::update(&mut conn, 0, &tag("Daily Food", Some(500)), later(1)).unwrap();

    assert_eq!(store::read::app_state::get(&conn, "akon-money:tag-order:v1").unwrap().value, "[3,500,1]");
    let kinds: Vec<String> = ops_of(&conn, before).into_iter().map(|(kind, _)| kind).collect();
    assert_eq!(kinds, vec!["tag".to_string(), "setting".to_string()]);
    assert_register_matches_tables(&conn);
}

#[test]
fn device_only_keys_are_never_captured() {
    let mut conn = signed_in();
    for key in sync::constants::DEVICE_ONLY_KEYS {
        store::write::app_state::put(&mut conn, key, "7", now()).unwrap();
    }
    assert_eq!(outbox_len(&conn), 0);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_entity WHERE kind = 'setting'"), 0);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM app_state"), sync::constants::DEVICE_ONLY_KEYS.len() as i64);
    assert_register_matches_tables(&conn);
}

#[test]
fn the_sync_schedule_is_device_only_and_never_captured() {
    let mut conn = signed_in();
    let schedule = r#"{"sync_on_open":false,"background_check":"off"}"#;
    store::write::app_state::put(&mut conn, "akon-money:sync-schedule:v1", schedule, now()).unwrap();
    assert_eq!(outbox_len(&conn), 0);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_entity WHERE payload LIKE '%sync-schedule%'"), 0);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM app_state WHERE key = 'akon-money:sync-schedule:v1'"), 1);
    assert_register_matches_tables(&conn);
}

#[test]
fn the_scan_reader_choice_is_device_only_and_never_captured() {
    let mut conn = signed_in();
    store::write::app_state::put(&mut conn, "akon-money:scan-reader:v1", "tiny", now()).unwrap();
    assert_eq!(outbox_len(&conn), 0);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_entity WHERE payload LIKE '%scan-reader%'"), 0);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM app_state WHERE key = 'akon-money:scan-reader:v1'"), 1);
    assert_register_matches_tables(&conn);
}

#[test]
fn the_add_button_style_is_device_only_and_never_captured() {
    let mut conn = signed_in();
    store::write::app_state::put(&mut conn, "akon-money:add-button-style:v1", "speed-dial", now()).unwrap();
    assert_eq!(outbox_len(&conn), 0);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_entity WHERE payload LIKE '%add-button-style%'"), 0);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM app_state WHERE key = 'akon-money:add-button-style:v1'"), 1);
    assert_register_matches_tables(&conn);
}

#[test]
fn the_scan_progress_detail_and_review_layout_are_device_only_and_never_captured() {
    let mut conn = signed_in();
    store::write::app_state::put(&mut conn, "akon-money:scan-progress-detail:v1", "technical", now()).unwrap();
    store::write::app_state::put(&mut conn, "akon-money:scan-review-layout:v1", "tabs", now()).unwrap();
    assert_eq!(outbox_len(&conn), 0);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_entity WHERE payload LIKE '%scan-progress-detail%'"), 0);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_entity WHERE payload LIKE '%scan-review-layout%'"), 0);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM app_state WHERE key IN ('akon-money:scan-progress-detail:v1', 'akon-money:scan-review-layout:v1')"), 2);
    assert_register_matches_tables(&conn);
}

#[test]
fn the_scan_tag_suggestion_switch_still_syncs() {
    let mut conn = signed_in();
    store::write::app_state::put(&mut conn, "akon-money:scan-suggest-tags:v1", "false", now()).unwrap();
    assert_eq!(outbox_len(&conn), 1);
    assert_register_matches_tables(&conn);
}

#[test]
fn a_write_that_fails_midway_leaves_no_domain_register_or_outbox_row() {
    for table in ["sync_outbox", "sync_entity", "sync_account"] {
        let mut conn = signed_in();
        let entities = count(&conn, "SELECT COUNT(*) FROM sync_entity");
        let expenses = count(&conn, "SELECT COUNT(*) FROM expenses");
        let event = if table == "sync_account" { "UPDATE" } else { "INSERT" };
        conn.execute_batch(&format!(
            "CREATE TEMP TRIGGER crash BEFORE {event} ON main.{table} BEGIN SELECT RAISE(ABORT, 'simulated crash'); END;"
        ))
        .unwrap();

        assert!(store::write::expenses::create(&mut conn, &expense(100, &[0]), now()).is_err(), "{table}");

        assert_eq!(count(&conn, "SELECT COUNT(*) FROM expenses"), expenses, "{table}");
        assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_entity"), entities, "{table}");
        assert_eq!(outbox_len(&conn), 0, "{table}");
        assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_dirty"), 0, "{table}");
    }
}

#[test]
fn an_oversized_value_is_refused_and_stores_nothing() {
    let mut conn = signed_in();
    let huge = "x".repeat(sync::constants::MAX_OP_PLAINTEXT_BYTES);
    let refused = store::write::app_state::put(&mut conn, "akon-money:metrics:impulse-cats:v1", &huge, now());
    assert!(
        matches!(refused, Err(StoreError::Sync(SyncError::ValueTooLarge { kind: EntityKind::Setting }))),
        "{refused:?}"
    );
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM app_state"), 0);
    assert_eq!(outbox_len(&conn), 0);
}

fn poison(conn: &Connection, kind: &str, ms: u64, counter: u16) {
    let hlc = sync::hlc::Hlc::new(ms, counter, support::DEVICE_B).unwrap().text();
    conn.execute(
        "UPDATE sync_entity SET hlc = ?1, payload = json_set(payload, '$.hlc', ?1)
         WHERE kind = ?2 AND id = (SELECT uuid FROM tags WHERE id = 0)",
        rusqlite::params![hlc, kind],
    )
    .unwrap();
}

#[test]
fn a_local_edit_is_stamped_above_a_far_ahead_winner() {
    let mut conn = signed_in();
    let far = sync::constants::HLC_MS_LOCAL_LIMIT / 2;
    poison(&conn, "tag", far, 7);
    store::write::tags::update(&mut conn, 0, &tag("Food", None), now()).unwrap();
    let (_, _, _, payload) = outbox(&conn).pop().unwrap();
    let expected = sync::hlc::Hlc::new(far, 8, DEVICE_A).unwrap().text();
    assert!(payload.contains(&expected), "{payload}");
    let last: String = conn.query_row("SELECT hlc_last FROM sync_account", [], |row| row.get(0)).unwrap();
    assert!(sync::hlc::Hlc::parse(&last).unwrap().ms() < far, "the bump never moves the device clock");
}

#[test]
fn a_write_over_a_poisoned_entity_fails_whole_and_a_wrong_device_clock_too() {
    let mut conn = signed_in();
    poison(&conn, "tag", sync::constants::HLC_MS_LOCAL_LIMIT - 1, u16::MAX);
    let refused = store::write::tags::update(&mut conn, 0, &tag("Food", None), now());
    assert!(matches!(refused, Err(StoreError::Sync(SyncError::ClockPoisoned))), "{refused:?}");
    assert_eq!(store::read::tags::get(&conn, 0).unwrap().name, "Daily Food");
    assert_eq!(outbox_len(&conn), 0);

    let year_4200 = "4200-01-01T00:00:00+00:00".parse().unwrap();
    let wrong = store::write::expenses::create(&mut conn, &expense(100, &[]), year_4200);
    assert!(matches!(wrong, Err(StoreError::Sync(SyncError::DeviceClockWrong))), "{wrong:?}");
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM expenses"), 0);
}

#[test]
fn a_write_that_upserts_one_row_twice_captures_it_once() {
    let mut conn = signed_in();
    let zone = zone::DeviceZone::parse(MANILA).unwrap();
    store::write::expenses::create(&mut conn, &expense(100, &[]), now()).unwrap();
    store::write::expenses::create(&mut conn, &expense(200, &[]), now()).unwrap();
    let before = outbox_len(&conn);
    let rates = vec![("PHP".to_string(), rate("0.0177", "2026-07-07"))];
    store::write::currency::rebase_main_currency(&mut conn, "USD", &rates, &zone, later(1)).unwrap();
    let kinds: Vec<String> = ops_of(&conn, before).into_iter().map(|(kind, _)| kind).collect();
    assert_eq!(kinds.iter().filter(|kind| *kind == "rate").count(), 1);
    assert_eq!(kinds.iter().filter(|kind| *kind == "expense").count(), 2);
    assert_register_matches_tables(&conn);
}

#[test]
fn writing_a_setting_again_unchanged_writes_no_op() {
    let mut conn = signed_in();
    store::write::app_state::put(&mut conn, "akon-money:theme-mode:v1", "dark", now()).unwrap();
    store::write::app_state::put(&mut conn, "akon-money:theme-mode:v1", "dark", now()).unwrap();
    assert_eq!(outbox_len(&conn), 1);
}

fn acks_for(conn: &Connection, seqs: &[u64]) -> Vec<store::sync::outbox::Ack> {
    store::sync::outbox::pending(conn, 10)
        .unwrap()
        .into_iter()
        .zip(seqs)
        .map(|(op, seq)| store::sync::outbox::Ack { op_id: op.header.op_id, seq: Some(*seq) })
        .collect()
}

fn own_seq(conn: &Connection) -> i64 {
    count(conn, &format!("SELECT last_device_seq FROM sync_device_seq WHERE device_id = '{DEVICE_A}'"))
}

#[test]
fn acknowledgments_out_of_order_never_lower_this_devices_seq() {
    let mut conn = signed_in();
    store::write::expenses::create(&mut conn, &expense(100, &[]), now()).unwrap();
    store::write::expenses::create(&mut conn, &expense(200, &[]), now()).unwrap();
    let mut acks = acks_for(&conn, &[1, 2]);
    acks.reverse();
    store::sync::outbox::acknowledge(&mut conn, &acks).unwrap();
    assert_eq!(own_seq(&conn), 2);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_own_ops"), 2);
}

#[test]
fn a_late_duplicate_acknowledgment_changes_nothing() {
    let mut conn = signed_in();
    store::write::expenses::create(&mut conn, &expense(100, &[]), now()).unwrap();
    let acks = acks_for(&conn, &[1]);
    store::sync::outbox::acknowledge(&mut conn, &acks).unwrap();
    let before = (outbox_len(&conn), count(&conn, "SELECT COUNT(*) FROM sync_own_ops"), own_seq(&conn));
    store::sync::outbox::acknowledge(&mut conn, &acks).unwrap();
    assert_eq!((outbox_len(&conn), count(&conn, "SELECT COUNT(*) FROM sync_own_ops"), own_seq(&conn)), before);
}

#[test]
fn a_crash_at_any_step_of_a_tagged_write_leaves_nothing_behind() {
    let points = [
        ("expense_tags", "INSERT"),
        ("sync_dirty", "INSERT"),
        ("sync_dirty", "DELETE"),
        ("sync_entity", "INSERT"),
        ("sync_outbox", "INSERT"),
        ("sync_account", "UPDATE"),
    ];
    for (table, event) in points {
        let mut conn = signed_in();
        let before = (
            count(&conn, "SELECT COUNT(*) FROM expenses"),
            count(&conn, "SELECT COUNT(*) FROM expense_tags"),
            count(&conn, "SELECT COUNT(*) FROM sync_entity"),
            store::sync::account::load(&conn).unwrap(),
        );
        conn.execute_batch(&format!(
            "CREATE TEMP TRIGGER crash BEFORE {event} ON main.{table} BEGIN SELECT RAISE(ABORT, 'simulated crash'); END;"
        ))
        .unwrap();
        assert!(store::write::expenses::create(&mut conn, &expense(100, &[0, 1]), now()).is_err(), "{table} {event}");
        let after = (
            count(&conn, "SELECT COUNT(*) FROM expenses"),
            count(&conn, "SELECT COUNT(*) FROM expense_tags"),
            count(&conn, "SELECT COUNT(*) FROM sync_entity"),
            store::sync::account::load(&conn).unwrap(),
        );
        assert_eq!(after, before, "{table} {event}");
        assert_eq!((outbox_len(&conn), count(&conn, "SELECT COUNT(*) FROM sync_dirty")), (0, 0), "{table} {event}");
    }
}
