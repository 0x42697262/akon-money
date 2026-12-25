#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use std::collections::BTreeMap;

use chrono::{DateTime, Duration, Utc};
use proptest::prelude::*;
use proptest::test_runner::Config;
use store::error::StoreError;
use store::models::{NewExpense, NewTag, RateInput, RateSource};
use support::sim::{logical_state, register_rows, zone, Device, Refusal, Server, SyncFailure};
use support::{mem, now};
use sync::envelope::{PlaintextTestSealer, Sealer};
use sync::error::SyncError;
use sync::hlc::Hlc;
use sync::merge::Register;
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

struct Sim {
    server: Server,
    devices: Vec<Device>,
    offsets: Vec<i64>,
    rejoin: Vec<bool>,
    last_clock: BTreeMap<Uuid, Hlc>,
    initial: Vec<Payload>,
    next_id: u128,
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
        let initial = server
            .snapshot
            .as_ref()
            .unwrap()
            .1
            .entities
            .iter()
            .map(|entity| Payload::parse_stored(&entity.payload.to_string()).unwrap())
            .collect();
        let mut devices = vec![first];
        for _ in 1..count {
            devices.push(Device::join(&server, fresh_id(&mut next_id), now()));
        }
        Self {
            server,
            devices,
            offsets: vec![0; count],
            rejoin: vec![false; count],
            last_clock: BTreeMap::new(),
            initial,
            next_id,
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

    fn reference(&self) -> Register {
        let mut register = Register::default();
        for payload in &self.initial {
            register.apply(payload.clone());
        }
        for snapshot in &self.server.snapshots {
            for entity in &snapshot.entities {
                register.apply(Payload::parse_stored(&entity.payload.to_string()).unwrap());
            }
        }
        for op in &self.server.history {
            let (_, body) = PlaintextTestSealer.open(&op.envelope).unwrap();
            let json = std::str::from_utf8(sync::padding::unpad(&body).unwrap()).unwrap();
            assert!(
                !sync::constants::DEVICE_ONLY_KEYS.iter().any(|key| json.contains(key)),
                "a device-only key in an envelope"
            );
            register.apply(Payload::parse_stored(json).unwrap());
        }
        register
    }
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
        prop_assert_eq!(reference.len(), register.len());
        for (kind, id, hlc, _, payload) in &register {
            let kind = sync::kind::EntityKind::parse(kind).unwrap();
            let expected = reference.get(kind, sync::ids::parse_canonical(id).unwrap()).unwrap();
            prop_assert_eq!(&expected.hlc.text(), hlc);
            prop_assert_eq!(&expected.to_json(), payload);
        }
        if let Some((_, snapshot)) = &sim.server.snapshot {
            let text = sync::snapshot::encode(snapshot);
            prop_assert!(!sync::constants::DEVICE_ONLY_KEYS.iter().any(|key| text.contains(key)));
        }
    }
}
