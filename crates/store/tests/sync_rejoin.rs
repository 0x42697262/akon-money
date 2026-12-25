#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use rusqlite::Connection;
use store::models::NewExpense;
use support::sim::{craft, hlc_text, logical_state, ms, Device, Refusal, Server, SyncFailure};
use support::{count, later, mem, now, DEVICE_A, DEVICE_B, DEVICE_C};
use sync::Uuid;

const PHONE_AGAIN: Uuid = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0000_001a);
const TABLET_AGAIN: Uuid = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0000_001b);
const THIRD_AGAIN: Uuid = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0000_001c);

fn expense(amount_minor: u64, notes: &str) -> NewExpense {
    NewExpense { amount_minor, notes: notes.into(), spent_at: "2026-07-07T12:00:00+08:00".into(), ..Default::default() }
}

fn notes(conn: &Connection) -> Vec<String> {
    let mut statement = conn.prepare("SELECT notes FROM expenses ORDER BY notes").unwrap();
    statement.query_map([], |row| row.get(0)).unwrap().collect::<Result<_, _>>().unwrap()
}

fn first_id(conn: &Connection) -> i64 {
    conn.query_row("SELECT id FROM expenses ORDER BY id LIMIT 1", [], |row| row.get(0)).unwrap()
}

fn three() -> (Server, Device, Device, Device) {
    let mut server = Server::default();
    let mut phone = Device::sign_up(&mut server, mem(), DEVICE_A, now());
    let tablet = Device::join(&server, DEVICE_B, now());
    let third = Device::join(&server, DEVICE_C, now());
    store::write::expenses::create(&mut phone.conn, &expense(100, "shared"), later(1)).unwrap();
    phone.sync(&mut server, later(1)).unwrap();
    (server, phone, tablet, third)
}

#[test]
fn a_revoked_device_keeps_edits_above_the_rebuilt_winner_and_drops_the_ones_below() {
    let (mut server, mut phone, mut tablet, mut third) = three();
    tablet.sync(&mut server, later(2)).unwrap();
    third.sync(&mut server, later(2)).unwrap();
    store::write::expenses::create(&mut tablet.conn, &expense(200, "offline create"), later(10)).unwrap();
    let id = first_id(&tablet.conn);
    store::write::expenses::update(&mut tablet.conn, id, &expense(100, "older tablet edit"), later(11)).unwrap();
    let on_third = first_id(&third.conn);
    store::write::expenses::update(&mut third.conn, on_third, &expense(100, "newer third edit"), later(20)).unwrap();
    third.sync(&mut server, later(20)).unwrap();
    phone.rotate(&mut server, &[DEVICE_A, DEVICE_B, DEVICE_C], later(30)).unwrap();

    let refused = tablet.push(&mut server, later(31)).unwrap_err();
    assert!(matches!(refused, SyncFailure::Server(Refusal::DeviceRevoked) | SyncFailure::Store(_)), "{refused:?}");
    let report = tablet.rejoin(&server, TABLET_AGAIN, later(32)).unwrap();
    assert_eq!((report.kept, report.replaced), (1, 1));
    tablet.sync(&mut server, later(33)).unwrap();
    phone.sync(&mut server, later(34)).unwrap();
    third.rejoin(&server, THIRD_AGAIN, later(35)).unwrap();
    third.sync(&mut server, later(36)).unwrap();
    assert_eq!(notes(&phone.conn), vec!["newer third edit".to_string(), "offline create".to_string()]);
    assert_eq!(logical_state(&phone.conn), logical_state(&tablet.conn));
    assert_eq!(logical_state(&phone.conn), logical_state(&third.conn));
}

