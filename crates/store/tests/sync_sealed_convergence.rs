//! The convergence property over the sealed path (gate B round 1, L3): devices that sync only
//! through XChaCha20-Poly1305 envelopes, encrypted snapshots and the rollback marks, through
//! edits, syncs, rotations, server rollbacks followed by an honest reset, and re-joins. No honest
//! step may ever report a tamper check, and after quiescence every device holds the same data.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

mod sealed_support;
mod support;

use proptest::prelude::*;
use sealed_support::{Failure, Keyring, SealedDevice};
use store::models::NewExpense;
use support::sim::{logical_state, Refusal, Server};
use support::{later, mem, now, DEVICE_A, DEVICE_B, DEVICE_C};
use sync::error::SyncError;
use sync::Uuid;

/// Cases per run in CI; more locally through `AKON_SYNC_PROPTEST_CASES` (§17).
const SEALED_PROPTEST_CASES: u32 = 24;
const CASES_ENV: &str = "AKON_SYNC_PROPTEST_CASES";

#[derive(Debug, Clone)]
enum Action {
    Edit { device: usize, amount: u64 },
    Sync { device: usize },
    Checkpoint,
    RollbackAndReset { device: usize },
    Rotate { device: usize },
}

fn action() -> impl Strategy<Value = Action> {
    prop_oneof![
        4 => (0..3usize, 1..10_000u64).prop_map(|(device, amount)| Action::Edit { device, amount }),
        4 => (0..3usize).prop_map(|device| Action::Sync { device }),
        1 => Just(Action::Checkpoint),
        1 => (0..3usize).prop_map(|device| Action::RollbackAndReset { device }),
        1 => (0..3usize).prop_map(|device| Action::Rotate { device }),
    ]
}

struct World {
    server: Server,
    keyring: Keyring,
    devices: Vec<SealedDevice>,
    checkpoint: Option<Server>,
    next_id: u128,
    step: i64,
}

impl World {
    fn fresh_id(&mut self) -> Uuid {
        self.next_id += 1;
        Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0001_0000 + self.next_id)
    }

    /// The device §14.5 offers the reset on: the one with the highest marks (epoch, then head).
    fn most_advanced(&self) -> usize {
        (0..self.devices.len())
            .max_by_key(|index| (self.devices[*index].marks.key_epoch, self.devices[*index].marks.head_seq))
            .unwrap_or_default()
    }

    fn ids(&self) -> Vec<Uuid> {
        self.devices.iter().map(|device| device.id).collect()
    }

    /// One honest sync: a revoked device or one behind the account's epoch re-joins first.
    fn sync(&mut self, index: usize) -> Result<(), String> {
        self.step += 1;
        let at = later(self.step);
        for _ in 0..2 {
            let result = self.devices[index].sync(&mut self.server, &self.keyring, at);
            match result {
                Ok(()) => return Ok(()),
                Err(Failure::Server(Refusal::DeviceRevoked | Refusal::KeyEpochStale))
                | Err(Failure::Store(store::error::StoreError::Sync(SyncError::KeyEpochChanged))) => {
                    let new_id = self.fresh_id();
                    self.devices[index]
                        .rejoin(&self.server, new_id, &self.keyring, at)
                        .map_err(|failure| format!("re-join: {failure:?}"))?;
                }
                Err(other) => return Err(format!("device {index} sync: {other:?}")),
            }
        }
        Err(format!("device {index} could not sync after a re-join"))
    }

    fn apply(&mut self, action: &Action) -> Result<(), String> {
        self.step += 1;
        let at = later(self.step);
        let count = self.devices.len();
        match *action {
            Action::Edit { device, amount } => {
                let expense = NewExpense {
                    amount_minor: amount,
                    spent_at: "2026-07-07T12:00:00+08:00".into(),
                    ..Default::default()
                };
                store::write::expenses::create(&mut self.devices[device % count].conn, &expense, at).unwrap();
                Ok(())
            }
            Action::Sync { device } => self.sync(device % count),
            Action::Checkpoint => {
                self.checkpoint = Some(self.server.clone());
                Ok(())
            }
            Action::RollbackAndReset { device } => {
                let Some(restored) = self.checkpoint.take() else {
                    return Ok(());
                };
                self.server = restored;
                let new_id = self.fresh_id();
                let ids = self.ids();
                let _ = device;
                let device = self.most_advanced();
                self.devices[device]
                    .reset(&mut self.server, new_id, &ids, &mut self.keyring, at)
                    .map_err(|failure| format!("reset: {failure:?}"))
            }
            Action::Rotate { device } => {
                self.sync(device % count)?;
                let ids = self.ids();
                self.devices[device % count]
                    .rotate(&mut self.server, &ids, &mut self.keyring, at)
                    .map_err(|failure| format!("rotate: {failure:?}"))
            }
        }
    }
}

