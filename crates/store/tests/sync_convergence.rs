#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use std::collections::BTreeMap;

use chrono::{DateTime, Duration, Utc};
use proptest::prelude::*;
use proptest::test_runner::Config;
use serde_json::Value;
use store::error::StoreError;
use store::models::{NewExpense, NewTag, RateInput, RateSource};
use support::sim::{logical_state, register_rows, zone, Device, Event, Refusal, Server, SyncFailure};
use support::{mem, now};
use sync::envelope::{PlaintextTestSealer, Sealer};
use sync::error::SyncError;
use sync::hlc::Hlc;
use sync::payload::Payload;
use sync::Uuid;

/// Cases per run in CI; more locally through `AKON_SYNC_PROPTEST_CASES` (§17 `SYNC_PROPTEST_CASES`).
const SYNC_PROPTEST_CASES: u32 = 48;
const CASES_ENV: &str = "AKON_SYNC_PROPTEST_CASES";
const MAX_ACTIONS: usize = 36;
const MAX_DEVICES: usize = 4;
const QUIESCENCE_ROUNDS: usize = 10;
const SECONDS_PER_STEP: i64 = 10;
const MAX_CLOCK_JUMP_SECONDS: i64 = 120;
const TAG_NAMES: [&str; 5] = ["Coffee", "Tea", "Fuel", "Kayak", "Sauna"];
const TAG_NUMBERS: [i64; 3] = [200, 201, 202];
const DAYS: [&str; 2] = ["2026-07-07", "2026-07-08"];
const SETTINGS: [(&str, &[&str]); 4] = [
    ("akon-money:theme-mode:v1", &["dark", "light", "system"]),
    ("akon-money:tag-order:v1", &["[200,201]", "[202,0]", "[]"]),
    ("akon-money:home-last-page:v1", &["1", "2", "3"]),
    ("akon-money:week-start:v1", &["monday", "sunday", "saturday"]),
];

#[derive(Debug, Clone)]
enum Action {
    CreateExpense { device: usize, amount: u64, tag: usize, day: usize },
    EditExpense { device: usize, pick: usize, amount: u64 },
    DeleteExpense { device: usize, pick: usize },
    CreateTag { device: usize, name: usize, number: Option<usize> },
    RenameTag { device: usize, pick: usize, name: usize },
    RenumberTag { device: usize, pick: usize, number: usize },
    DeleteTag { device: usize, pick: usize },
    Retag { device: usize, pick: usize, tag: usize },
    PutSetting { device: usize, key: usize, value: usize },
    SaveRate { device: usize, day: usize, rate: u8 },
    ChangeMain { device: usize, usd: bool, with_rates: bool },
    Push { device: usize },
    Pull { device: usize, page: usize },
    Compact { device: usize },
    Rotate { device: usize },
    LoseResponse { device: usize },
    DeliverTwice { device: usize },
    ClockJump { device: usize, seconds: i64 },
}