#[test]
fn two_offline_devices_during_a_rotation_end_with_the_newer_edit_in_either_order() {
    for tablet_first in [true, false] {
        let (mut server, mut phone, mut tablet, mut third) = three();
        tablet.sync(&mut server, later(2)).unwrap();
        third.sync(&mut server, later(2)).unwrap();
        let on_tablet = first_id(&tablet.conn);
        let on_third = first_id(&third.conn);
        store::write::expenses::update(&mut tablet.conn, on_tablet, &expense(100, "x1 tablet"), later(10)).unwrap();
        store::write::expenses::update(&mut third.conn, on_third, &expense(100, "x2 third"), later(20)).unwrap();
        phone.rotate(&mut server, &[DEVICE_A, DEVICE_B, DEVICE_C], later(30)).unwrap();
        let order: [(&mut Device, Uuid); 2] = if tablet_first {
            [(&mut tablet, TABLET_AGAIN), (&mut third, THIRD_AGAIN)]
        } else {
            [(&mut third, THIRD_AGAIN), (&mut tablet, TABLET_AGAIN)]
        };
        for (device, id) in order {
            device.rejoin(&server, id, later(40)).unwrap();
            device.sync(&mut server, later(41)).unwrap();
        }
        tablet.sync(&mut server, later(42)).unwrap();
        third.sync(&mut server, later(42)).unwrap();
        phone.sync(&mut server, later(43)).unwrap();
        assert_eq!(notes(&phone.conn), vec!["x2 third".to_string()], "tablet first: {tablet_first}");
        assert_eq!(logical_state(&phone.conn), logical_state(&tablet.conn));
        assert_eq!(logical_state(&phone.conn), logical_state(&third.conn));
    }
}

fn register_hlc(conn: &Connection, entity: &str) -> String {
    conn.query_row("SELECT hlc FROM sync_entity WHERE id = ?1", [entity], |row| row.get(0)).unwrap()
}

#[test]
fn a_re_pushed_state_keeps_its_ms_and_counter_with_the_new_id_and_raises_the_clock() {
    let (mut server, mut phone, mut tablet, _) = three();
    tablet.sync(&mut server, later(2)).unwrap();
    let on_tablet = first_id(&tablet.conn);
    store::write::expenses::update(&mut tablet.conn, on_tablet, &expense(100, "offline"), later(10)).unwrap();
    let entity: String =
        tablet.conn.query_row("SELECT uuid FROM expenses WHERE id = ?1", [on_tablet], |row| row.get(0)).unwrap();
    let original = sync::hlc::Hlc::parse(&register_hlc(&tablet.conn, &entity)).unwrap();
    phone.rotate(&mut server, &[DEVICE_A, DEVICE_B], later(30)).unwrap();
    tablet.rejoin(&server, TABLET_AGAIN, later(31)).unwrap();
    let pushed = sync::hlc::Hlc::parse(&register_hlc(&tablet.conn, &entity)).unwrap();
    assert_eq!((pushed.ms(), pushed.counter(), pushed.device()), (original.ms(), original.counter(), TABLET_AGAIN));
    let account = store::sync::account::load(&tablet.conn).unwrap().unwrap();
    assert_eq!(account.device_id, TABLET_AGAIN);
    assert!(account.hlc_last >= pushed.with_device(TABLET_AGAIN));
    assert_eq!(count(&tablet.conn, &format!("SELECT COUNT(*) FROM sync_former_ids WHERE device_id = '{DEVICE_B}'")), 1);
    assert_eq!(count(&tablet.conn, "SELECT COUNT(*) FROM sync_outbox"), 1);
    assert_eq!(count(&tablet.conn, "SELECT COUNT(*) FROM sync_rejoin_stage"), 0);
    assert_eq!(count(&tablet.conn, "SELECT COUNT(*) FROM sync_pending_identity"), 0);
}

#[test]
fn a_rotation_clamps_far_future_states_and_a_later_restore_still_wins() {
    let (mut server, mut phone, mut tablet, _) = three();
    let thief = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0000_00ff);
    let entity: String = phone.conn.query_row("SELECT uuid FROM expenses", [], |row| row.get(0)).unwrap();
    let far = ms(later(1)) + 10 * sync::constants::MAX_CLOCK_DRIFT_MS;
    let tombstone = serde_json::json!({"kind": "expense", "id": entity, "hlc": hlc_text(far, 0, thief), "deleted": true, "state": null});
    craft(&mut server, thief, 1, &tombstone.to_string());
    phone.sync(&mut server, later(2)).unwrap();
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM expenses"), 0);
    let near = count(
        &phone.conn,
        &format!("SELECT COUNT(*) FROM sync_entity WHERE hlc < '{}'", hlc_text(ms(later(2)), 0, Uuid::nil())),
    );

    phone.rotate(&mut server, &[DEVICE_A, DEVICE_B], later(3)).unwrap();

    let clamped = sync::hlc::Hlc::parse(&register_hlc(&phone.conn, &entity)).unwrap();
    assert!(clamped.ms() <= ms(later(3)) && clamped.device() == DEVICE_A, "{clamped:?}");
    assert_eq!(
        count(
            &phone.conn,
            &format!("SELECT COUNT(*) FROM sync_entity WHERE hlc < '{}'", hlc_text(ms(later(2)), 0, Uuid::nil()))
        ),
        near
    );
    let (_, snapshot) = server.snapshot.clone().unwrap();
    let carried =
        snapshot.entities.iter().find(|entity_row| entity_row.payload["id"] == serde_json::json!(entity)).unwrap();
    assert_eq!(carried.payload["hlc"], serde_json::json!(clamped.text()));
    store::write::expenses::create(&mut phone.conn, &expense(300, "after"), later(4)).unwrap();
    phone.sync(&mut server, later(4)).unwrap();
    tablet.rejoin(&server, TABLET_AGAIN, later(5)).unwrap();
    tablet.sync(&mut server, later(6)).unwrap();
    assert_eq!(logical_state(&phone.conn), logical_state(&tablet.conn));
}

