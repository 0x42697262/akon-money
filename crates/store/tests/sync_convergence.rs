#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use std::collections::BTreeMap;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Mutex;

use chrono::{DateTime, Duration, Utc};
use proptest::prelude::*;
use proptest::test_runner::{Config, FileFailurePersistence};
use serde_json::Value;
use store::error::StoreError;
use store::models::{NewExpense, NewTag, RateInput, RateSource};
use support::sim::{logical_state, register_rows, zone, Device, Event, Refusal, Server, Stored, SyncFailure};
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
const MAX_DEVICES: usize = 5;
const QUIESCENCE_ROUNDS: usize = 12;
const SECONDS_PER_STEP: i64 = 10;
const STATS_ENV: &str = "AKON_SYNC_PROPTEST_STATS";
/// The writer of held ops: a newer app on an honest device, so it takes a fresh id in every epoch
/// (as a re-join would) and never reuses a seq a rolled-back server forgot.
const PHANTOM: Uuid = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0000_0f00);
const MAX_BACKUPS: usize = 6;

/// How many far-future ledger edits the lost-edit oracle saw, and how many it exempted.
#[derive(Debug, Default)]
struct Exempted {
    far_future: usize,
    clamped: usize,
}

static LEDGER_EDITS: AtomicUsize = AtomicUsize::new(0);
static EXEMPTED_FAR_FUTURE: AtomicUsize = AtomicUsize::new(0);
static EXEMPTED_CLAMPED: AtomicUsize = AtomicUsize::new(0);
/// The writer of far-future states (a stolen device), with a fresh id per epoch.
const THIEF: Uuid = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0000_0e00);
const THIEF_AHEAD_MS: u64 = 50 * 60 * 1_000;
/// A reset runs only from a device that holds at least what the restored server holds (the
/// device with the highest head mark, §14.5).
/// Clock offsets that land two devices on the same wall second (device-id tiebreaks) and offsets
/// beyond `MAX_CLOCK_DRIFT_MS` (300 s) both ways.
const CLOCK_OFFSETS: [i64; 11] = [-20, -10, 0, 10, 20, 30, -400, 400, 900, 1_800, -1_800];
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
    ClockJump { device: usize, offset: usize },
    Revoke { device: usize },
    Rejoin { device: usize },
    RepeatPage { device: usize },
    ReorderPage { device: usize },
    Held { kind: usize },
    Restore { device: usize, from: usize },
    Reset { device: usize, back: usize },
    IdentityLost { device: usize },
    TiedEdits { device: usize, other: usize, key: usize },
    LostAckThenCompaction { device: usize, other: usize },
    ClampedForeignThenFastRejoin { device: usize, other: usize, ran_ahead: bool, edit_after: bool },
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
        3 => device.clone().prop_map(|device| Action::Compact { device }),
        1 => device.clone().prop_map(|device| Action::Rotate { device }),
        1 => device.clone().prop_map(|device| Action::LoseResponse { device }),
        1 => device.clone().prop_map(|device| Action::DeliverTwice { device }),
        3 => (device.clone(), 0..CLOCK_OFFSETS.len()).prop_map(|(device, offset)| Action::ClockJump { device, offset }),
        1 => device.clone().prop_map(|device| Action::Revoke { device }),
        2 => device.clone().prop_map(|device| Action::Rejoin { device }),
        2 => device.clone().prop_map(|device| Action::RepeatPage { device }),
        2 => device.clone().prop_map(|device| Action::ReorderPage { device }),
        2 => (0..3usize).prop_map(|kind| Action::Held { kind }),
        1 => (device.clone(), 0..devices).prop_map(|(device, from)| Action::Restore { device, from }),
        1 => (device.clone(), 0..MAX_BACKUPS).prop_map(|(device, back)| Action::Reset { device, back }),
        1 => device.clone().prop_map(|device| Action::IdentityLost { device }),
        3 => (device.clone(), device.clone(), 0..SETTINGS.len()).prop_map(|(device, other, key)| Action::TiedEdits { device, other, key }),
        2 => (device.clone(), device.clone()).prop_map(|(device, other)| Action::LostAckThenCompaction { device, other }),
        3 => (device.clone(), device, any::<bool>(), any::<bool>()).prop_map(|(device, other, ran_ahead, edit_after)| {
            Action::ClampedForeignThenFastRejoin { device, other, ran_ahead, edit_after }
        }),
    ]
}