fn action(devices: usize) -> impl Strategy<Value = Action> {
    let device = 0..devices;
    prop_oneof![
        6 => (device.clone(), 1..50_000u64, 0..8usize, 0..DAYS.len()).prop_map(|(device, amount, tag, day)| Action::CreateExpense { device, amount, tag, day }),
        4 => (device.clone(), 0..8usize, 1..50_000u64).prop_map(|(device, pick, amount)| Action::EditExpense { device, pick, amount }),
        2 => (device.clone(), 0..8usize).prop_map(|(device, pick)| Action::DeleteExpense { device, pick }),
        3 => (device.clone(), 0..TAG_NAMES.len(), proptest::option::of(0..TAG_NUMBERS.len())).prop_map(|(device, name, number)| Action::CreateTag { device, name, number }),
        2 => (device.clone(), 0..8usize, 0..TAG_NAMES.len()).prop_map(|(device, pick, name)| Action::RenameTag { device, pick, name }),
        2 => (device.clone(), 0..8usize, 0..TAG_NUMBERS.len()).prop_map(|(device, pick, number)| Action::RenumberTag { device, pick, number }),
        2 => (device.clone(), 0..8usize).prop_map(|(device, pick)| Action::DeleteTag { device, pick }),
        2 => (device.clone(), 0..8usize, 0..8usize).prop_map(|(device, pick, tag)| Action::Retag { device, pick, tag }),
        3 => (device.clone(), 0..SETTINGS.len(), 0..3usize).prop_map(|(device, key, value)| Action::PutSetting { device, key, value }),
        1 => (device.clone(), 0..DAYS.len(), 1..9u8).prop_map(|(device, day, rate)| Action::SaveRate { device, day, rate }),
        1 => (device.clone(), any::<bool>(), any::<bool>()).prop_map(|(device, usd, with_rates)| Action::ChangeMain { device, usd, with_rates }),
        5 => device.clone().prop_map(|device| Action::Push { device }),
        5 => (device.clone(), 1..4usize).prop_map(|(device, page)| Action::Pull { device, page }),
        1 => device.clone().prop_map(|device| Action::Compact { device }),
        1 => device.clone().prop_map(|device| Action::Rotate { device }),
        1 => device.clone().prop_map(|device| Action::LoseResponse { device }),
        1 => device.clone().prop_map(|device| Action::DeliverTwice { device }),
        1 => (device, -MAX_CLOCK_JUMP_SECONDS..MAX_CLOCK_JUMP_SECONDS).prop_map(|(device, seconds)| Action::ClockJump { device, seconds }),
    ]
}

fn scenario() -> impl Strategy<Value = (usize, Vec<Action>)> {
    (2..=MAX_DEVICES)
        .prop_flat_map(|devices| (Just(devices), proptest::collection::vec(action(devices), 1..MAX_ACTIONS)))
}

/// Every op a device ever committed locally (a temp trigger on its outbox), so the oracle sees
/// edits that never reached the server.
const LEDGER_SQL: &str = "CREATE TEMP TABLE IF NOT EXISTS ledger (row INTEGER PRIMARY KEY, kind TEXT, entity_id TEXT,
        hlc TEXT, payload TEXT);
    CREATE TEMP TRIGGER IF NOT EXISTS ledger_outbox AFTER INSERT ON main.sync_outbox
    BEGIN INSERT INTO ledger (kind, entity_id, hlc, payload) VALUES (NEW.kind, NEW.entity_id, NEW.hlc, NEW.payload); END;";

#[derive(Debug, Clone)]
struct Edit {
    kind: String,
    entity: String,
    hlc: String,
    state: Value,
    written_ms: u64,
}

type Key = (String, String);

struct Sim {
    server: Server,
    devices: Vec<Device>,
    offsets: Vec<i64>,
    rejoin: Vec<bool>,
    last_clock: BTreeMap<Uuid, Hlc>,
    ledger: Vec<Edit>,
    ledger_seen: Vec<i64>,
    next_id: u128,
}

fn state_of(payload: &str) -> Value {
    serde_json::from_str::<Value>(payload).unwrap()["state"].clone()
}

fn fresh_id(counter: &mut u128) -> Uuid {
    *counter += 1;
    Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0000_0000 + *counter)
}

impl Sim {
    fn new(count: usize) -> Self {
        let mut next_id = 0;
        let mut server = Server::default();
        let first = Device::sign_up(&mut server, mem(), fresh_id(&mut next_id), now());
        let mut devices = vec![first];
        for _ in 1..count {
            devices.push(Device::join(&server, fresh_id(&mut next_id), now()));
        }
        for device in &devices {
            device.conn.execute_batch(LEDGER_SQL).unwrap();
        }
        Self {
            server,
            devices,
            offsets: vec![0; count],
            rejoin: vec![false; count],
            last_clock: BTreeMap::new(),
            ledger: Vec::new(),
            ledger_seen: vec![0; count],
            next_id,
        }
    }

    fn real_ms(step: usize) -> u64 {
        let at = now() + Duration::seconds(step as i64 * SECONDS_PER_STEP);
        u64::try_from(at.timestamp_millis()).unwrap()
    }