#[test]
fn after_a_server_reset_devices_holding_the_same_lost_state_converge_on_one_winner() {
    let (mut server, mut phone, mut tablet, mut third) = three();
    tablet.sync(&mut server, later(2)).unwrap();
    third.sync(&mut server, later(2)).unwrap();
    let backup = server.clone();
    let on_tablet = first_id(&tablet.conn);
    store::write::expenses::update(&mut tablet.conn, on_tablet, &expense(100, "lost edit"), later(10)).unwrap();
    tablet.sync(&mut server, later(10)).unwrap();
    phone.sync(&mut server, later(11)).unwrap();
    third.sync(&mut server, later(11)).unwrap();
    server = backup;
    phone.rotate(&mut server, &[DEVICE_A, DEVICE_B, DEVICE_C], later(20)).unwrap();
    let before = server.head();
    tablet.rejoin(&server, TABLET_AGAIN, later(21)).unwrap();
    third.rejoin(&server, THIRD_AGAIN, later(21)).unwrap();
    for device in [&mut tablet, &mut third, &mut phone] {
        device.sync(&mut server, later(22)).unwrap();
    }
    assert!(server.head() - before <= 2, "at most one op per device for the lost entity");
    for device in [&mut tablet, &mut third, &mut phone] {
        device.sync(&mut server, later(23)).unwrap();
    }
    assert_eq!(notes(&tablet.conn), vec!["lost edit".to_string()]);
    assert_eq!(logical_state(&phone.conn), logical_state(&tablet.conn));
    assert_eq!(logical_state(&phone.conn), logical_state(&third.conn));
    let _ = PHONE_AGAIN;
}

#[test]
fn former_ids_still_count_as_own_for_the_rebase() {
    let (mut server, mut phone, mut tablet, _) = three();
    tablet.sync(&mut server, later(2)).unwrap();
    store::write::expenses::create(&mut tablet.conn, &expense(50_000, "tablet"), later(3)).unwrap();
    tablet.sync(&mut server, later(3)).unwrap();
    phone.rotate(&mut server, &[DEVICE_A, DEVICE_B], later(4)).unwrap();
    tablet.rejoin(&server, TABLET_AGAIN, later(5)).unwrap();
    let writer = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0000_00ee);
    let key = "akon-money:main-currency:v1";
    let setting = serde_json::json!({"kind": "setting", "id": sync::ids::setting_id(key).to_string(),
        "hlc": hlc_text(ms(later(6)), 0, writer), "deleted": false,
        "state": {"key": key, "version": 1, "value": "USD", "updated_at": "2026-11-14T03:04:11+00:00"}});
    let rate = serde_json::json!({"kind": "rate", "id": sync::ids::rate_id("PHP", "USD", "2026-07-07").to_string(),
        "hlc": hlc_text(ms(later(6)), 1, writer), "deleted": false,
        "state": {"from_code": "PHP", "to_code": "USD", "rate_date": "2026-07-07", "rate": "0.0177", "source": "manual",
                  "fetched_at": "2026-11-14T03:04:11+00:00"}});
    let mut crafted = server.clone();
    crafted.key_epoch = 1;
    craft(&mut crafted, writer, 1, &setting.to_string());
    craft(&mut crafted, writer, 1, &rate.to_string());
    let tail: Vec<_> = crafted.log.iter().rev().take(2).rev().cloned().collect();
    let mut epoch_tail = Vec::new();
    for op in tail {
        let (mut header, body) = <sync::envelope::PlaintextTestSealer as sync::envelope::Sealer>::open(
            &sync::envelope::PlaintextTestSealer,
            &op.envelope,
        )
        .unwrap();
        header.key_epoch = server.epoch();
        let envelope = <sync::envelope::PlaintextTestSealer as sync::envelope::Sealer>::seal(
            &sync::envelope::PlaintextTestSealer,
            &header,
            &body,
        )
        .unwrap();
        epoch_tail.push(support::sim::Stored { envelope, ..op });
    }
    for op in epoch_tail {
        let seq = server.head() + 1;
        server.last_device_seq.insert(op.device, op.device_seq);
        server.log.push(support::sim::Stored { seq, ..op });
    }
    tablet.sync(&mut server, later(7)).unwrap();
    assert_eq!(
        count(&tablet.conn, "SELECT COUNT(*) FROM expenses WHERE main_currency_code <> 'USD' AND notes = 'tablet'"),
        0
    );
    assert_eq!(
        count(&tablet.conn, "SELECT COUNT(*) FROM expenses WHERE main_currency_code <> 'USD'"),
        1,
        "the phone's own stays pending"
    );
}

