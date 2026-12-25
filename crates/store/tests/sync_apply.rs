#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use rusqlite::Connection;
use serde_json::json;
use store::error::StoreError;
use store::models::{NewExpense, NewTag, RateInput, RateSource};
use store::sync::apply::{replay_held_with, PullContext};
use support::sim::{craft, hlc_text, logical_state, ms, register_rows, zone, Device, Server, SyncFailure, PAGE};
use support::{count, later, mem, now, ACCOUNT, DEVICE_A, DEVICE_B, DEVICE_C};
use sync::error::{SyncError, TamperCheck};
use sync::Uuid;

fn expense(amount_minor: u64, tags: &[i64]) -> NewExpense {
    NewExpense {
        amount_minor,
        spent_at: "2026-07-07T12:00:00+08:00".into(),
        tag_ids: tags.to_vec(),
        ..Default::default()
    }
}

fn tag(name: &str, id: Option<i64>) -> NewTag {
    NewTag { id, name: name.into(), color: "#112233".into(), category: "Custom".into(), is_transfer: false }
}

fn pair() -> (Server, Device, Device) {
    let mut server = Server::default();
    let phone = Device::sign_up(&mut server, mem(), DEVICE_A, now());
    let tablet = Device::join(&server, DEVICE_B, now());
    (server, phone, tablet)
}

fn converged(devices: &[&Device]) {
    let first = logical_state(&devices[0].conn);
    for device in &devices[1..] {
        assert_eq!(logical_state(&device.conn), first, "devices differ");
    }
}

fn settle(server: &mut Server, devices: &mut [&mut Device], at: chrono::DateTime<chrono::Utc>) {
    for _ in 0..3 {
        for device in devices.iter_mut() {
            device.sync(server, at).unwrap();
        }
    }
}

fn uuid_of_tag(conn: &Connection, number: i64) -> String {
    conn.query_row("SELECT uuid FROM tags WHERE id = ?1", [number], |row| row.get(0)).unwrap()
}

fn tag_names(conn: &Connection) -> Vec<(i64, String)> {
    let mut statement = conn.prepare("SELECT id, name FROM tags ORDER BY id").unwrap();
    statement.query_map([], |row| Ok((row.get(0)?, row.get(1)?))).unwrap().collect::<Result<_, _>>().unwrap()
}

fn links(conn: &Connection) -> Vec<(i64, String)> {
    let mut statement = conn
        .prepare("SELECT e.amount_minor, t.name FROM expense_tags l JOIN expenses e ON e.id = l.expense_id JOIN tags t ON t.id = l.tag_id ORDER BY 1, 2")
        .unwrap();
    statement.query_map([], |row| Ok((row.get(0)?, row.get(1)?))).unwrap().collect::<Result<_, _>>().unwrap()
}

#[test]
fn a_join_copies_the_account_and_an_edit_reaches_the_other_device() {
    let (mut server, mut phone, mut tablet) = pair();
    converged(&[&phone, &tablet]);
    store::write::expenses::create(&mut phone.conn, &expense(24_500, &[0, 4]), later(1)).unwrap();
    phone.sync(&mut server, later(1)).unwrap();
    tablet.sync(&mut server, later(2)).unwrap();
    assert_eq!(links(&tablet.conn), vec![(24_500, "Cats".into()), (24_500, "Daily Food".into())]);
    converged(&[&phone, &tablet]);
    assert_eq!(phone.outbox_len(), 0);
}

#[test]
fn the_later_edit_wins_on_both_devices_and_a_later_upsert_brings_a_deleted_expense_back() {
    let (mut server, mut phone, mut tablet) = pair();
    let record = store::write::expenses::create(&mut phone.conn, &expense(100, &[]), later(1)).unwrap();
    settle(&mut server, &mut [&mut phone, &mut tablet], later(2));
    let on_tablet: i64 = tablet.conn.query_row("SELECT id FROM expenses", [], |row| row.get(0)).unwrap();

    store::write::expenses::update(&mut phone.conn, record.id, &expense(200, &[]), later(10)).unwrap();
    store::write::expenses::update(&mut tablet.conn, on_tablet, &expense(300, &[]), later(20)).unwrap();
    settle(&mut server, &mut [&mut phone, &mut tablet], later(30));
    converged(&[&phone, &tablet]);
    assert_eq!(count(&phone.conn, "SELECT amount_minor FROM expenses"), 300);

    store::write::expenses::delete(&mut phone.conn, record.id, later(40)).unwrap();
    store::write::expenses::update(&mut tablet.conn, on_tablet, &expense(400, &[]), later(50)).unwrap();
    settle(&mut server, &mut [&mut phone, &mut tablet], later(60));
    converged(&[&phone, &tablet]);
    assert_eq!(count(&phone.conn, "SELECT amount_minor FROM expenses"), 400);
}