    fn collect_ledger(&mut self, device: usize, step: usize) {
        let conn = &self.devices[device].conn;
        let mut statement =
            conn.prepare("SELECT row, kind, entity_id, hlc, payload FROM ledger WHERE row > ?1 ORDER BY row").unwrap();
        let rows: Vec<(i64, String, String, String, String)> = statement
            .query_map([self.ledger_seen[device]], |row| {
                Ok((row.get(0)?, row.get(1)?, row.get(2)?, row.get(3)?, row.get(4)?))
            })
            .unwrap()
            .collect::<Result<_, _>>()
            .unwrap();
        for (row, kind, entity, hlc, payload) in rows {
            self.ledger_seen[device] = row;
            self.ledger.push(Edit { kind, entity, hlc, state: state_of(&payload), written_ms: Self::real_ms(step) });
        }
    }

    fn at(&self, step: usize, device: usize) -> DateTime<Utc> {
        now() + Duration::seconds(step as i64 * SECONDS_PER_STEP + self.offsets[device])
    }

    fn handle(&mut self, device: usize, result: Result<(), SyncFailure>) {
        match result {
            Ok(()) => {}
            Err(SyncFailure::Server(Refusal::DeviceRevoked | Refusal::KeyEpochStale))
            | Err(SyncFailure::Store(StoreError::Sync(SyncError::KeyEpochChanged))) => self.rejoin[device] = true,
            Err(other) => panic!("device {device}: unexpected sync failure {other:?}"),
        }
    }

    fn ids(&self, device: usize, sql: &str) -> Vec<i64> {
        let conn = &self.devices[device].conn;
        let mut statement = conn.prepare(sql).unwrap();
        statement.query_map([], |row| row.get(0)).unwrap().collect::<Result<_, _>>().unwrap()
    }

    fn pick(&self, device: usize, sql: &str, pick: usize) -> Option<i64> {
        let ids = self.ids(device, sql);
        (!ids.is_empty()).then(|| ids[pick % ids.len()])
    }

    fn check_clock(&mut self, device: usize) {
        let Some(account) = store::sync::account::load(&self.devices[device].conn).unwrap() else {
            return;
        };
        if let Some(previous) = self.last_clock.get(&account.device_id) {
            assert!(account.hlc_last >= *previous, "the device clock went back");
        }
        self.last_clock.insert(account.device_id, account.hlc_last);
    }