#[test]
fn a_new_device_joins_an_account_after_a_rotation() {
    let (mut server, mut phone, _, _) = three();
    phone.rotate(&mut server, &[DEVICE_A, DEVICE_B, DEVICE_C], later(2)).unwrap();
    let fresh = Device::join(&server, PHONE_AGAIN, later(3));
    assert_eq!(store::sync::account::load(&fresh.conn).unwrap().unwrap().key_epoch, 2);
    assert_eq!(logical_state(&fresh.conn), logical_state(&phone.conn));
}

fn beyond_drift(conn: &Connection, at: chrono::DateTime<chrono::Utc>) -> i64 {
    let limit = hlc_text(ms(at) + sync::constants::MAX_CLOCK_DRIFT_MS, u16::MAX, Uuid::max());
    count(conn, &format!("SELECT COUNT(*) FROM sync_entity WHERE hlc > '{limit}'"))
}

#[test]
fn the_rotation_clamp_uses_tick_now_even_when_this_devices_own_clock_ran_ahead() {
    let mut phone = Device::sign_up(&mut Server::default(), mem(), DEVICE_A, now());
    let ten_years = now() + chrono::Duration::days(3_650);
    store::write::expenses::create(&mut phone.conn, &expense(100, "clock was wrong"), ten_years).unwrap();
    assert_eq!(beyond_drift(&phone.conn, now()), 1);
    assert_eq!(store::sync::rotation::clamp(&mut phone.conn, later(1)).unwrap(), 1);
    assert_eq!(beyond_drift(&phone.conn, later(1)), 0);
    let clamped: String =
        phone.conn.query_row("SELECT hlc FROM sync_entity WHERE kind = 'expense'", [], |row| row.get(0)).unwrap();
    assert_eq!(clamped, hlc_text(ms(later(1)), 0, DEVICE_A));
}

#[test]
fn the_rotation_clamp_works_when_the_device_clock_is_at_the_local_limit() {
    let mut phone = Device::sign_up(&mut Server::default(), mem(), DEVICE_A, now());
    let far = sync::hlc::Hlc::new(sync::constants::HLC_MS_LOCAL_LIMIT - 1, u16::MAX, DEVICE_A).unwrap().text();
    phone.conn.execute("UPDATE sync_entity SET hlc = ?1, payload = json_set(payload, '$.hlc', ?1) WHERE kind = 'tag' AND id = (SELECT uuid FROM tags WHERE id = 0)", [&far]).unwrap();
    phone.conn.execute("UPDATE sync_account SET hlc_last = ?1", [&far]).unwrap();
    assert_eq!(store::sync::rotation::clamp(&mut phone.conn, later(1)).unwrap(), 1);
    assert_eq!(beyond_drift(&phone.conn, later(1)), 0);
}