#[test]
fn a_deleted_tag_drops_its_links_and_a_later_upsert_brings_them_back() {
    let (mut server, mut phone, mut tablet) = pair();
    store::write::expenses::create(&mut phone.conn, &expense(100, &[4]), later(1)).unwrap();
    settle(&mut server, &mut [&mut phone, &mut tablet], later(2));
    store::write::tags::delete(&mut phone.conn, 4, later(10)).unwrap();
    phone.sync(&mut server, later(10)).unwrap();
    store::write::tags::update(&mut tablet.conn, 4, &tag("Cats", None), later(20)).unwrap();
    assert_eq!(links(&tablet.conn), vec![(100, "Cats".into())]);
    settle(&mut server, &mut [&mut phone, &mut tablet], later(30));
    converged(&[&phone, &tablet]);
    assert_eq!(links(&phone.conn), vec![(100, "Cats".into())]);
}

#[test]
fn the_same_name_on_two_devices_becomes_one_tag_with_merged_links() {
    let (mut server, mut phone, mut tablet) = pair();
    let mine = store::write::tags::create(&mut phone.conn, &tag("Coffee", None), later(1)).unwrap();
    store::write::expenses::create(&mut phone.conn, &expense(100, &[mine.id]), later(1)).unwrap();
    let theirs = store::write::tags::create(&mut tablet.conn, &tag("Coffee", None), later(2)).unwrap();
    store::write::expenses::create(&mut tablet.conn, &expense(200, &[theirs.id, 0]), later(2)).unwrap();
    settle(&mut server, &mut [&mut phone, &mut tablet], later(3));
    converged(&[&phone, &tablet]);
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM tags WHERE name = 'Coffee'"), 1);
    assert_eq!(links(&phone.conn), vec![(100, "Coffee".into()), (200, "Coffee".into()), (200, "Daily Food".into())]);
    let renamed = store::write::tags::update(&mut phone.conn, 0, &tag("Coffee", None), later(4));
    assert_eq!(renamed.unwrap_err().code(), store::error::ErrorCode::TagNameTaken);
}

#[test]
fn deleting_or_renaming_the_canonical_tag_takes_its_aliases_along() {
    let (mut server, mut phone, mut tablet) = pair();
    let mine = store::write::tags::create(&mut phone.conn, &tag("Coffee", None), later(1)).unwrap();
    store::write::tags::create(&mut tablet.conn, &tag("Coffee", None), later(2)).unwrap();
    settle(&mut server, &mut [&mut phone, &mut tablet], later(3));
    let canonical = tag_names(&phone.conn).into_iter().find(|(_, name)| name == "Coffee").unwrap().0;
    store::write::tags::update(&mut phone.conn, canonical, &tag("Tea", None), later(4)).unwrap();
    settle(&mut server, &mut [&mut phone, &mut tablet], later(5));
    converged(&[&phone, &tablet]);
    assert_eq!(count(&tablet.conn, "SELECT COUNT(*) FROM tags WHERE name = 'Coffee'"), 0);
    assert_eq!(count(&tablet.conn, "SELECT COUNT(*) FROM tags WHERE name = 'Tea'"), 1);
    let tea = tag_names(&phone.conn).into_iter().find(|(_, name)| name == "Tea").unwrap().0;
    store::write::tags::delete(&mut phone.conn, tea, later(6)).unwrap();
    settle(&mut server, &mut [&mut phone, &mut tablet], later(7));
    converged(&[&phone, &tablet]);
    assert_eq!(count(&tablet.conn, "SELECT COUNT(*) FROM tags WHERE name IN ('Tea', 'Coffee')"), 0);
    let _ = mine;
}

#[test]
fn when_the_canonical_tag_is_deleted_elsewhere_the_alias_takes_over() {
    let (mut server, mut phone, mut tablet) = pair();
    store::write::tags::create(&mut phone.conn, &tag("Coffee", None), later(1)).unwrap();
    phone.sync(&mut server, later(1)).unwrap();
    let theirs = store::write::tags::create(&mut tablet.conn, &tag("Coffee", Some(300)), later(2)).unwrap();
    store::write::expenses::create(&mut tablet.conn, &expense(200, &[theirs.id]), later(2)).unwrap();
    let canonical = tag_names(&phone.conn).into_iter().find(|(_, name)| name == "Coffee").unwrap().0;
    store::write::tags::delete(&mut phone.conn, canonical, later(3)).unwrap();
    settle(&mut server, &mut [&mut phone, &mut tablet], later(4));
    converged(&[&phone, &tablet]);
    assert!(tag_names(&phone.conn).contains(&(300, "Coffee".into())));
    assert_eq!(links(&phone.conn), vec![(200, "Coffee".into())]);
}