    fn run(&mut self, step: usize, action: &Action) {
        let device = match action {
            Action::CreateExpense { device, .. }
            | Action::EditExpense { device, .. }
            | Action::DeleteExpense { device, .. }
            | Action::CreateTag { device, .. }
            | Action::RenameTag { device, .. }
            | Action::RenumberTag { device, .. }
            | Action::DeleteTag { device, .. }
            | Action::Retag { device, .. }
            | Action::PutSetting { device, .. }
            | Action::SaveRate { device, .. }
            | Action::ChangeMain { device, .. }
            | Action::Push { device }
            | Action::Pull { device, .. }
            | Action::Compact { device }
            | Action::Rotate { device }
            | Action::LoseResponse { device }
            | Action::DeliverTwice { device }
            | Action::ClockJump { device, .. } => *device,
        };
        let at = self.at(step, device);
        let tags = "SELECT id FROM tags ORDER BY id";
        let expenses = "SELECT id FROM expenses ORDER BY id";
        match action {
            Action::CreateExpense { amount, tag, day, .. } => {
                let tag_ids = self.pick(device, tags, *tag).into_iter().collect();
                let new = NewExpense {
                    amount_minor: *amount,
                    spent_at: format!("{}T12:00:00+08:00", DAYS[*day]),
                    tag_ids,
                    ..Default::default()
                };
                local(store::write::expenses::create(&mut self.devices[device].conn, &new, at));
            }
            Action::EditExpense { pick, amount, .. } => {
                if let Some(id) = self.pick(device, expenses, *pick) {
                    let new = NewExpense {
                        amount_minor: *amount,
                        notes: format!("edit {step}"),
                        spent_at: format!("{}T09:00:00+08:00", DAYS[0]),
                        ..Default::default()
                    };
                    local(store::write::expenses::update(&mut self.devices[device].conn, id, &new, at));
                }
            }
            Action::DeleteExpense { pick, .. } => {
                if let Some(id) = self.pick(device, expenses, *pick) {
                    local(store::write::expenses::delete(&mut self.devices[device].conn, id, at));
                }
            }
            Action::CreateTag { name, number, .. } => {
                let new = NewTag {
                    id: number.map(|index| TAG_NUMBERS[index]),
                    name: TAG_NAMES[*name].into(),
                    color: "#000000".into(),
                    category: "Custom".into(),
                    is_transfer: false,
                };
                local(store::write::tags::create(&mut self.devices[device].conn, &new, at));
            }
            Action::RenameTag { pick, name, .. } | Action::RenumberTag { pick, number: name, .. } => {
                if let Some(id) = self.pick(device, tags, *pick) {
                    let current = store::read::tags::get(&self.devices[device].conn, id).unwrap();
                    let (id_change, new_name) = match action {
                        Action::RenameTag { .. } => (None, TAG_NAMES[*name].to_string()),
                        _ => (Some(TAG_NUMBERS[*name]), current.name.clone()),
                    };
                    let new = NewTag {
                        id: id_change,
                        name: new_name,
                        color: current.color,
                        category: current.category,
                        is_transfer: current.is_transfer,
                    };
                    local(store::write::tags::update(&mut self.devices[device].conn, id, &new, at));
                }
            }
            Action::DeleteTag { pick, .. } => {
                if let Some(id) = self.pick(device, tags, *pick) {
                    local(store::write::tags::delete(&mut self.devices[device].conn, id, at));
                }
            }
            Action::Retag { pick, tag, .. } => {
                if let (Some(expense), Some(tag)) = (self.pick(device, expenses, *pick), self.pick(device, tags, *tag))
                {
                    local(store::write::expenses::retag_many(
                        &mut self.devices[device].conn,
                        &[expense],
                        &[tag],
                        &[],
                        at,
                    ));
                }
            }
            Action::PutSetting { key, value, .. } => {
                let (key, values) = SETTINGS[*key];
                local(store::write::app_state::put(&mut self.devices[device].conn, key, values[*value], at));
            }
            Action::SaveRate { day, rate, .. } => {
                let input =
                    RateInput { rate: format!("0.0{rate}"), source: RateSource::Manual, date: DAYS[*day].into() };
                local(store::write::currency::remember_rate(&self.devices[device].conn, "PHP", "USD", &input, at));
            }
            Action::ChangeMain { usd, with_rates, .. } => {
                let (target, from, rate) = if *usd { ("USD", "PHP", "0.0177") } else { ("PHP", "USD", "56.5") };
                let rates: Vec<(String, RateInput)> = if *with_rates {
                    DAYS.iter()
                        .map(|day| {
                            (
                                from.to_string(),
                                RateInput { rate: rate.into(), source: RateSource::Manual, date: (*day).into() },
                            )
                        })
                        .collect()
                } else {
                    Vec::new()
                };
                local(store::write::currency::rebase_main_currency(
                    &mut self.devices[device].conn,
                    target,
                    &rates,
                    &zone(),
                    at,
                ));
            }
            Action::Push { .. } => {
                let result = self.devices[device].push(&mut self.server, at);
                self.handle(device, result);
            }
            Action::Pull { page, .. } => {
                let result = self.devices[device].pull(&self.server, *page, at);
                self.handle(device, result);
            }
            Action::Compact { .. } => {
                let up_to_date = self.devices[device].pulled_seq() == self.server.head() && !self.rejoin[device];
                if up_to_date {
                    match self.devices[device].compact(&mut self.server) {
                        Ok(()) | Err(SyncFailure::Server(Refusal::SnapshotConflict)) => {}
                        Err(other) => panic!("compaction failed: {other:?}"),
                    }
                }
            }
            Action::Rotate { .. } => {
                let epoch = store::sync::account::load(&self.devices[device].conn).unwrap().unwrap().key_epoch;
                if epoch != self.server.epoch() || self.server.revoked.contains(&self.devices[device].id) {
                    self.rejoin[device] = true;
                } else if !self.rejoin[device] {
                    let ids: Vec<Uuid> = self.devices.iter().map(|device| device.id).collect();
                    let result = self.devices[device].rotate(&mut self.server, &ids, at);
                    self.handle(device, result);
                }
            }
            Action::LoseResponse { .. } | Action::DeliverTwice { .. } => {
                let pending = store::sync::outbox::pending(&self.devices[device].conn, support::sim::BATCH).unwrap();
                let envelopes: Vec<Vec<u8>> =
                    pending.iter().map(|op| PlaintextTestSealer.seal(&op.header, &op.padded_body).unwrap()).collect();
                let base = self.devices[device].pulled_seq();
                if !envelopes.is_empty() && !self.rejoin[device] {
                    let first = self.server.append(base, &envelopes);
                    if matches!(action, Action::DeliverTwice { .. }) {
                        if let Ok(acks) = self.server.append(self.server.head(), &envelopes).or(first) {
                            store::sync::outbox::acknowledge(&mut self.devices[device].conn, &acks).unwrap();
                        }
                    }
                }
            }
            Action::ClockJump { seconds, .. } => self.offsets[device] = *seconds,
        }
        self.check_clock(device);
        self.collect_ledger(device, step);
    }