#[test]
fn a_re_push_the_local_limit_refuses_fails_the_re_join_whole_and_keeps_everything() {
    let (mut server, mut phone, mut tablet, _) = three();
    tablet.sync(&mut server, later(2)).unwrap();
    let entity: String = tablet.conn.query_row("SELECT uuid FROM expenses", [], |row| row.get(0)).unwrap();
    let edge =
        |device: Uuid| sync::hlc::Hlc::new(sync::constants::HLC_MS_LOCAL_LIMIT - 1, u16::MAX, device).unwrap().text();
    tablet
        .conn
        .execute(
            "UPDATE sync_entity SET hlc = ?1, payload = json_set(payload, '$.hlc', ?1) WHERE id = ?2",
            rusqlite::params![edge(DEVICE_B), entity],
        )
        .unwrap();
    phone
        .conn
        .execute(
            "UPDATE sync_entity SET hlc = ?1, payload = json_set(payload, '$.hlc', ?1) WHERE id = ?2",
            rusqlite::params![edge(DEVICE_A), entity],
        )
        .unwrap();
    phone.compact(&mut server).unwrap();
    let before = (logical_state(&tablet.conn), support::sim::register_rows(&tablet.conn));
    let refused = tablet.rejoin(&server, TABLET_AGAIN, later(3)).unwrap_err();
    assert!(
        matches!(refused, SyncFailure::Store(store::error::StoreError::Sync(sync::error::SyncError::ClockPoisoned))),
        "{refused:?}"
    );
    assert_eq!((logical_state(&tablet.conn), support::sim::register_rows(&tablet.conn)), before);
    assert_eq!(count(&tablet.conn, "SELECT COUNT(*) FROM sync_pending_identity"), 1, "the re-join can run again");
    assert_eq!(store::sync::account::load(&tablet.conn).unwrap().unwrap().device_id, DEVICE_B);
}

struct NewerRules;

impl sync::validate::ValueRules for NewerRules {
    fn currency_known(&self, code: &str) -> bool {
        code == "XAU" || store::sync::rules::StoreRules.currency_known(code)
    }
    fn rate_source_known(&self, source: &str) -> bool {
        store::sync::rules::StoreRules.rate_source_known(source)
    }
    fn exponent_known(&self, exponent: i64) -> bool {
        store::sync::rules::StoreRules.exponent_known(exponent)
    }
    fn iso_date(&self, text: &str) -> bool {
        store::sync::rules::StoreRules.iso_date(text)
    }
    fn setting_value_valid(&self, key: &str, value: &str) -> bool {
        store::sync::rules::StoreRules.setting_value_valid(key, value)
    }
}

#[test]
fn a_held_entry_a_rotation_dropped_comes_back_when_a_newer_device_re_joins() {
    let (mut server, mut phone, mut tablet, _) = three();
    let writer = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0000_00ee);
    let id = sync::ids::rate_id("XAU", "PHP", "2026-07-07").to_string();
    let rate = serde_json::json!({"kind": "rate", "id": id, "hlc": hlc_text(ms(later(2)), 0, writer), "deleted": false,
        "state": {"from_code": "XAU", "to_code": "PHP", "rate_date": "2026-07-07", "rate": "3000", "source": "manual",
                  "fetched_at": "2026-11-14T03:04:07+00:00"}});
    craft(&mut server, writer, 1, &rate.to_string());
    phone.sync(&mut server, later(3)).unwrap();
    tablet.sync(&mut server, later(3)).unwrap();
    let zone = support::sim::zone();
    let context = store::sync::apply::PullContext { zone: &zone, revoked: Vec::new(), at_head: true };
    store::sync::apply::replay_held_with(&mut tablet.conn, 1, 2, &NewerRules, &context, later(4)).unwrap();
    assert_eq!(count(&tablet.conn, "SELECT COUNT(*) FROM exchange_rates WHERE from_code = 'XAU'"), 1);
    phone.rotate(&mut server, &[DEVICE_A, DEVICE_B, DEVICE_C], later(5)).unwrap();
    assert!(server.snapshot.as_ref().unwrap().1.held.is_empty(), "the rotation dropped the invalid entry");

    tablet.rejoin(&server, TABLET_AGAIN, later(6)).unwrap();
    tablet.sync(&mut server, later(7)).unwrap();
    assert!(server.log.iter().any(|op| op.device == TABLET_AGAIN), "the newer device re-pushed it");
    phone.sync(&mut server, later(8)).unwrap();
    let again =
        format!("SELECT COUNT(*) FROM sync_rejected WHERE code = 'InvalidCurrency' AND device_id = '{TABLET_AGAIN}'");
    assert_eq!(count(&phone.conn, &again), 1, "the old device holds it again");
    assert_eq!(count(&tablet.conn, "SELECT COUNT(*) FROM exchange_rates WHERE from_code = 'XAU'"), 1);
}