fn scenario() -> impl Strategy<Value = (usize, Vec<Action>, u64)> {
    (2..=MAX_DEVICES).prop_flat_map(|devices| {
        (Just(devices), proptest::collection::vec(action(devices), 1..MAX_ACTIONS), any::<u64>())
    })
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
    backups: Vec<Server>,
    clamped_foreign: Vec<(Key, u64, u16)>,
    rotations_ms: Vec<u64>,
    forgotten: Vec<Event>,
    events: BTreeMap<&'static str, usize>,
    scratch: std::path::PathBuf,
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
            backups: Vec::new(),
            clamped_foreign: Vec::new(),
            rotations_ms: Vec::new(),
            forgotten: Vec::new(),
            events: BTreeMap::new(),
            scratch: support::scratch_dir(&format!("convergence-{next_id}-{count}")),
        }
    }

    fn note(&mut self, event: &'static str) {
        *self.events.entry(event).or_default() += 1;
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
            Err(SyncFailure::Store(StoreError::Sync(SyncError::TamperSuspected {
                check: sync::error::TamperCheck::SeqGap,
            }))) => self.note("reordered page reported as SeqGap"),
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
            | Action::ClockJump { device, .. }
            | Action::Revoke { device }
            | Action::Rejoin { device }
            | Action::RepeatPage { device }
            | Action::ReorderPage { device }
            | Action::Restore { device, .. }
            | Action::Reset { device, .. }
            | Action::IdentityLost { device }
            | Action::TiedEdits { device, .. }
            | Action::LostAckThenCompaction { device, .. }
            | Action::ClampedForeignThenFastRejoin { device, .. } => *device,
            Action::Held { .. } => 0,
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
                if !self.rejoin[device] {
                    self.backups.push(self.server.clone());
                    if self.backups.len() > MAX_BACKUPS {
                        self.backups.remove(0);
                    }
                    let result = self.devices[device].push(&mut self.server, at);
                    self.handle(device, result);
                }
            }
            Action::Pull { page, .. } => {
                if !self.rejoin[device] {
                    let result = self.devices[device].pull(&self.server, *page, at);
                    self.handle(device, result);
                }
            }
            Action::Compact { .. } => {
                if !self.rejoin[device] {
                    let result = self.devices[device].pull(&self.server, support::sim::PAGE, at);
                    self.handle(device, result);
                }
                let up_to_date = self.devices[device].pulled_seq() == self.server.head() && !self.rejoin[device];
                if up_to_date {
                    match self.devices[device].compact(&mut self.server) {
                        Ok(()) => self.note("compaction committed"),
                        Err(SyncFailure::Server(Refusal::SnapshotConflict | Refusal::KeyEpochStale)) => {}
                        Err(other) => panic!("compaction failed: {other:?}"),
                    }
                }
            }
            Action::Rotate { .. } => {
                let epoch = store::sync::account::load(&self.devices[device].conn).unwrap().unwrap().key_epoch;
                if epoch != self.server.epoch() || self.server.revoked.contains(&self.devices[device].id) {
                    self.rejoin[device] = true;
                } else if !self.rejoin[device] && self.clock_trusted(device) {
                    let ids: Vec<Uuid> = self.devices.iter().map(|device| device.id).collect();
                    let result = self.devices[device].rotate(&mut self.server, &ids, at);
                    if result.is_ok() {
                        self.rotations_ms.push(Self::real_ms(step));
                    }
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
            Action::ClockJump { offset, .. } => {
                self.offsets[device] = CLOCK_OFFSETS[*offset];
                if CLOCK_OFFSETS[*offset].unsigned_abs() * 1_000 > sync::constants::MAX_CLOCK_DRIFT_MS {
                    self.note("clock beyond the drift");
                }
            }
            Action::Revoke { .. } => {
                let id = self.devices[device].id;
                let live = self.devices.iter().filter(|other| !self.server.revoked.contains(&other.id)).count();
                if live > 1 && !self.server.revoked.contains(&id) {
                    self.server.revoked.push(id);
                    for other in &mut self.devices {
                        other.revoked.push(id);
                    }
                    self.note("one device revoked");
                }
            }
            Action::Rejoin { .. } => self.rejoin_now(device, at),
            Action::RepeatPage { .. } => {
                let pulled = self.devices[device].pulled_seq();
                let page: Vec<Stored> =
                    self.server.log.iter().filter(|op| op.seq + 2 > pulled && op.seq <= pulled + 2).cloned().collect();
                let current = !self.server.revoked.contains(&self.devices[device].id);
                if current
                    && !self.rejoin[device]
                    && pulled >= self.server.base_seq
                    && page.iter().any(|op| op.seq <= pulled)
                {
                    let at_head = page.last().is_some_and(|op| op.seq == self.server.head());
                    let result = self.devices[device].apply(&page, at_head, at);
                    self.handle(device, result);
                    self.note("repeated page absorbed");
                }
            }
            Action::ReorderPage { .. } => {
                let pulled = self.devices[device].pulled_seq();
                let mut page: Vec<Stored> =
                    self.server.log.iter().filter(|op| op.seq > pulled).take(2).cloned().collect();
                let current = !self.server.revoked.contains(&self.devices[device].id);
                if current && !self.rejoin[device] && pulled >= self.server.base_seq && page.len() == 2 {
                    page.reverse();
                    let result = self.devices[device].apply(&page, false, at);
                    self.handle(device, result);
                }
            }
            Action::Held { kind } => self.held(*kind, step),
            Action::Restore { from, .. } => {
                let path = self.scratch.join(format!("backup-{step}.db"));
                store::read::backup::snapshot_to_file(&self.devices[*from].conn, path.to_str().unwrap()).unwrap();
                local(store::write::backup::restore_from_file(
                    &mut self.devices[device].conn,
                    path.to_str().unwrap(),
                    at,
                ));
                std::fs::remove_file(&path).unwrap();
                self.note("restore while signed in");
            }
            Action::Reset { back, .. } => {
                let pulled = self.devices[device].pulled_seq();
                let epoch = store::sync::account::load(&self.devices[device].conn).unwrap().unwrap().key_epoch;
                let usable: Vec<Server> = self
                    .backups
                    .iter()
                    .filter(|backup| backup.head() <= pulled && backup.epoch() <= epoch)
                    .cloned()
                    .collect();
                let current = epoch == self.server.epoch() && !self.server.revoked.contains(&self.devices[device].id);
                if !usable.is_empty() && !self.rejoin[device] && current && self.clock_trusted(device) {
                    self.forgotten.extend(self.server.events.iter().cloned());
                    self.server = usable[*back % usable.len()].clone();
                    let ids: Vec<Uuid> = self.devices.iter().map(|device| device.id).collect();
                    let id = fresh_id(&mut self.next_id);
                    let result = self.devices[device].reset(&mut self.server, id, &ids, at);
                    if result.is_ok() {
                        self.rotations_ms.push(Self::real_ms(step));
                    }
                    self.handle(device, result);
                    self.note("server rollback and reset");
                }
            }
            Action::IdentityLost { .. } => {
                self.rejoin[device] = true;
                self.note("identity file lost");
            }
            Action::TiedEdits { other, key, .. } => self.tied_edits(device, *other, *key),
            Action::ClampedForeignThenFastRejoin { other, ran_ahead, edit_after, .. } => {
                self.clamped_foreign_then_fast_rejoin(step, device, *other, *ran_ahead, *edit_after)
            }
            Action::LostAckThenCompaction { other, .. } => {
                self.run(step, &Action::LoseResponse { device });
                self.run(step, &Action::Compact { device: *other });
                self.run(step, &Action::Push { device });
            }
        }
        self.check_clock(device);
        self.collect_ledger(device, step);
    }

    /// A rotation or a reset clamps everything above the device's `now` + drift, so it needs a
    /// device clock that is not behind (spec question: phase 4/5 checks it against the server's time
    /// first). A clock ahead is allowed.
    fn clock_trusted(&self, device: usize) -> bool {
        self.offsets[device] * 1_000 >= -(sync::constants::MAX_CLOCK_DRIFT_MS as i64)
    }

    /// Two devices write one setting at the same millisecond with counter 0, so only the device-id
    /// tiebreak orders them (§3, §7.2).
    fn tied_edits(&mut self, device: usize, other: usize, key: usize) {
        if device == other {
            return;
        }
        let clock = |sim: &Self, index: usize| {
            store::sync::account::load(&sim.devices[index].conn).unwrap().unwrap().hlc_last.ms()
        };
        let ms = clock(self, device).max(clock(self, other)) + 1_000;
        let at = DateTime::<Utc>::from_timestamp_millis(i64::try_from(ms).unwrap()).unwrap();
        let (name, values) = SETTINGS[key];
        local(store::write::app_state::put(&mut self.devices[device].conn, name, values[0], at));
        local(store::write::app_state::put(&mut self.devices[other].conn, name, values[1], at));
        self.check_clock(other);
        self.note("tied edits ordered by the device id");
    }

    fn current(&self, device: usize) -> bool {
        let epoch = store::sync::account::load(&self.devices[device].conn).unwrap().unwrap().key_epoch;
        !self.rejoin[device] && epoch == self.server.epoch() && !self.server.revoked.contains(&self.devices[device].id)
    }

    /// §14.3: a foreign far-future state a rotation clamped must stay clamped. A device whose own
    /// clock once ran a day ahead receives a thief's state stamped 50 minutes ahead; another
    /// device rotates (the clamp), then the first one re-joins.
    fn clamped_foreign_then_fast_rejoin(
        &mut self,
        step: usize,
        device: usize,
        other: usize,
        ran_ahead: bool,
        edit_after: bool,
    ) {
        if device == other || !self.current(device) || !self.current(other) || !self.clock_trusted(other) {
            return;
        }
        if ran_ahead {
            let a_day_ahead = self.at(step, device) + Duration::days(1);
            local(store::write::app_state::put(
                &mut self.devices[device].conn,
                "akon-money:week-start:v1",
                "monday",
                a_day_ahead,
            ));
            self.check_clock(device);
        }
        let thief = Uuid::from_u128(THIEF.as_u128() + u128::from(self.server.epoch()));
        let stamp_ms = Self::real_ms(step) + THIEF_AHEAD_MS;
        let key = "akon-money:theme-mode:v1";
        let id = sync::ids::setting_id(key).to_string();
        let hlc = sync::hlc::Hlc::new(stamp_ms, 0, thief).unwrap().text();
        let payload = serde_json::json!({"kind": "setting", "id": id, "hlc": hlc, "deleted": false,
            "state": {"key": key, "version": 1, "value": "thief", "updated_at": "2026-11-14T03:04:05+00:00"}});
        let device_seq = self.server.last_device_seq.get(&thief).copied().unwrap_or_default() + 1;
        let header = sync::envelope::OpHeader {
            format_version: 1,
            account_id: support::ACCOUNT,
            op_id: Uuid::from_u128(0x7e1f_0000_0000_4000_8000_0000_0000_0000 + step as u128),
            device_id: thief,
            device_seq,
            key_epoch: self.server.epoch(),
        };
        let body = sync::padding::pad(payload.to_string().as_bytes()).unwrap();
        let envelope = PlaintextTestSealer.seal(&header, &body).unwrap();
        self.server.append(self.server.head(), &[envelope]).unwrap();
        let at = self.at(step, device);
        let result = self.devices[device].pull(&self.server, support::sim::PAGE, at);
        self.handle(device, result);
        if edit_after {
            local(store::write::app_state::put(&mut self.devices[device].conn, key, "light", at));
            self.note("a local edit bumped above a thief's far-future state");
        }
        let rotation_at = self.at(step, other);
        let ids: Vec<Uuid> = self.devices.iter().map(|device| device.id).collect();
        let result = self.devices[other].rotate(&mut self.server, &ids, rotation_at);
        let rotated = result.is_ok();
        if rotated {
            self.rotations_ms.push(Self::real_ms(step));
        }
        self.handle(other, result);
        let rotation_ms = u64::try_from(rotation_at.timestamp_millis()).unwrap();
        if rotated && !edit_after && stamp_ms > rotation_ms + sync::constants::MAX_CLOCK_DRIFT_MS {
            self.clamped_foreign.push((("setting".to_string(), id), stamp_ms, 0));
            self.note("a clamped foreign state, then a re-join by a device whose clock ran ahead");
        }
        self.rejoin[device] = true;
        self.rejoin_now(device, at);
        self.collect_ledger(other, step);
    }

    /// No foreign state a rotation clamped came back with its original stamp.
    fn unclamped(&self, register: &[(String, String, String, i64, String)]) -> Vec<String> {
        let finals: BTreeMap<Key, String> =
            register.iter().map(|(kind, id, hlc, _, _)| ((kind.clone(), id.clone()), hlc.clone())).collect();
        self.clamped_foreign
            .iter()
            .filter(|(key, ms, counter)| {
                finals.get(key).is_some_and(|hlc| {
                    let hlc = Hlc::parse(hlc).unwrap();
                    hlc.ms() == *ms && hlc.counter() == *counter
                })
            })
            .map(|(key, _, _)| format!("{key:?}"))
            .collect()
    }

    fn rejoin_now(&mut self, device: usize, at: DateTime<Utc>) {
        if !self.rejoin[device] {
            return;
        }
        let id = fresh_id(&mut self.next_id);
        let report = self.devices[device].rejoin(&self.server, id, at).unwrap();
        self.rejoin[device] = false;
        if report.kept > 0 {
            self.note("re-join re-pushed an edit");
        }
    }

    /// An op a newer app (deferred), a buggy device (malformed) or a value rule this app does not
    /// have yet (invalid value) wrote.
    fn held(&mut self, kind: usize, step: usize) {
        let phantom = Uuid::from_u128(PHANTOM.as_u128() + u128::from(self.server.epoch()));
        let hlc = sync::hlc::Hlc::new(Self::real_ms(step), 0, phantom).unwrap().text();
        let (format_version, payload) = match kind {
            0 => (
                2,
                serde_json::json!({"kind": "budget", "id": Uuid::from_u128(step as u128 + 1).to_string(), "hlc": hlc,
                                        "deleted": false, "state": {"limit": 1}}),
            ),
            1 => {
                let id = sync::ids::rate_id("XAU", "PHP", "2026-07-07").to_string();
                (
                    1,
                    serde_json::json!({"kind": "rate", "id": id, "hlc": hlc, "deleted": false, "state": {
                    "from_code": "XAU", "to_code": "PHP", "rate_date": "2026-07-07", "rate": "3000", "source": "manual",
                    "fetched_at": "2026-11-14T03:04:05+00:00"}}),
                )
            }
            _ => (
                1,
                serde_json::json!({"kind": "tag", "id": Uuid::from_u128(step as u128 + 1).to_string(),
                                        "hlc": sync::hlc::Hlc::new(1, 0, Uuid::from_u128(7)).unwrap().text(),
                                        "deleted": true, "state": null}),
            ),
        };
        let device_seq = self.server.last_device_seq.get(&phantom).copied().unwrap_or_default() + 1;
        let op_id = Uuid::from_u128(0x0e1d_0000_0000_4000_8000_0000_0000_0000 + step as u128);
        let header = sync::envelope::OpHeader {
            format_version,
            account_id: support::ACCOUNT,
            op_id,
            device_id: phantom,
            device_seq,
            key_epoch: self.server.epoch(),
        };
        let body = sync::padding::pad(payload.to_string().as_bytes()).unwrap();
        let envelope = PlaintextTestSealer.seal(&header, &body).unwrap();
        self.server.append(self.server.head(), &[envelope]).unwrap();
        self.note("held op written");
    }

    fn quiesce(&mut self, step: usize, seed: u64) {
        let mut seed = seed;
        for round in 0..QUIESCENCE_ROUNDS {
            let mut order: Vec<usize> = (0..self.devices.len()).collect();
            for index in (1..order.len()).rev() {
                seed = seed.wrapping_mul(6_364_136_223_846_793_005).wrapping_add(1_442_695_040_888_963_407);
                order.swap(index, (seed >> 33) as usize % (index + 1));
            }
            for device in order {
                let at = self.at(step + round + 1, device);
                self.rejoin_now(device, at);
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

    /// Every state the server ever accepted with its HLC, ops a rollback forgot included (devices saw
    /// them win before the rollback).
    fn accepted_states(&self) -> Vec<(Key, Value, String)> {
        let mut states = Vec::new();
        for event in self.forgotten.iter().chain(&self.server.events) {
            if let Event::Op(op) = event {
                let (_, body) = PlaintextTestSealer.open(&op.envelope).unwrap();
                let Some(json) = sync::padding::unpad(&body) else { continue };
                let Ok(payload) = serde_json::from_slice::<Value>(json) else { continue };
                let (Some(kind), Some(id), Some(hlc)) =
                    (payload["kind"].as_str(), payload["id"].as_str(), payload["hlc"].as_str())
                else {
                    continue;
                };
                states.push(((kind.to_string(), id.to_string()), payload["state"].clone(), hlc.to_string()));
            }
        }
        states
    }

    /// Every edit a device committed is the final winner of its entity, or lost to a later HLC
    /// (§19.1 H properties 3 and 4). The final state counts with the latest HLC it was ever written
    /// or accepted under, since a clamp or a re-push restamps a state without changing it; so an edit
    /// beaten by a thief's far-future state stays beaten after the clamp (§21 D13: a restore undoes
    /// vandalism). The one exemption, pinned by `sync_rejoin::a_far_future_edit_the_rotating_device_
    /// clamped_loses_to_a_later_normal_edit`: a far-future edit may lose to a state some device wrote
    /// after a rotation or reset that came after the edit, because that clamp lowered it on purpose
    /// (§14.5 step 4).
    fn lost_edits(&self, register: &[(String, String, String, i64, String)]) -> (Vec<String>, Exempted) {
        let finals: BTreeMap<Key, (String, Value)> = register
            .iter()
            .map(|(kind, id, hlc, _, payload)| ((kind.clone(), id.clone()), (hlc.clone(), state_of(payload))))
            .collect();
        let accepted = self.accepted_states();
        let mut effective: BTreeMap<Key, String> = BTreeMap::new();
        for (key, (hlc, state)) in &finals {
            let written = self
                .ledger
                .iter()
                .filter(|edit| edit.kind == key.0 && edit.entity == key.1 && edit.state == *state)
                .map(|edit| edit.hlc.clone());
            let pushed = accepted
                .iter()
                .filter(|(accepted_key, accepted_state, _)| accepted_key == key && accepted_state == state)
                .map(|(_, _, hlc)| hlc.clone());
            let original = written.chain(pushed).max();
            effective.insert(key.clone(), original.map_or(hlc.clone(), |original| original.max(hlc.clone())));
        }
        let mut lost = Vec::new();
        let mut exempted = Exempted::default();
        for edit in &self.ledger {
            let edit_ms = Hlc::parse(&edit.hlc).unwrap().ms();
            let key = (edit.kind.clone(), edit.entity.clone());
            let far_future = edit_ms > edit.written_ms + sync::constants::MAX_CLOCK_DRIFT_MS;
            let final_written = finals.get(&key).and_then(|(_, state)| {
                self.ledger
                    .iter()
                    .filter(|other| other.kind == key.0 && other.entity == key.1 && other.state == *state)
                    .map(|other| other.written_ms)
                    .max()
            });
            let clamped_then_overwritten = final_written.is_some_and(|final_ms| {
                self.rotations_ms.iter().any(|rotation| *rotation >= edit.written_ms && *rotation <= final_ms)
            });
            if far_future {
                exempted.far_future += 1;
            }
            match (finals.get(&key), effective.get(&key)) {
                (Some((_, state)), Some(hlc)) if *hlc > edit.hlc || *state == edit.state => {}
                _ if far_future && clamped_then_overwritten => exempted.clamped += 1,
                (other, _) => lost.push(format!("{edit:?} -> final {other:?}")),
            }
        }
        (lost, exempted)
    }
}

impl Sim {
    /// Records which hard cases this run reached, for the frequencies the review asked for.
    fn measure(&mut self, register: &[(String, String, String, i64, String)]) {
        let finals: BTreeMap<Key, (String, Value)> = register
            .iter()
            .map(|(kind, id, hlc, _, payload)| ((kind.clone(), id.clone()), (hlc.clone(), state_of(payload))))
            .collect();
        let written: BTreeMap<(String, String, String), u64> = self
            .ledger
            .iter()
            .map(|edit| ((edit.kind.clone(), edit.entity.clone(), edit.hlc.clone()), edit.written_ms))
            .collect();
        let mut found = Vec::new();
        for edit in &self.ledger {
            let Some((hlc, state)) = finals.get(&(edit.kind.clone(), edit.entity.clone())) else {
                continue;
            };
            let other_device = Hlc::parse(hlc).unwrap().device() != Hlc::parse(&edit.hlc).unwrap().device();
            if *hlc > edit.hlc && *state != edit.state && other_device {
                found.push("an edit lost to another device's later edit");
                if edit.kind == "expense" {
                    found.push("an expense edit lost to another device");
                }
                if state.is_null() != edit.state.is_null() {
                    found.push("a delete against an edit");
                }
                if written
                    .get(&(edit.kind.clone(), edit.entity.clone(), hlc.clone()))
                    .is_some_and(|ms| *ms < edit.written_ms)
                {
                    found.push("a clock skew changed the winner");
                }
            }
        }
        let payloads: Vec<Payload> = register.iter().map(|row| Payload::parse_stored(&row.4).unwrap()).collect();
        let entries: Vec<sync::tags::TagEntry> = payloads
            .iter()
            .filter(|row| row.kind == sync::kind::EntityKind::Tag && !row.is_tombstone())
            .map(|row| sync::tags::TagEntry {
                id: row.id,
                number: row.integer("number").unwrap(),
                name: row.text("name").unwrap().to_string(),
                created_at: row.text("created_at").unwrap().to_string(),
            })
            .collect();
        let resolution = sync::tags::resolve(&entries);
        if resolution.canonical.iter().any(|(id, canonical)| id != canonical) {
            found.push("a tag-name alias");
        }
        if entries.iter().any(|tag| tag.number > TAG_NUMBERS[TAG_NUMBERS.len() - 1]) {
            found.push("a tag renumbered by an op");
        }
        let conn = &self.devices[0].conn;
        if support::count(conn, "SELECT (SELECT COUNT(*) FROM sync_pending) + (SELECT COUNT(*) FROM sync_rejected)") > 0
        {
            found.push("deferred or rejected ops held");
        }
        if self.devices.iter().any(|device| device.snapshot_loads > 0) {
            found.push("a snapshot load (410)");
        }
        if self.devices.iter().any(|device| device.compacted_acks > 0) {
            found.push("a compacted duplicate acknowledged");
        }
        for event in found {
            self.note(event);
        }
    }
}

struct Stats {
    cases: usize,
    reached: BTreeMap<&'static str, usize>,
}

static STATS: Mutex<Stats> = Mutex::new(Stats { cases: 0, reached: BTreeMap::new() });

fn record_stats(events: &BTreeMap<&'static str, usize>) {
    let mut stats = STATS.lock().unwrap();
    stats.cases += 1;
    for event in events.keys() {
        *stats.reached.entry(event).or_default() += 1;
    }
    if std::env::var(STATS_ENV).is_ok() {
        let lines: Vec<String> = stats
            .reached
            .iter()
            .map(|(event, cases)| {
                format!("{event}: {cases}/{} ({:.1}%)", stats.cases, *cases as f64 * 100.0 / stats.cases as f64)
            })
            .collect();
        eprintln!("STATS after {} cases\n{}", stats.cases, lines.join("\n"));
        eprintln!(
            "ledger edits: {}, far-future: {}, lost only to a clamp, then a later write (exempted): {}",
            LEDGER_EDITS.load(Ordering::Relaxed),
            EXEMPTED_FAR_FUTURE.load(Ordering::Relaxed),
            EXEMPTED_CLAMPED.load(Ordering::Relaxed)
        );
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
             'akon-money:history-last-page:v1', 'akon-money:dynamic-color:v1', 'akon-money:sync-schedule:v1', 'akon-money:scan-reader:v1',
                        'akon-money:add-button-style:v1',
                        'akon-money:scan-progress-detail:v1', 'akon-money:scan-review-layout:v1')
             ORDER BY 1",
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
    #![proptest_config(Config {
        cases: cases(),
        failure_persistence: Some(Box::new(FileFailurePersistence::WithSource("regressions"))),
        ..Config::default()
    })]

    #[test]
    fn every_device_converges_on_the_last_writer_of_every_entity((count, actions, seed) in scenario()) {
        let mut sim = Sim::new(count);
        for (step, action) in actions.iter().enumerate() {
            sim.run(step, action);
        }
        sim.quiesce(actions.len(), seed);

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
        let unclamped = sim.unclamped(&register);
        prop_assert!(unclamped.is_empty(), "a clamped foreign state came back unclamped: {:?}", unclamped);
        let (lost, exempted) = sim.lost_edits(&register);
        prop_assert!(lost.is_empty(), "committed local edits lost: {:?}", lost);
        if exempted.far_future > 0 {
            sim.note("far-future edits (the round-2 oracle skipped all of them)");
        }
        if exempted.clamped > 0 {
            sim.note("a far-future edit lost only to a clamp, then a later write (exempted)");
        }
        EXEMPTED_FAR_FUTURE.fetch_add(exempted.far_future, Ordering::Relaxed);
        EXEMPTED_CLAMPED.fetch_add(exempted.clamped, Ordering::Relaxed);
        LEDGER_EDITS.fetch_add(sim.ledger.len(), Ordering::Relaxed);
        prop_assert!(device_seqs_are_dense(&sim.server), "a device_seq sequence has a gap");
        for device in &sim.devices {
            let checked = tables_match_register(&device.conn);
            prop_assert!(checked.is_ok(), "{:?}", checked);
        }
        let fresh = Device::join(&sim.server, fresh_id(&mut sim.next_id), sim.at(actions.len() + QUIESCENCE_ROUNDS + 2, 0));
        prop_assert_eq!(&logical_state(&fresh.conn), &first, "snapshot plus tail equals full replay");
        sim.measure(&register);
        record_stats(&sim.events);
        std::fs::remove_dir_all(&sim.scratch).unwrap();
        if let Some((_, snapshot)) = &sim.server.snapshot {
            let text = sync::snapshot::encode(snapshot);
            prop_assert!(!sync::constants::DEVICE_ONLY_KEYS.iter().any(|key| text.contains(key)));
        }
    }
}