    fn quiesce(&mut self, step: usize) {
        for round in 0..QUIESCENCE_ROUNDS {
            for device in 0..self.devices.len() {
                let at = self.at(step + round + 1, device);
                if self.rejoin[device] {
                    let id = fresh_id(&mut self.next_id);
                    self.devices[device].rejoin(&self.server, id, at).unwrap();
                    self.rejoin[device] = false;
                }
                let result = self.devices[device].sync(&mut self.server, at);
                self.handle(device, result);
                self.check_clock(device);
                self.collect_ledger(device, step + round + 1);
            }
            let settled = self.devices.iter().enumerate().all(|(index, device)| {
                !self.rejoin[index] && device.outbox_len() == 0 && device.pulled_seq() == self.server.head()
            });
            if settled && round > 0 {
                return;
            }
        }
        panic!("no quiescence");
    }

    /// The last writer of every entity, computed independently of `sync::merge`: the largest HLC
    /// text among every accepted op and snapshot entity, a rotation's snapshot replacing the state.
    fn reference(&self) -> BTreeMap<Key, (String, Value)> {
        let mut reference: BTreeMap<Key, (String, Value)> = BTreeMap::new();
        let offer = |reference: &mut BTreeMap<Key, (String, Value)>, payload: Value| {
            let key = (payload["kind"].as_str().unwrap().to_string(), payload["id"].as_str().unwrap().to_string());
            let hlc = payload["hlc"].as_str().unwrap().to_string();
            if reference.get(&key).is_none_or(|(current, _)| hlc > *current) {
                reference.insert(key, (hlc, payload));
            }
        };
        for event in &self.server.events {
            match event {
                Event::Op(op) => {
                    let (header, body) = PlaintextTestSealer.open(&op.envelope).unwrap();
                    let json = std::str::from_utf8(sync::padding::unpad(&body).unwrap()).unwrap();
                    assert!(
                        !sync::constants::DEVICE_ONLY_KEYS.iter().any(|key| json.contains(key)),
                        "a device-only key in an envelope"
                    );
                    let outcome = sync::validate::classify_json(
                        header.format_version,
                        Some(header.device_id),
                        json,
                        &store::sync::rules::StoreRules,
                    );
                    if matches!(outcome, sync::validate::Outcome::Applied(_)) {
                        offer(&mut reference, serde_json::from_str(json).unwrap());
                    }
                }
                Event::Snapshot { snapshot, replaces } => {
                    if *replaces {
                        reference.clear();
                    }
                    for entity in &snapshot.entities {
                        offer(&mut reference, entity.payload.clone());
                    }
                }
            }
        }
        reference
    }