#[test]
fn a_number_collision_is_renumbered_by_an_op_and_then_stays_put() {
    let (mut server, mut phone, mut tablet) = pair();
    store::write::tags::create(&mut phone.conn, &tag("Fuel", Some(200)), later(1)).unwrap();
    store::write::tags::create(&mut tablet.conn, &tag("Kayak", Some(200)), later(2)).unwrap();
    store::write::expenses::create(&mut tablet.conn, &expense(500, &[200]), later(2)).unwrap();
    phone.sync(&mut server, later(3)).unwrap();
    tablet.push(&mut server, later(3)).unwrap();
    phone.sync(&mut server, later(4)).unwrap();
    assert_eq!(tag_names(&phone.conn).iter().filter(|(_, name)| name == "Kayak" || name == "Fuel").count(), 2);
    assert!(tag_names(&phone.conn).contains(&(200, "Fuel".into())));
    let provisional = tag_names(&phone.conn).into_iter().find(|(_, name)| name == "Kayak").unwrap().0;
    assert!(provisional > 200);
    let renumber_ops = count(&phone.conn, "SELECT COUNT(*) FROM sync_own_ops")
        + count(&phone.conn, "SELECT COUNT(*) FROM sync_outbox WHERE kind = 'tag'");
    assert!(renumber_ops >= 1);
    settle(&mut server, &mut [&mut phone, &mut tablet], later(5));
    converged(&[&phone, &tablet]);
    assert!(tag_names(&tablet.conn).contains(&(provisional, "Kayak".into())));
    assert_eq!(links(&tablet.conn), vec![(500, "Kayak".into())]);
    let mut third = Device::join(&server, DEVICE_C, later(6));
    converged(&[&phone, &third]);
    let before = tag_names(&third.conn);
    settle(&mut server, &mut [&mut phone, &mut tablet, &mut third], later(7));
    assert_eq!(tag_names(&third.conn), before, "the numbers no longer change");
}

#[test]
fn the_losing_tags_author_moves_its_own_settings_and_leaves_others_alone() {
    let (mut server, mut phone, mut tablet) = pair();
    store::write::app_state::put(&mut phone.conn, "akon-money:metrics:compare-tags:v1", "[300]", later(1)).unwrap();
    store::write::tags::create(&mut phone.conn, &tag("Spa", Some(300)), later(1)).unwrap();
    store::write::app_state::put(&mut tablet.conn, "akon-money:tag-order:v1", "[300,0]", later(2)).unwrap();
    store::write::tags::create(&mut tablet.conn, &tag("Sauna", Some(300)), later(2)).unwrap();
    phone.sync(&mut server, later(3)).unwrap();
    tablet.sync(&mut server, later(4)).unwrap();
    let sauna = tag_names(&tablet.conn).into_iter().find(|(_, name)| name == "Sauna").unwrap().0;
    assert!(sauna > 300, "Spa was created earlier and keeps 300");
    let order = store::read::app_state::get(&tablet.conn, "akon-money:tag-order:v1").unwrap().value;
    assert_eq!(order, format!("[{sauna},0]"));
    settle(&mut server, &mut [&mut phone, &mut tablet], later(5));
    converged(&[&phone, &tablet]);
    assert_eq!(store::read::app_state::get(&phone.conn, "akon-money:metrics:compare-tags:v1").unwrap().value, "[300]");
    assert_eq!(
        store::read::app_state::get(&phone.conn, "akon-money:tag-order:v1").unwrap().value,
        format!("[{sauna},0]")
    );
}