#[test]
fn a_restore_on_a_revoked_device_is_captured_and_pushed_after_its_re_join() {
    let (mut server, mut phone, mut tablet, _) = three();
    tablet.sync(&mut server, later(2)).unwrap();
    let dir = support::scratch_dir("revoked-restore");
    let backup = dir.join("backup.db");
    store::read::backup::snapshot_to_file(&tablet.conn, backup.to_str().unwrap()).unwrap();
    let on_tablet = first_id(&tablet.conn);
    store::write::expenses::update(&mut tablet.conn, on_tablet, &expense(100, "before restore"), later(3)).unwrap();
    tablet.sync(&mut server, later(3)).unwrap();
    phone.rotate(&mut server, &[DEVICE_A, DEVICE_B, DEVICE_C], later(4)).unwrap();
    store::write::backup::restore_from_file(&mut tablet.conn, backup.to_str().unwrap(), later(5)).unwrap();
    assert!(count(&tablet.conn, "SELECT COUNT(*) FROM sync_outbox") > 0, "the restore was captured");
    assert!(matches!(tablet.push(&mut server, later(6)), Err(SyncFailure::Server(Refusal::DeviceRevoked))));
    tablet.rejoin(&server, TABLET_AGAIN, later(7)).unwrap();
    tablet.sync(&mut server, later(8)).unwrap();
    phone.sync(&mut server, later(9)).unwrap();
    assert_eq!(notes(&phone.conn), vec!["shared".to_string()]);
    assert_eq!(logical_state(&phone.conn), logical_state(&tablet.conn));
    std::fs::remove_dir_all(&dir).unwrap();
}

#[test]
fn a_server_reset_gives_this_device_a_new_id_and_restarts_its_seqs() {
    let (mut server, mut phone, _, _) = three();
    store::write::expenses::create(&mut phone.conn, &expense(5, "unpushed"), later(2)).unwrap();
    store::sync::rotation::reset(&mut phone.conn, PHONE_AGAIN).unwrap();
    let account = store::sync::account::load(&phone.conn).unwrap().unwrap();
    assert_eq!((account.device_id, account.next_device_seq), (PHONE_AGAIN, 1));
    assert_eq!(account.hlc_last.device(), PHONE_AGAIN);
    assert_eq!(
        count(&phone.conn, "SELECT COUNT(*) FROM sync_outbox")
            + count(&phone.conn, "SELECT COUNT(*) FROM sync_own_ops"),
        0
    );
    assert_eq!(count(&phone.conn, &format!("SELECT COUNT(*) FROM sync_former_ids WHERE device_id = '{DEVICE_A}'")), 1);
    assert_eq!(
        notes(&phone.conn),
        vec!["shared".to_string(), "unpushed".to_string()],
        "the register keeps every state"
    );
    let _ = &mut server;
}

#[test]
fn an_unpushed_edit_a_compaction_carried_is_still_pushed_after_a_re_join() {
    let (mut server, mut phone, mut tablet, _) = three();
    tablet.sync(&mut server, later(2)).unwrap();
    let tag = store::models::NewTag {
        id: None,
        name: "Renamed".into(),
        color: "#000000".into(),
        category: "Food".into(),
        is_transfer: false,
    };
    store::write::tags::update(&mut phone.conn, 0, &tag, later(3)).unwrap();
    phone.pull(&server, support::sim::PAGE, later(3)).unwrap();
    phone.compact(&mut server).unwrap();
    phone.rejoin(&server, PHONE_AGAIN, later(4)).unwrap();
    phone.sync(&mut server, later(5)).unwrap();
    tablet.sync(&mut server, later(6)).unwrap();
    assert_eq!(count(&tablet.conn, "SELECT COUNT(*) FROM tags WHERE name = 'Renamed'"), 1);
    assert_eq!(logical_state(&phone.conn), logical_state(&tablet.conn));
}