    /// Every edit a device committed is the final winner of its entity, or lost to a later HLC
    /// (§19.1 H properties 3 and 4). A far-future edit may lose to a rotation's clamp.
    fn lost_edits(&self, register: &[(String, String, String, i64, String)]) -> Vec<String> {
        let finals: BTreeMap<Key, (String, Value)> = register
            .iter()
            .map(|(kind, id, hlc, _, payload)| ((kind.clone(), id.clone()), (hlc.clone(), state_of(payload))))
            .collect();
        let mut lost = Vec::new();
        for edit in &self.ledger {
            let edit_ms = Hlc::parse(&edit.hlc).unwrap().ms();
            if edit_ms > edit.written_ms + sync::constants::MAX_CLOCK_DRIFT_MS {
                continue;
            }
            match finals.get(&(edit.kind.clone(), edit.entity.clone())) {
                Some((hlc, state)) if *hlc > edit.hlc || *state == edit.state => {}
                other => lost.push(format!("{edit:?} -> final {other:?}")),
            }
        }
        lost
    }
}

/// §19.1 H property 7: every device's `device_seq` sequence on the server is dense from 1.
fn device_seqs_are_dense(server: &Server) -> bool {
    let mut seqs: BTreeMap<Uuid, Vec<u64>> = BTreeMap::new();
    for op in &server.history {
        seqs.entry(op.device).or_default().push(op.device_seq);
    }
    seqs.values().all(|seqs| seqs.iter().copied().eq(1..=seqs.len() as u64))
}

/// The tables equal what the register materializes to (§7.4): canonical tags with their numbers,
/// expenses with their canonical links, synced settings and rates.
fn tables_match_register(conn: &rusqlite::Connection) -> Result<(), String> {
    let rows = register_rows(conn);
    let payloads: Vec<Payload> = rows.iter().map(|row| Payload::parse_stored(&row.4).unwrap()).collect();
    let live =
        |kind: sync::kind::EntityKind| payloads.iter().filter(move |row| row.kind == kind && !row.is_tombstone());
    let entries: Vec<sync::tags::TagEntry> = live(sync::kind::EntityKind::Tag)
        .map(|row| sync::tags::TagEntry {
            id: row.id,
            number: row.integer("number").unwrap(),
            name: row.text("name").unwrap().to_string(),
            created_at: row.text("created_at").unwrap().to_string(),
        })
        .collect();
    let resolution = sync::tags::resolve(&entries);
    let mut expected_tags: Vec<String> = resolution
        .numbers
        .iter()
        .map(|(id, number)| {
            let row = payloads.iter().find(|row| row.id == *id).unwrap();
            format!("{id} {number} {}", row.text("name").unwrap())
        })
        .collect();
    expected_tags.sort();
    let mut statement = conn.prepare("SELECT uuid || ' ' || id || ' ' || name FROM tags ORDER BY 1").unwrap();
    let tags: Vec<String> = statement.query_map([], |row| row.get(0)).unwrap().collect::<Result<_, _>>().unwrap();
    if tags != expected_tags {
        return Err(format!("tags {tags:?} != {expected_tags:?}"));
    }
    let mut expected_expenses: Vec<String> = live(sync::kind::EntityKind::Expense)
        .map(|row| {
            let mut links: Vec<String> = row.state.as_ref().unwrap()["tags"]
                .as_array()
                .unwrap()
                .iter()
                .filter_map(|tag| sync::ids::parse_canonical(tag.as_str().unwrap()))
                .filter_map(|tag| resolution.canonical.get(&tag).copied())
                .filter(|tag| resolution.numbers.contains_key(tag))
                .map(|tag| tag.to_string())
                .collect();
            links.sort();
            links.dedup();
            format!(
                "{} {} {} {}",
                row.id,
                row.integer("amount_minor").unwrap(),
                row.text("notes").unwrap(),
                links.join(",")
            )
        })
        .collect();
    expected_expenses.sort();
    let mut statement = conn
        .prepare(
            "SELECT e.uuid || ' ' || e.amount_minor || ' ' || e.notes || ' ' || COALESCE((SELECT group_concat(uuid, ',')
             FROM (SELECT t.uuid FROM expense_tags l JOIN tags t ON t.id = l.tag_id WHERE l.expense_id = e.id
                   ORDER BY t.uuid)), '') FROM expenses e ORDER BY 1",
        )
        .unwrap();
    let expenses: Vec<String> = statement.query_map([], |row| row.get(0)).unwrap().collect::<Result<_, _>>().unwrap();
    if expenses != expected_expenses {
        return Err(format!("expenses {expenses:?} != {expected_expenses:?}"));
    }
    let mut expected_settings: Vec<String> = live(sync::kind::EntityKind::Setting)
        .map(|row| format!("{} {}", row.text("key").unwrap(), row.text("value").unwrap()))
        .collect();
    expected_settings.sort();
    let mut statement = conn
        .prepare(
            "SELECT key || ' ' || value FROM app_state WHERE key NOT IN ('akon-money:home-last-page:v1',
             'akon-money:history-last-page:v1', 'akon-money:dynamic-color:v1') ORDER BY 1",
        )
        .unwrap();
    let settings: Vec<String> = statement.query_map([], |row| row.get(0)).unwrap().collect::<Result<_, _>>().unwrap();
    if settings != expected_settings {
        return Err(format!("settings {settings:?} != {expected_settings:?}"));
    }
    Ok(())
}