#[test]
fn an_alias_merge_moves_the_authors_own_settings_to_the_canonical_number() {
    let (mut server, mut phone, mut tablet) = pair();
    store::write::tags::create(&mut phone.conn, &tag("Coffee", Some(150)), later(1)).unwrap();
    phone.sync(&mut server, later(1)).unwrap();
    store::write::tags::create(&mut tablet.conn, &tag("Coffee", Some(160)), later(2)).unwrap();
    store::write::app_state::put(&mut tablet.conn, "akon-money:tag-icons:v1", r#"{"160":"coffee"}"#, later(2)).unwrap();
    settle(&mut server, &mut [&mut tablet, &mut phone], later(3));
    converged(&[&phone, &tablet]);
    assert_eq!(
        store::read::app_state::get(&phone.conn, "akon-money:tag-icons:v1").unwrap().value,
        r#"{"150":"coffee"}"#
    );
}

fn foreign(amount_minor: u64, date: &str) -> NewExpense {
    NewExpense {
        amount_minor,
        spent_at: format!("{date}T12:00:00+08:00"),
        currency_code: Some("USD".into()),
        rate: Some(RateInput { rate: "56.5".into(), source: RateSource::Manual, date: date.into() }),
        ..Default::default()
    }
}

fn usd_rates() -> Vec<(String, RateInput)> {
    ["2026-07-07", "2026-07-08"]
        .iter()
        .map(|date| {
            ("PHP".to_string(), RateInput { rate: "0.0177".into(), source: RateSource::Manual, date: (*date).into() })
        })
        .collect()
}

#[test]
fn an_offline_create_before_a_main_currency_change_is_rebased_by_its_author() {
    let (mut server, mut phone, mut tablet) = pair();
    store::write::expenses::create(&mut phone.conn, &expense(10_000, &[]), later(1)).unwrap();
    settle(&mut server, &mut [&mut phone, &mut tablet], later(2));
    store::write::expenses::create(&mut tablet.conn, &expense(20_000, &[]), later(90)).unwrap();
    store::write::currency::rebase_main_currency(&mut phone.conn, "USD", &usd_rates(), &zone(), later(100)).unwrap();
    phone.sync(&mut server, later(100)).unwrap();
    tablet.sync(&mut server, later(110)).unwrap();
    assert_eq!(count(&tablet.conn, "SELECT COUNT(*) FROM expenses WHERE main_currency_code <> 'USD'"), 0);
    settle(&mut server, &mut [&mut phone, &mut tablet], later(120));
    converged(&[&phone, &tablet]);
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM expenses WHERE main_currency_code <> 'USD'"), 0);
}

#[test]
fn a_missing_rate_leaves_the_expense_pending_until_the_rate_arrives() {
    let (mut server, mut phone, mut tablet) = pair();
    store::write::expenses::create(&mut tablet.conn, &foreign(1_000, "2026-07-09"), later(90)).unwrap();
    store::write::currency::rebase_main_currency(&mut phone.conn, "EUR", &[], &zone(), later(100)).unwrap();
    phone.sync(&mut server, later(100)).unwrap();
    tablet.sync(&mut server, later(110)).unwrap();
    assert_eq!(count(&tablet.conn, "SELECT COUNT(*) FROM expenses WHERE main_currency_code <> 'EUR'"), 1);
    let rate = RateInput { rate: "0.92".into(), source: RateSource::Manual, date: "2026-07-09".into() };
    store::write::currency::remember_rate(&phone.conn, "USD", "EUR", &rate, later(120)).unwrap();
    settle(&mut server, &mut [&mut phone, &mut tablet], later(130));
    converged(&[&phone, &tablet]);
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM expenses WHERE main_currency_code <> 'EUR'"), 0);
}

#[test]
fn no_device_rebases_another_devices_expense_before_the_fallback() {
    let (mut server, mut phone, mut tablet) = pair();
    store::write::expenses::create(&mut phone.conn, &expense(10_000, &[]), later(1)).unwrap();
    store::write::expenses::create(&mut tablet.conn, &expense(20_000, &[]), later(90)).unwrap();
    tablet.sync(&mut server, later(95)).unwrap();
    store::write::currency::rebase_main_currency(&mut phone.conn, "USD", &usd_rates(), &zone(), later(100)).unwrap();
    phone.sync(&mut server, later(120)).unwrap();
    assert_eq!(
        count(&phone.conn, "SELECT COUNT(*) FROM expenses WHERE main_currency_code <> 'USD'"),
        1,
        "the tablet's own"
    );
    let eight_days = later(100 + 8 * 86_400);
    phone.sync(&mut server, eight_days).unwrap();
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM expenses WHERE main_currency_code <> 'USD'"), 0);
}

#[test]
fn a_revoked_writers_mismatched_expense_is_rebased_by_the_next_device_that_pulls() {
    let (mut server, mut phone, mut tablet) = pair();
    store::write::expenses::create(&mut phone.conn, &expense(10_000, &[]), later(1)).unwrap();
    store::write::expenses::create(&mut tablet.conn, &expense(20_000, &[]), later(90)).unwrap();
    tablet.sync(&mut server, later(95)).unwrap();
    store::write::currency::rebase_main_currency(&mut phone.conn, "USD", &usd_rates(), &zone(), later(100)).unwrap();
    phone.revoked = vec![DEVICE_B];
    phone.sync(&mut server, later(120)).unwrap();
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM expenses WHERE main_currency_code <> 'USD'"), 0);
}

fn tag_payload(id: &str, hlc: &str, extra: serde_json::Value) -> String {
    let mut state = json!({"number": 400, "name": "Future", "color": "#000000", "category": "Custom", "is_transfer": false,
                           "created_at": "2026-01-01T00:00:00+00:00", "updated_at": "2026-01-01T00:00:00+00:00"});
    for (field, value) in extra.as_object().unwrap() {
        state[field] = value.clone();
    }
    json!({"kind": "tag", "id": id, "hlc": hlc, "deleted": false, "state": state}).to_string()
}

const TAG_ID: &str = "00000000-0000-4000-8000-0000000000f1";
const WRITER: Uuid = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0000_00ee);