#[test]
fn a_device_whose_clock_fell_behind_re_pushes_its_recent_edit_with_its_original_stamp() {
    let (mut server, mut phone, mut tablet, mut third) = three();
    tablet.sync(&mut server, later(2)).unwrap();
    third.sync(&mut server, later(2)).unwrap();
    let on_third = first_id(&third.conn);
    store::write::expenses::update(&mut third.conn, on_third, &expense(100, "older third edit"), later(60)).unwrap();
    let on_tablet = first_id(&tablet.conn);
    store::write::expenses::update(&mut tablet.conn, on_tablet, &expense(100, "newer tablet edit"), later(180))
        .unwrap();
    phone.rotate(&mut server, &[DEVICE_A, DEVICE_B, DEVICE_C], later(200)).unwrap();
    let behind = later(230) - chrono::Duration::seconds(400);
    tablet.rejoin(&server, TABLET_AGAIN, behind).unwrap();
    tablet.sync(&mut server, behind).unwrap();
    third.rejoin(&server, THIRD_AGAIN, later(235)).unwrap();
    third.sync(&mut server, later(236)).unwrap();
    tablet.sync(&mut server, behind).unwrap();
    phone.sync(&mut server, later(240)).unwrap();
    assert_eq!(notes(&phone.conn), vec!["newer tablet edit".to_string()]);
    assert_eq!(logical_state(&phone.conn), logical_state(&tablet.conn));
}

#[test]
fn a_device_whose_clock_ran_ahead_keeps_a_clamped_foreign_state_clamped_at_its_re_join() {
    let (mut server, mut phone, mut tablet, _) = three();
    tablet.sync(&mut server, later(2)).unwrap();
    let a_day_ahead = now() + chrono::Duration::days(1);
    store::write::app_state::put(&mut tablet.conn, "akon-money:theme-mode:v1", "dark", a_day_ahead).unwrap();
    let entity: String = tablet.conn.query_row("SELECT uuid FROM expenses", [], |row| row.get(0)).unwrap();
    let thief = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0000_00ff);
    let fifty_minutes = ms(later(3)) + 50 * 60 * 1_000;
    let tombstone = serde_json::json!({"kind": "expense", "id": entity, "hlc": hlc_text(fifty_minutes, 0, thief), "deleted": true, "state": null});
    craft(&mut server, thief, 1, &tombstone.to_string());
    tablet.pull(&server, support::sim::PAGE, later(4)).unwrap();
    phone.rotate(&mut server, &[DEVICE_A, DEVICE_B, DEVICE_C], later(5)).unwrap();

    let report = tablet.rejoin(&server, TABLET_AGAIN, later(6)).unwrap();

    assert_eq!(report.clamped, 1, "{report:?}");
    let stamp = sync::hlc::Hlc::parse(&register_hlc(&tablet.conn, &entity)).unwrap();
    assert!(stamp.ms() <= ms(later(6)) + sync::constants::MAX_CLOCK_DRIFT_MS, "{stamp:?}");
}

#[test]
fn a_far_future_edit_the_rotating_device_clamped_loses_to_a_later_normal_edit() {
    let (mut server, mut phone, mut tablet, _) = three();
    tablet.sync(&mut server, later(2)).unwrap();
    let on_tablet = first_id(&tablet.conn);
    let an_hour_ahead = later(3) + chrono::Duration::hours(1);
    store::write::expenses::update(&mut tablet.conn, on_tablet, &expense(100, "far-future edit"), an_hour_ahead)
        .unwrap();
    let entity: String =
        tablet.conn.query_row("SELECT uuid FROM expenses WHERE id = ?1", [on_tablet], |row| row.get(0)).unwrap();
    let far_future = register_hlc(&tablet.conn, &entity);
    tablet.sync(&mut server, later(4)).unwrap();
    tablet.rotate(&mut server, &[DEVICE_A, DEVICE_B, DEVICE_C], later(5)).unwrap();
    phone.rejoin(&server, PHONE_AGAIN, later(6)).unwrap();
    let on_phone = first_id(&phone.conn);
    store::write::expenses::update(&mut phone.conn, on_phone, &expense(100, "normal edit after the clamp"), later(7))
        .unwrap();
    phone.sync(&mut server, later(8)).unwrap();
    tablet.sync(&mut server, later(9)).unwrap();
    assert_eq!(notes(&tablet.conn), vec!["normal edit after the clamp".to_string()]);
    assert!(
        register_hlc(&tablet.conn, &entity) < far_future,
        "the later edit wins under a lower HLC: the clamp lowered the far-future edit on purpose"
    );
    assert_eq!(logical_state(&phone.conn), logical_state(&tablet.conn));
}