/// A local write the generator made invalid (a taken name or number, a missing rate) is refused
/// as the app would refuse it; anything else is a failure.
fn local<T>(result: Result<T, StoreError>) {
    match result {
        Ok(_) | Err(StoreError::Validation(_) | StoreError::NotFound) => {}
        Err(other) => panic!("local write failed: {other:?}"),
    }
}

fn cases() -> u32 {
    std::env::var(CASES_ENV).ok().and_then(|value| value.parse().ok()).unwrap_or(SYNC_PROPTEST_CASES)
}

proptest! {
    #![proptest_config(Config { cases: cases(), ..Config::default() })]

    #[test]
    fn every_device_converges_on_the_last_writer_of_every_entity((count, actions) in scenario()) {
        let mut sim = Sim::new(count);
        for (step, action) in actions.iter().enumerate() {
            sim.run(step, action);
        }
        sim.quiesce(actions.len());

        let first = logical_state(&sim.devices[0].conn);
        let register = register_rows(&sim.devices[0].conn);
        for device in &sim.devices[1..] {
            prop_assert_eq!(&logical_state(&device.conn), &first);
            prop_assert_eq!(&register_rows(&device.conn), &register);
        }
        let reference = sim.reference();
        let keys: Vec<Key> = register.iter().map(|row| (row.0.clone(), row.1.clone())).collect();
        prop_assert_eq!(reference.keys().cloned().collect::<Vec<_>>(), keys);
        for (kind, id, hlc, _, payload) in &register {
            let (expected_hlc, expected) = &reference[&(kind.clone(), id.clone())];
            prop_assert_eq!(expected_hlc, hlc);
            prop_assert_eq!(expected, &serde_json::from_str::<Value>(payload).unwrap());
        }
        let lost = sim.lost_edits(&register);
        prop_assert!(lost.is_empty(), "committed local edits lost: {:?}", lost);
        prop_assert!(device_seqs_are_dense(&sim.server), "a device_seq sequence has a gap");
        for device in &sim.devices {
            let checked = tables_match_register(&device.conn);
            prop_assert!(checked.is_ok(), "{:?}", checked);
        }
        let fresh = Device::join(&sim.server, fresh_id(&mut sim.next_id), sim.at(actions.len() + QUIESCENCE_ROUNDS + 2, 0));
        prop_assert_eq!(&logical_state(&fresh.conn), &first, "snapshot plus tail equals full replay");
        if let Some((_, snapshot)) = &sim.server.snapshot {
            let text = sync::snapshot::encode(snapshot);
            prop_assert!(!sync::constants::DEVICE_ONLY_KEYS.iter().any(|key| text.contains(key)));
        }
    }
}