#[test]
fn unknown_fields_survive_a_local_edit_on_an_older_device() {
    let (mut server, mut phone, _) = pair();
    craft(&mut server, WRITER, 1, &tag_payload(TAG_ID, &hlc_text(ms(later(1)), 0, WRITER), json!({"icon_v2": "cat"})));
    phone.sync(&mut server, later(2)).unwrap();
    store::write::tags::update(&mut phone.conn, 400, &tag("Future", None), later(3)).unwrap();
    let (_, _, _, payload) = support::outbox(&phone.conn).pop().unwrap();
    assert!(payload.contains("\"icon_v2\":\"cat\""), "{payload}");
}

#[test]
fn an_op_from_a_newer_format_waits_counts_its_seq_and_replays_after_an_update() {
    let (mut server, mut phone, _) = pair();
    craft(&mut server, WRITER, 2, &tag_payload(TAG_ID, &hlc_text(ms(later(1)), 0, WRITER), json!({})));
    craft(
        &mut server,
        WRITER,
        1,
        &tag_payload(
            "00000000-0000-4000-8000-0000000000f2",
            &hlc_text(ms(later(1)), 1, WRITER),
            json!({"number": 401, "name": "Now"}),
        ),
    );
    phone.sync(&mut server, later(2)).unwrap();
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM sync_pending"), 1);
    assert_eq!(phone.pulled_seq(), server.head());
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM tags WHERE name = 'Now'"), 1);

    let zone = zone();
    let context = PullContext { zone: &zone, revoked: Vec::new(), at_head: true };
    replay_held_with(&mut phone.conn, 2, 1, &store::sync::rules::StoreRules, &context, later(3)).unwrap();
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM sync_pending"), 0);
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM tags WHERE name = 'Future'"), 1);
}

struct Loosened;