fn run(device_count: usize, actions: &[Action]) -> Result<(), String> {
    let mut server = Server::default();
    let mut keyring = Keyring::default();
    let first = SealedDevice::sign_up(&mut server, mem(), DEVICE_A, &mut keyring, now());
    let mut devices = vec![first];
    for id in [DEVICE_B, DEVICE_C].into_iter().take(device_count - 1) {
        devices.push(SealedDevice::join(&server, id, &keyring, now()));
    }
    let mut world = World { server, keyring, devices, checkpoint: None, next_id: 0, step: 0 };
    for action in actions {
        world.apply(action)?;
    }
    for _ in 0..3 {
        for index in 0..world.devices.len() {
            world.sync(index)?;
        }
    }
    let reference = logical_state(&world.devices[0].conn);
    for (index, device) in world.devices.iter().enumerate().skip(1) {
        if logical_state(&device.conn) != reference {
            return Err(format!("device {index} diverged"));
        }
    }
    Ok(())
}

fn cases() -> u32 {
    std::env::var(CASES_ENV).ok().and_then(|value| value.parse().ok()).unwrap_or(SEALED_PROPTEST_CASES)
}

proptest! {
    #![proptest_config(ProptestConfig { cases: cases(), failure_persistence: None, ..ProptestConfig::default() })]

    #[test]
    fn sealed_devices_converge_and_never_report_a_tamper_on_honest_steps(
        device_count in 2..=3usize,
        actions in proptest::collection::vec(action(), 1..30),
    ) {
        prop_assert_eq!(run(device_count, &actions), Ok(()));
    }
}

#[test]
fn a_rollback_and_reset_in_the_middle_of_work_converges() {
    let actions = [
        Action::Edit { device: 0, amount: 100 },
        Action::Sync { device: 0 },
        Action::Checkpoint,
        Action::Edit { device: 1, amount: 200 },
        Action::Sync { device: 1 },
        Action::Sync { device: 0 },
        Action::Edit { device: 0, amount: 300 },
        Action::Sync { device: 0 },
        Action::RollbackAndReset { device: 0 },
        Action::Edit { device: 1, amount: 400 },
        Action::Sync { device: 1 },
        Action::Rotate { device: 1 },
        Action::Sync { device: 0 },
    ];
    assert_eq!(run(2, &actions), Ok(()));
}

/// A reset from a device that never saw the newest epoch (against §14.5's advice to reset from the
/// device with the highest marks) reuses an epoch number the newest device already saw; that device
/// then reports Rollback, which is never a dead end: its own reset brings everyone back (§21 L1).
#[test]
fn a_reset_from_a_lagging_device_makes_the_newest_device_reset_again_and_then_everyone_converges() {
    let mut server = Server::default();
    let mut keyring = Keyring::default();
    let mut phone = SealedDevice::sign_up(&mut server, mem(), DEVICE_A, &mut keyring, now());
    let mut tablet = SealedDevice::join(&server, DEVICE_B, &keyring, now());
    let restore_point = server.clone();
    let expense = NewExpense { amount_minor: 100, spent_at: "2026-07-07T12:00:00+08:00".into(), ..Default::default() };
    store::write::expenses::create(&mut phone.conn, &expense, later(1)).unwrap();
    phone.rotate(&mut server, &[DEVICE_A, DEVICE_B], &mut keyring, later(2)).unwrap();
    server = restore_point;
    let tablet_after = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0002_0001);
    tablet.reset(&mut server, tablet_after, &[DEVICE_A, DEVICE_B], &mut keyring, later(3)).unwrap();
    let phone_after = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0002_0002);
    let refused = phone.rejoin(&server, phone_after, &keyring, later(4)).unwrap_err();
    assert_eq!(refused.sync_error(), Some(SyncError::TamperSuspected { check: sync::error::TamperCheck::Rollback }));
    let phone_reset = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0002_0003);
    phone.reset(&mut server, phone_reset, &[tablet_after, phone_after], &mut keyring, later(5)).unwrap();
    assert_eq!(phone.epoch(), 3, "max(server epoch, its own epoch mark) + 1");
    let tablet_again = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0002_0004);
    tablet.rejoin(&server, tablet_again, &keyring, later(6)).unwrap();
    tablet.sync(&mut server, &keyring, later(7)).unwrap();
    phone.sync(&mut server, &keyring, later(8)).unwrap();
    tablet.sync(&mut server, &keyring, later(9)).unwrap();
    assert_eq!(logical_state(&tablet.conn), logical_state(&phone.conn));
}