impl sync::validate::ValueRules for Loosened {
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

fn rate_payload(from: &str, hlc: &str) -> String {
    let id = sync::ids::rate_id(from, "PHP", "2026-07-07").to_string();
    json!({"kind": "rate", "id": id, "hlc": hlc, "deleted": false, "state": {"from_code": from, "to_code": "PHP",
           "rate_date": "2026-07-07", "rate": "3000", "source": "manual", "fetched_at": "2026-07-07T00:00:00+00:00"}})
    .to_string()
}

#[test]
fn an_invalid_value_is_applied_after_the_rule_is_loosened() {
    let (mut server, mut phone, _) = pair();
    craft(&mut server, WRITER, 1, &rate_payload("XAU", &hlc_text(ms(later(1)), 0, WRITER)));
    phone.sync(&mut server, later(2)).unwrap();
    assert_eq!(
        count(&phone.conn, "SELECT COUNT(*) FROM sync_rejected WHERE code = 'InvalidCurrency' AND body IS NOT NULL"),
        1
    );
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM exchange_rates"), 0);
    let zone = zone();
    let context = PullContext { zone: &zone, revoked: Vec::new(), at_head: true };
    replay_held_with(&mut phone.conn, 1, 2, &Loosened, &context, later(3)).unwrap();
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM exchange_rates WHERE from_code = 'XAU'"), 1);
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM sync_rejected"), 0);
}

#[test]
fn malformed_ops_are_kept_as_a_code_only() {
    let (mut server, mut phone, _) = pair();
    craft(&mut server, WRITER, 1, &tag_payload(TAG_ID, &hlc_text(ms(later(1)), 0, DEVICE_C), json!({})));
    craft(&mut server, WRITER, 1, "not json");
    phone.sync(&mut server, later(2)).unwrap();
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM sync_rejected WHERE body IS NULL"), 2);
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM sync_rejected WHERE code = 'MalformedHlcDevice'"), 1);
}

#[test]
fn an_op_for_a_device_only_key_is_recorded_but_not_materialized() {
    let (mut server, mut phone, _) = pair();
    let key = "akon-money:home-last-page:v1";
    let id = sync::ids::setting_id(key).to_string();
    let payload = json!({"kind": "setting", "id": id, "hlc": hlc_text(ms(later(1)), 0, WRITER), "deleted": false,
                         "state": {"key": key, "version": 1, "value": "4", "updated_at": "2026-01-01T00:00:00+00:00"}});
    craft(&mut server, WRITER, 1, &payload.to_string());
    phone.sync(&mut server, later(2)).unwrap();
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM app_state"), 0);
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM sync_entity WHERE kind = 'setting'"), 0);
    assert_eq!(
        count(&phone.conn, &format!("SELECT last_device_seq FROM sync_device_seq WHERE device_id = '{WRITER}'")),
        1
    );
}

#[test]
fn an_acknowledgment_moves_the_outbox_to_own_ops_and_a_covering_snapshot_prunes_them() {
    let (mut server, mut phone, mut tablet) = pair();
    store::write::expenses::create(&mut phone.conn, &expense(100, &[]), later(1)).unwrap();
    phone.sync(&mut server, later(1)).unwrap();
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM sync_own_ops"), 1);
    assert_eq!(
        count(&phone.conn, &format!("SELECT last_device_seq FROM sync_device_seq WHERE device_id = '{DEVICE_A}'")),
        1
    );
    let snapshot = store::sync::snapshot::build(&phone.conn, false).unwrap();
    assert_eq!(snapshot.device_seqs.get(&DEVICE_A.to_string()), Some(&1));
    phone.compact(&mut server).unwrap();
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM sync_own_ops"), 0);
    tablet.sync(&mut server, later(2)).unwrap();
    converged(&[&phone, &tablet]);
}

#[test]
fn an_op_forged_under_this_devices_id_fails_the_own_ops_check() {
    let (mut server, mut phone, _) = pair();
    craft(&mut server, DEVICE_A, 1, &tag_payload(TAG_ID, &hlc_text(ms(later(1)), 0, DEVICE_A), json!({})));
    let before = register_rows(&phone.conn);
    let failure = phone.pull(&server, PAGE, later(2)).unwrap_err();
    assert!(
        matches!(
            failure,
            SyncFailure::Store(StoreError::Sync(SyncError::TamperSuspected { check: TamperCheck::OwnOps }))
        ),
        "{failure:?}"
    );
    assert_eq!(register_rows(&phone.conn), before);
}

#[test]
fn a_lost_response_then_compaction_then_a_retry_is_answered_as_a_compacted_duplicate() {
    let (mut server, mut phone, mut tablet) = pair();
    store::write::expenses::create(&mut phone.conn, &expense(100, &[]), later(1)).unwrap();
    let pending = store::sync::outbox::pending(&phone.conn, 10).unwrap();
    let envelopes: Vec<Vec<u8>> = pending
        .iter()
        .map(|op| {
            <sync::envelope::PlaintextTestSealer as sync::envelope::Sealer>::seal(
                &sync::envelope::PlaintextTestSealer,
                &op.header,
                &op.padded_body,
            )
            .unwrap()
        })
        .collect();
    server.append(phone.pulled_seq(), &envelopes).unwrap();
    tablet.sync(&mut server, later(2)).unwrap();
    tablet.compact(&mut server).unwrap();
    let acks = server.append(server.head(), &envelopes).unwrap();
    assert_eq!(acks[0].seq, None, "duplicate, compacted");
    store::sync::outbox::acknowledge(&mut phone.conn, &acks).unwrap();
    assert_eq!(phone.outbox_len(), 0);
    phone.sync(&mut server, later(3)).unwrap();
    converged(&[&phone, &tablet]);
}

#[test]
fn a_device_that_meets_a_compacted_cursor_loads_the_snapshot_and_drops_covered_outbox_rows() {
    let (mut server, mut phone, mut tablet) = pair();
    store::write::expenses::create(&mut phone.conn, &expense(100, &[]), later(1)).unwrap();
    let pending = store::sync::outbox::pending(&phone.conn, 10).unwrap();
    let envelopes: Vec<Vec<u8>> = pending
        .iter()
        .map(|op| {
            <sync::envelope::PlaintextTestSealer as sync::envelope::Sealer>::seal(
                &sync::envelope::PlaintextTestSealer,
                &op.header,
                &op.padded_body,
            )
            .unwrap()
        })
        .collect();
    server.append(phone.pulled_seq(), &envelopes).unwrap();
    store::write::expenses::create(&mut tablet.conn, &expense(200, &[]), later(2)).unwrap();
    tablet.sync(&mut server, later(2)).unwrap();
    tablet.compact(&mut server).unwrap();
    phone.pull(&server, PAGE, later(3)).unwrap();
    assert_eq!(phone.outbox_len(), 0, "the snapshot covers the lost acknowledgment");
    converged(&[&phone, &tablet]);
}

#[test]
fn a_held_op_travels_in_the_snapshot_and_a_fresh_device_holds_it_the_same_way() {
    let (mut server, mut phone, _) = pair();
    craft(&mut server, WRITER, 2, &tag_payload(TAG_ID, &hlc_text(ms(later(1)), 0, WRITER), json!({})));
    craft(&mut server, WRITER, 1, &rate_payload("XAU", &hlc_text(ms(later(1)), 1, WRITER)));
    phone.sync(&mut server, later(2)).unwrap();
    phone.compact(&mut server).unwrap();
    assert!(server.log.is_empty(), "compaction dropped the ops");
    let fresh = Device::join(&server, DEVICE_C, later(3));
    let held = |conn: &Connection| {
        (
            count(conn, "SELECT COUNT(*) FROM sync_pending"),
            count(conn, "SELECT COUNT(*) FROM sync_rejected WHERE body IS NOT NULL"),
        )
    };
    assert_eq!(held(&fresh.conn), (1, 1));
    assert_eq!(held(&fresh.conn), held(&phone.conn));
}

#[test]
fn a_snapshot_entity_in_a_newer_format_is_deferred_and_an_unknown_snapshot_format_stops() {
    let (mut server, mut phone, _) = pair();
    let mut snapshot = store::sync::snapshot::build(&phone.conn, false).unwrap();
    let payload: serde_json::Value =
        serde_json::from_str(&tag_payload(TAG_ID, &hlc_text(ms(later(1)), 0, WRITER), json!({}))).unwrap();
    snapshot.entities.push(sync::snapshot::SnapshotEntity { format_version: 2, payload });
    let zone = zone();
    let context = PullContext { zone: &zone, revoked: Vec::new(), at_head: false };
    store::sync::snapshot::load(&mut phone.conn, &snapshot, "s", &context, later(2)).unwrap();
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM sync_pending"), 1);
    snapshot.snapshot_format += 1;
    let refused = store::sync::snapshot::load(&mut phone.conn, &snapshot, "s", &context, later(2));
    assert!(matches!(refused, Err(StoreError::Sync(SyncError::AppTooOld))), "{refused:?}");
    let _ = (&mut server, ACCOUNT);
}

#[test]
fn an_automatic_write_over_a_poisoned_entity_is_skipped_and_the_pull_commits() {
    let (mut server, mut phone, mut tablet) = pair();
    store::write::tags::create(&mut phone.conn, &tag("Fuel", Some(200)), later(1)).unwrap();
    phone.sync(&mut server, later(1)).unwrap();
    let far = hlc_text(sync::constants::HLC_MS_LOCAL_LIMIT - 1, u16::MAX, WRITER);
    let fun =
        tag_payload(TAG_ID, &far, json!({"number": 200, "name": "Funfair", "created_at": "2027-01-01T00:00:00+00:00"}));
    craft(&mut server, WRITER, 1, &fun);
    store::write::expenses::create(&mut phone.conn, &expense(100, &[]), later(2)).unwrap();
    phone.sync(&mut server, later(3)).unwrap();
    assert_eq!(phone.pulled_seq(), server.head(), "the pull committed");
    assert!(tag_names(&phone.conn).iter().any(|(number, name)| name == "Funfair" && *number > 200));
    tablet.sync(&mut server, later(4)).unwrap();
    converged(&[&phone, &tablet]);
    let _ = uuid_of_tag;
}

fn rates_to(target_from: &str, rate: &str) -> Vec<(String, RateInput)> {
    ["2026-07-07", "2026-07-08"]
        .iter()
        .map(|date| {
            (target_from.to_string(), RateInput { rate: rate.into(), source: RateSource::Manual, date: (*date).into() })
        })
        .collect()
}

#[test]
fn two_concurrent_main_currency_changes_end_with_every_expense_in_the_winning_currency() {
    let (mut server, mut phone, mut tablet) = pair();
    store::write::expenses::create(&mut phone.conn, &expense(10_000, &[]), later(1)).unwrap();
    store::write::expenses::create(&mut tablet.conn, &expense(20_000, &[]), later(1)).unwrap();
    store::write::currency::rebase_main_currency(
        &mut phone.conn,
        "USD",
        &rates_to("PHP", "0.0177"),
        &zone(),
        later(10),
    )
    .unwrap();
    store::write::currency::rebase_main_currency(
        &mut tablet.conn,
        "EUR",
        &rates_to("PHP", "0.0163"),
        &zone(),
        later(20),
    )
    .unwrap();
    settle(&mut server, &mut [&mut phone, &mut tablet], later(30));
    converged(&[&phone, &tablet]);
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM expenses WHERE main_currency_code <> 'EUR'"), 0);
    assert_eq!(store::read::app_state::get(&phone.conn, "akon-money:main-currency:v1").unwrap().value, "EUR");
}

#[test]
fn the_fallback_rebase_starts_exactly_after_rebase_fallback_days() {
    let (mut server, mut phone, mut tablet) = pair();
    store::write::expenses::create(&mut phone.conn, &expense(10_000, &[]), later(1)).unwrap();
    store::write::expenses::create(&mut tablet.conn, &expense(20_000, &[]), later(90)).unwrap();
    tablet.sync(&mut server, later(95)).unwrap();
    store::write::currency::rebase_main_currency(&mut phone.conn, "USD", &usd_rates(), &zone(), later(100)).unwrap();
    let due = later(100) + chrono::Duration::days(sync::constants::REBASE_FALLBACK_DAYS as i64);
    phone.sync(&mut server, due - chrono::Duration::milliseconds(1)).unwrap();
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM expenses WHERE main_currency_code <> 'USD'"), 1);
    phone.sync(&mut server, due).unwrap();
    assert_eq!(count(&phone.conn, "SELECT COUNT(*) FROM expenses WHERE main_currency_code <> 'USD'"), 0);
}

#[test]
fn an_automatic_setting_rewrite_too_large_to_sync_is_skipped_and_the_pull_commits() {
    let (mut server, mut phone, mut tablet) = pair();
    let big = 1_000_000_000_000_i64;
    store::write::tags::create(&mut phone.conn, &tag("Coffee", Some(big)), later(1)).unwrap();
    phone.sync(&mut server, later(1)).unwrap();
    store::write::tags::create(&mut tablet.conn, &tag("Coffee", Some(160)), later(2)).unwrap();
    let key = "akon-money:tag-order:v1";
    let value = |ones: usize| format!("[160{}]", ",1".repeat(ones));
    store::write::app_state::put(&mut tablet.conn, key, &value(10), later(2)).unwrap();
    let (_, _, _, payload) = support::outbox(&tablet.conn).pop().unwrap();
    let room = sync::constants::MAX_OP_PLAINTEXT_BYTES - sync::constants::PAD_LENGTH_PREFIX_BYTES - payload.len();
    let ones = 10 + (room - 4) / 2;
    store::write::app_state::put(&mut tablet.conn, key, &value(ones), later(3)).unwrap();
    tablet.sync(&mut server, later(4)).unwrap();
    assert_eq!(tablet.pulled_seq(), server.head(), "the pull committed");
    assert_eq!(store::read::app_state::get(&tablet.conn, key).unwrap().value, value(ones), "the rewrite was skipped");
    assert_eq!(count(&tablet.conn, "SELECT COUNT(*) FROM tags WHERE name = 'Coffee'"), 1);
}

#[test]
fn a_loaded_snapshot_raises_the_device_seqs_so_the_tail_applies() {
    let (mut server, mut phone, mut tablet) = pair();
    for amount in [1, 2, 3] {
        store::write::expenses::create(&mut phone.conn, &expense(amount, &[]), later(1)).unwrap();
    }
    phone.sync(&mut server, later(1)).unwrap();
    phone.compact(&mut server).unwrap();
    store::write::expenses::create(&mut phone.conn, &expense(4, &[]), later(2)).unwrap();
    phone.sync(&mut server, later(2)).unwrap();
    tablet.pull(&server, PAGE, later(3)).unwrap();
    assert_eq!(
        count(&tablet.conn, &format!("SELECT last_device_seq FROM sync_device_seq WHERE device_id = '{DEVICE_A}'")),
        4
    );
    converged(&[&phone, &tablet]);
}
