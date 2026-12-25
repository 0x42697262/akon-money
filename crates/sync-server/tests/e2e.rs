//! §19.3 end to end: the app's real client code (Argon2id OPAQUE, real wraps and DK, the store's
//! sealed entry points over SQLite) on several simulated devices against one server, in memory and
//! over SQLite: convergence, rotation, revocation, recovery, deletion, the server reset after a
//! point-in-time restore, and the daily copy.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

mod support;

use support::{
    assert_converged, backends, mem, Device, Server, LAPTOP_IP, NEW_PASSPHRASE, PASSPHRASE, PHONE_IP, TABLET_IP,
};
use sync::error::{SyncError, TamperCheck};
use sync::wire::{LoginIntent, WireError};
use sync_server::account::{AccountCall, Answer};
use sync_server::backup::{run_alarm, AccountCaller, AccountPart, BackupManifest, CopySink, OpsPart, BACKUP_RETRY_MS};
use sync_server::constants::{MAX_DEVICES, SERVER_BACKUP_INTERVAL_MS};
use sync_server::gateway::Host;
use sync_server::local::block_on;

const ROLLBACK: SyncError = SyncError::TamperSuspected { check: TamperCheck::Rollback };

fn each(test: impl Fn(&Server)) {
    for backend in backends() {
        test(&Server::new(backend));
    }
}

/// Also on the Worker under `wrangler dev` when `AKON_SYNC_WORKER` is set (clock-free cases only).
fn everywhere(test: impl Fn(&Server)) {
    for server in support::servers_everywhere() {
        test(&server);
    }
}

fn signed_up(server: &Server) -> Device {
    let mut conn = mem();
    let expense = store::models::NewExpense {
        amount_minor: 4_200,
        spent_at: "2026-07-01T09:00:00+08:00".into(),
        ..Default::default()
    };
    store::write::expenses::create(&mut conn, &expense, server.at()).unwrap();
    Device::sign_up(server, "juan", conn, PHONE_IP).unwrap().0
}

#[test]
fn three_devices_edit_offline_and_converge() {
    each(|server| {
        let mut phone = signed_up(server);
        let mut tablet = Device::join(server, "juan", PASSPHRASE, TABLET_IP).unwrap();
        let mut laptop = Device::join(server, "juan", PASSPHRASE, LAPTOP_IP).unwrap();
        for round in 0..3u64 {
            phone.spend(server, 100 + round);
            tablet.spend(server, 200 + round);
            laptop.spend(server, 300 + round);
            server.host.advance(1_000);
            tablet.sync(server).unwrap();
            laptop.sync(server).unwrap();
            phone.sync(server).unwrap();
            if round == 1 {
                laptop.compact(server).unwrap();
            }
        }
        for device in [&mut phone, &mut tablet, &mut laptop] {
            device.sync(server).unwrap();
        }
        assert_converged(&[&phone, &tablet, &laptop]);
        assert_eq!(phone.expenses(), 10);
        let late = Device::join(server, "juan", PASSPHRASE, "192.0.2.9").unwrap();
        assert_converged(&[&phone, &late]);
    });
}

#[test]
fn a_rotation_fences_the_old_epoch_and_the_others_re_join_keeping_their_offline_edits() {
    everywhere(|server| {
        let mut phone = signed_up(server);
        let mut tablet = Device::join(server, "juan", PASSPHRASE, TABLET_IP).unwrap();
        tablet.spend(server, 777);
        phone.rotate(server, PASSPHRASE).unwrap();
        assert_eq!(phone.epoch(), 2);
        let pushed = tablet.push(server).unwrap_err();
        assert_eq!(pushed.wire(), Some(&WireError::DeviceRevoked), "the rotation revoked it");
        tablet.rejoin(server, PASSPHRASE).unwrap();
        assert_eq!(tablet.epoch(), 2);
        tablet.sync(server).unwrap();
        phone.sync(server).unwrap();
        assert_converged(&[&phone, &tablet]);
        assert_eq!(phone.expenses(), 2, "the tablet's offline edit survived the re-join");
    });
}

#[test]
fn a_revoked_device_is_refused_and_re_joins() {
    everywhere(|server| {
        let mut phone = signed_up(server);
        let mut tablet = Device::join(server, "juan", PASSPHRASE, TABLET_IP).unwrap();
        phone.revoke(server, PASSPHRASE, tablet.device_id).unwrap();
        tablet.spend(server, 5);
        assert_eq!(tablet.sync(server).unwrap_err().wire(), Some(&WireError::DeviceRevoked));
        tablet.rejoin(server, PASSPHRASE).unwrap();
        tablet.sync(server).unwrap();
        phone.sync(server).unwrap();
        assert_converged(&[&phone, &tablet]);
    });
}

#[test]
fn a_recovery_revokes_every_device_keeps_the_recovery_key_and_the_others_re_join_with_the_new_passphrase() {
    everywhere(|server| {
        let mut conn = mem();
        store::write::expenses::create(
            &mut conn,
            &store::models::NewExpense {
                amount_minor: 1,
                spent_at: "2026-07-01T09:00:00+08:00".into(),
                ..Default::default()
            },
            server.at(),
        )
        .unwrap();
        let (mut phone, recovery_key) = Device::sign_up(server, "juan", conn, PHONE_IP).unwrap();
        let mut tablet = Device::join(server, "juan", PASSPHRASE, TABLET_IP).unwrap();
        let before = tablet.head(server).unwrap().recovery_key;
        phone.spend(server, 9);
        phone.recover(server, &recovery_key.to_written(), NEW_PASSPHRASE).unwrap();
        assert_eq!(tablet.head(server).unwrap_err(), WireError::DeviceRevoked);
        tablet.rejoin(server, NEW_PASSPHRASE).unwrap();
        assert_eq!(tablet.head(server).unwrap().recovery_key, before, "a recovery never replaces the recovery key");
        phone.sync(server).unwrap();
        tablet.sync(server).unwrap();
        assert_converged(&[&phone, &tablet]);
        let old = support::real_login(server, "juan", PASSPHRASE, LoginIntent::SignIn, None, LAPTOP_IP);
        assert_eq!(old.err().and_then(|failure| failure.sync()), Some(SyncError::LoginFailed));
    });
}

#[test]
fn a_login_started_with_the_old_passphrase_cannot_finish_after_a_recovery() {
    everywhere(|server| {
        let (mut phone, recovery_key) = Device::sign_up(server, "juan", mem(), PHONE_IP).unwrap();
        let (login, request) = sync::flows::login_start(PASSPHRASE).unwrap();
        let body = sync::wire::LoginStartRequest {
            account_name: "juan".into(),
            credential_request: sync::wire::Bytes(request),
            intent: LoginIntent::SignIn,
            prior_device_token: None,
        };
        let started: sync::wire::LoginStartResponse =
            support::call(server, &sync::transport::login_start(&body).unwrap(), LAPTOP_IP).unwrap();
        let answer = sync::flows::LoginAnswer {
            credential_response: started.credential_response.0.clone(),
            ksf_version: started.ksf_version,
        };
        let (finalization, _) = login.finish(&answer, &server.key).unwrap();
        phone.recover(server, &recovery_key.to_written(), NEW_PASSPHRASE).unwrap();
        let body = sync::wire::LoginFinishRequest {
            login_id: started.login_id,
            credential_finalization: sync::wire::Bytes(finalization),
            device: support::device_info(support::random_uuid()),
        };
        let finished = support::call::<sync::wire::LoginFinishResponse>(
            server,
            &sync::transport::login_finish(&body).unwrap(),
            LAPTOP_IP,
        );
        assert_eq!(finished.err(), Some(WireError::LoginFailed), "a recovery ends every pending login");
        assert_eq!(phone.devices(server).unwrap().devices.len(), 1);
    });
}

#[test]
fn after_a_point_in_time_restore_to_before_the_latest_rotation_devices_see_a_rollback_and_a_reset_recovers() {
    each(|server| {
        let mut phone = signed_up(server);
        let mut tablet = Device::join(server, "juan", PASSPHRASE, TABLET_IP).unwrap();
        let restore_point = server.host.checkpoint();
        phone.spend(server, 11);
        phone.sync(server).unwrap();
        phone.rotate(server, PASSPHRASE).unwrap();
        tablet.rejoin(server, PASSPHRASE).unwrap();
        tablet.spend(server, 22);
        tablet.sync(server).unwrap();
        server.host.restore(&restore_point);
        let refused = tablet.sync(server).unwrap_err();
        assert!(
            refused.wire() == Some(&WireError::Unauthenticated),
            "the restored server forgot this token: {refused:?}"
        );
        let rejoined = tablet.rejoin(server, PASSPHRASE).unwrap_err();
        assert_eq!(rejoined.sync(), Some(ROLLBACK), "an older epoch than the marks");
        tablet.reset(server, PASSPHRASE, PASSPHRASE, true).unwrap();
        assert_eq!(tablet.epoch(), 3, "max(server epoch 1, epoch mark 2) + 1");
        phone.rejoin(server, PASSPHRASE).unwrap();
        phone.sync(server).unwrap();
        tablet.sync(server).unwrap();
        assert_converged(&[&phone, &tablet]);
        assert_eq!(phone.expenses(), 3, "nothing written after the restore point was lost");
        assert!(tablet.reauth(server, PASSPHRASE).is_ok(), "the resetting device re-authenticates without Rollback");
    });
}

#[test]
fn a_reset_login_works_on_a_restore_from_before_the_resetting_device_existed_and_is_exempt_from_the_device_limit() {
    each(|server| {
        let mut phone = signed_up(server);
        for index in 1..MAX_DEVICES {
            let mut other = Device::join(server, "juan", PASSPHRASE, &format!("192.0.2.{index}")).unwrap();
            other.sync(server).unwrap();
        }
        let restore_point = server.host.checkpoint();
        let other = phone.devices(server).unwrap().devices.iter().find(|row| !row.current).unwrap().device_id;
        phone.revoke(server, PASSPHRASE, other).unwrap();
        let mut tablet = Device::join(server, "juan", PASSPHRASE, TABLET_IP).unwrap();
        tablet.spend(server, 33);
        tablet.sync(server).unwrap();
        phone.rotate(server, PASSPHRASE).unwrap();
        tablet.rejoin(server, PASSPHRASE).unwrap();
        server.host.restore(&restore_point);
        tablet.reset(server, PASSPHRASE, PASSPHRASE, true).unwrap();
        phone.rejoin(server, PASSPHRASE).unwrap();
        phone.sync(server).unwrap();
        tablet.sync(server).unwrap();
        assert_converged(&[&phone, &tablet]);
        assert_eq!(phone.expenses(), 2);
    });
}

#[test]
fn a_reset_after_a_restore_to_before_a_passphrase_change_re_registers_and_the_old_passphrase_stops_working() {
    each(|server| {
        let mut phone = signed_up(server);
        let mut tablet = Device::join(server, "juan", PASSPHRASE, TABLET_IP).unwrap();
        let restore_point = server.host.checkpoint();
        phone.recover_passphrase_change(server, PASSPHRASE, NEW_PASSPHRASE);
        tablet.reauth(server, NEW_PASSPHRASE).unwrap();
        server.host.restore(&restore_point);
        let reused = tablet.reset(server, PASSPHRASE, PASSPHRASE, true).unwrap_err();
        assert_eq!(reused.sync(), Some(SyncError::ResetPassphraseReused), "a retired passphrase never comes back");
        tablet.reset(server, PASSPHRASE, NEW_PASSPHRASE, false).unwrap();
        let old = support::real_login(server, "juan", PASSPHRASE, LoginIntent::SignIn, None, LAPTOP_IP);
        assert_eq!(old.err().and_then(|failure| failure.sync()), Some(SyncError::LoginFailed));
        phone.rejoin(server, NEW_PASSPHRASE).unwrap();
        phone.sync(server).unwrap();
        tablet.sync(server).unwrap();
        assert_converged(&[&phone, &tablet]);
        assert!(tablet.reauth(server, NEW_PASSPHRASE).is_ok(), "no Rollback after the reset");
        assert!(phone.reauth(server, NEW_PASSPHRASE).is_ok());
    });
}

#[test]
fn a_reset_with_the_recovery_key_after_a_restore_to_before_a_passphrase_change_needs_no_old_passphrase() {
    each(|server| {
        let mut conn = mem();
        store::write::expenses::create(
            &mut conn,
            &store::models::NewExpense {
                amount_minor: 7,
                spent_at: "2026-07-01T09:00:00+08:00".into(),
                ..Default::default()
            },
            server.at(),
        )
        .unwrap();
        let (mut phone, recovery_key) = Device::sign_up(server, "juan", conn, PHONE_IP).unwrap();
        let mut tablet = Device::join(server, "juan", PASSPHRASE, TABLET_IP).unwrap();
        let restore_point = server.host.checkpoint();
        phone.recover_passphrase_change(server, PASSPHRASE, NEW_PASSPHRASE);
        tablet.reauth(server, NEW_PASSPHRASE).unwrap();
        server.host.restore(&restore_point);
        let third = "a third passphrase nobody has used before";
        tablet.reset_with_recovery_key(server, &recovery_key.to_written(), third).unwrap();
        let old = support::real_login(server, "juan", PASSPHRASE, LoginIntent::SignIn, None, LAPTOP_IP);
        assert_eq!(old.err().and_then(|failure| failure.sync()), Some(SyncError::LoginFailed));
        assert_eq!(phone.head(server).unwrap_err(), WireError::DeviceRevoked, "the other devices re-join");
        let state = tablet.head(server).unwrap().recovery_key;
        assert_eq!(state.wrap_r_created_by, tablet.device_id, "the reset stored a new W_r for the resetting device");
        phone.rejoin(server, third).unwrap();
        phone.sync(server).unwrap();
        tablet.sync(server).unwrap();
        assert_converged(&[&phone, &tablet]);
        assert!(tablet.reauth(server, third).is_ok(), "no Rollback after the reset");
        assert!(phone.reauth(server, third).is_ok());
        let laptop = Device::join(server, "juan", third, LAPTOP_IP).unwrap();
        assert_converged(&[&phone, &laptop]);
    });
}

#[test]
fn a_commit_during_a_snapshot_download_restarts_it_from_the_current_snapshot() {
    everywhere(|server| {
        let mut phone = signed_up(server);
        phone.spend(server, 2);
        phone.sync(server).unwrap();
        phone.compact(server).unwrap();
        let mut tablet = Device::join(server, "juan", PASSPHRASE, TABLET_IP).unwrap();
        let mut download = sync::transport::SnapshotDownload::new();
        let first = server.send(&download.request(tablet.auth()), TABLET_IP);
        assert_eq!(download.answer(&first), Ok(None));
        phone.spend(server, 3);
        phone.sync(server).unwrap();
        let newer = phone.compact(server).unwrap().snapshot_id;
        let done = loop {
            let answer = server.send(&download.request(tablet.auth()), TABLET_IP);
            if let Some(done) = download.answer(&answer).unwrap() {
                break done;
            }
        };
        assert_eq!((done.current.snapshot_id, download.restarts()), (newer, 1));
        tablet.sync(server).unwrap();
        assert_converged(&[&phone, &tablet]);
    });
}

#[test]
fn after_account_deletion_another_device_keeps_its_data_and_signs_out() {
    everywhere(|server| {
        let mut phone = signed_up(server);
        let mut tablet = Device::join(server, "juan", PASSPHRASE, TABLET_IP).unwrap();
        phone.delete_account(server, PASSPHRASE).unwrap();
        assert_eq!(tablet.sync(server).unwrap_err().wire(), Some(&WireError::AccountDeleted));
        let before = tablet.expenses();
        let dir = std::env::temp_dir().join(format!("akon_sync_server_{}_{}", std::process::id(), tablet.device_id));
        std::fs::create_dir_all(&dir).unwrap();
        let sealer = sync::identity::TestKeystoreSealer { device_key: sync::crypto::SecretKey::from_bytes([7; 32]) };
        let files = store::sync::identity_file::IdentityStore::new(&dir, &sealer);
        store::sync::identity_file::sign_out(&mut tablet.conn, &files).unwrap();
        std::fs::remove_dir_all(&dir).unwrap();
        assert_eq!(tablet.expenses(), before, "\"Keep the data on this device\" keeps every row");
        assert!(store::sync::account::load(&tablet.conn).unwrap().is_none());
    });
}

#[test]
fn the_daily_copy_alarm_writes_every_row_once_a_day_and_nothing_secret() {
    each(|server| {
        let mut phone = signed_up(server);
        phone.spend(server, 1);
        phone.sync(server).unwrap();
        assert_eq!(server.host.run_alarms(), 0, "not due before SERVER_BACKUP_INTERVAL");
        server.host.advance(SERVER_BACKUP_INTERVAL_MS);
        assert_eq!(server.host.run_alarms(), 1);
        assert_eq!(server.host.run_alarms(), 0, "once per interval");
        let bucket = server.host.bucket.borrow().clone();
        let manifest_name = bucket.keys().find(|name| name.ends_with("manifest.json")).unwrap().clone();
        let manifest: BackupManifest = serde_json::from_slice(&bucket[&manifest_name]).unwrap();
        assert_eq!(manifest.account_id, phone.account_id);
        assert_eq!(bucket.len(), manifest.part_count() as usize + 1);
        let account: AccountPart = serde_json::from_slice(&bucket[&manifest.part_name(0)]).unwrap();
        assert_eq!(account.account.account_name, "juan");
        assert_eq!(account.devices.len(), 1);
        let ops: OpsPart = serde_json::from_slice(&bucket[&manifest.part_name(1)]).unwrap();
        assert_eq!(ops.ops.last().map(|op| op.seq), Some(manifest.head_seq));
        let token = phone.token.clone();
        for bytes in bucket.values() {
            assert!(!bytes.windows(token.len()).any(|window| window == token), "a device token in the copy");
        }
    });
}

/// The account's daily-copy calls, with a hook that runs before each part is read.
struct Interleaved<'a> {
    server: &'a Server,
    account_id: sync_server::Uuid,
    before_part: &'a dyn Fn(u32),
}

impl AccountCaller for Interleaved<'_> {
    async fn call(&self, call: AccountCall) -> Result<Result<Answer, WireError>, WireError> {
        if let AccountCall::BackupPart { index, .. } = &call {
            (self.before_part)(*index);
        }
        self.server.host.account(self.account_id, call).await
    }
}

/// A bucket whose writes fail while `failing` is set.
struct FlakyBucket {
    failing: std::cell::Cell<bool>,
    objects: std::cell::RefCell<std::collections::BTreeMap<String, Vec<u8>>>,
}

impl CopySink for FlakyBucket {
    async fn put(&self, name: &str, bytes: Vec<u8>) -> Result<(), WireError> {
        if self.failing.get() {
            return Err(WireError::Unavailable { retry_after_s: 1 });
        }
        self.objects.borrow_mut().insert(name.to_string(), bytes);
        Ok(())
    }

    async fn delete_prefix(&self, prefix: &str) -> Result<(), WireError> {
        if self.failing.get() {
            return Err(WireError::Unavailable { retry_after_s: 1 });
        }
        self.objects.borrow_mut().retain(|name, _| !name.starts_with(prefix));
        Ok(())
    }
}

#[test]
fn deleting_the_account_deletes_its_daily_copies_and_retries_until_the_bucket_takes_it() {
    each(|server| {
        let mut phone = signed_up(server);
        phone.spend(server, 1);
        phone.sync(server).unwrap();
        let bucket = FlakyBucket { failing: std::cell::Cell::new(false), objects: Default::default() };
        let account = Interleaved { server, account_id: phone.account_id, before_part: &|_| {} };
        server.host.advance(SERVER_BACKUP_INTERVAL_MS);
        assert_eq!(block_on(run_alarm(&account, &bucket)), Ok(true));
        let prefix = sync_server::backup::account_prefix(phone.account_id);
        let copies = || bucket.objects.borrow().keys().filter(|name| name.starts_with(&prefix)).count();
        assert!(copies() > 0);
        phone.delete_account(server, PASSPHRASE).unwrap();
        bucket.failing.set(true);
        assert!(block_on(run_alarm(&account, &bucket)).is_err(), "the bucket refused the deletion");
        assert!(copies() > 0);
        bucket.failing.set(false);
        server.host.advance(BACKUP_RETRY_MS);
        assert_eq!(block_on(run_alarm(&account, &bucket)), Ok(false));
        assert_eq!(copies(), 0, "DELETE /account deletes the account's copies (§11)");
        bucket.objects.borrow_mut().insert(format!("{prefix}/stray"), vec![1]);
        server.host.advance(BACKUP_RETRY_MS);
        assert_eq!(block_on(run_alarm(&account, &bucket)), Ok(false));
        assert_eq!(copies(), 1, "the deletion ran once; nothing else is written for a deleted account");
    });
}

#[test]
fn a_daily_copy_the_bucket_refused_is_tried_again_after_backup_retry_ms() {
    each(|server| {
        let mut phone = signed_up(server);
        phone.spend(server, 1);
        phone.sync(server).unwrap();
        let bucket = FlakyBucket { failing: std::cell::Cell::new(true), objects: Default::default() };
        let account = Interleaved { server, account_id: phone.account_id, before_part: &|_| {} };
        server.host.advance(SERVER_BACKUP_INTERVAL_MS);
        assert!(block_on(run_alarm(&account, &bucket)).is_err());
        bucket.failing.set(false);
        server.host.advance(BACKUP_RETRY_MS);
        assert_eq!(block_on(run_alarm(&account, &bucket)), Ok(true), "not a whole day later");
        assert!(bucket.objects.borrow().keys().any(|name| name.ends_with("manifest.json")));
        assert_eq!(block_on(run_alarm(&account, &bucket)), Ok(false), "once per interval after a copy");
    });
}

#[test]
fn an_append_while_the_daily_copy_runs_makes_it_wait_for_the_next_try() {
    each(|server| {
        let phone = std::cell::RefCell::new(signed_up(server));
        phone.borrow_mut().spend(server, 1);
        phone.borrow_mut().sync(server).unwrap();
        let bucket = FlakyBucket { failing: std::cell::Cell::new(false), objects: Default::default() };
        let append_once = std::cell::Cell::new(true);
        let before_part = |index: u32| {
            if index == 0 && append_once.replace(false) {
                let mut device = phone.borrow_mut();
                device.spend(server, 2);
                device.push(server).unwrap();
            }
        };
        let account_id = phone.borrow().account_id;
        let account = Interleaved { server, account_id, before_part: &before_part };
        server.host.advance(SERVER_BACKUP_INTERVAL_MS);
        assert_eq!(block_on(run_alarm(&account, &bucket)), Ok(false), "the account part ran past the op parts");
        assert!(!bucket.objects.borrow().keys().any(|name| name.ends_with("manifest.json")));
        server.host.advance(BACKUP_RETRY_MS);
        assert_eq!(block_on(run_alarm(&account, &bucket)), Ok(true));
        let objects = bucket.objects.borrow();
        let manifest_name = objects.keys().find(|name| name.ends_with("manifest.json")).unwrap();
        let manifest: BackupManifest = serde_json::from_slice(&objects[manifest_name]).unwrap();
        let part: AccountPart = serde_json::from_slice(&objects[&manifest.part_name(0)]).unwrap();
        assert_eq!(part.account.head_seq, manifest.head_seq, "the account part matches the copy's ops");
    });
}

trait PassphraseChange {
    fn recover_passphrase_change(&mut self, server: &Server, old: &str, new: &str);
}

impl PassphraseChange for Device {
    /// A passphrase change on this device (§14.4): re-auth, a new registration and `W_p`.
    fn recover_passphrase_change(&mut self, server: &Server, old: &str, new: &str) {
        let (finished, authenticated) = self.reauth(server, old).unwrap();
        let wrap = sync::flows::WrapState {
            account_id: self.account_id,
            key_epoch: finished.key_epoch,
            wrap_p: finished.wrap_p.0.clone(),
        };
        let unwrapped = authenticated.unwrap_data_key(&wrap, &self.marks).unwrap();
        let (change, request) = sync::flows::new_passphrase_start(new, &self.name).unwrap();
        let reauth = finished.reauth_token.0.clone();
        let auth = sync::transport::Auth::Reauth {
            account_id: self.account_id,
            device_token: &self.token,
            reauth_token: &reauth,
        };
        let body = sync::wire::PassphraseStartRequest { registration_request: sync::wire::Bytes(request) };
        let answer: sync::wire::RegistrationStartResponse =
            support::call(server, &sync::transport::passphrase_start(auth, &body).unwrap(), &self.ip).unwrap();
        let base = sync::flows::WrapBase {
            account_id: self.account_id,
            key_epoch: unwrapped.key_epoch,
            data_key: &unwrapped.data_key,
            replaces: unwrapped.wrap_p,
        };
        let registration = sync::flows::RegistrationAnswer {
            registration_response: answer.registration_response.0,
            ksf_version: answer.ksf_version,
        };
        let upload = change.finish(&registration, &server.key, &base).unwrap();
        let body = sync::wire::PassphraseRequest {
            registration_upload: sync::wire::Bytes(upload.registration_upload),
            wrap_p: sync::wire::Bytes(upload.wrap_p),
            sign_out_others: false,
        };
        support::call_empty(server, &sync::transport::set_passphrase(auth, &body).unwrap(), &self.ip).unwrap();
        self.marks.raise_wrap_p(unwrapped.key_epoch, upload.wrap_p_version.version, upload.wrap_p_version.generation);
    }
}

type Objects = std::rc::Rc<std::cell::RefCell<std::collections::BTreeMap<String, Vec<u8>>>>;

/// A bucket over shared objects.
struct SharedBucket(Objects);

impl CopySink for SharedBucket {
    async fn put(&self, name: &str, bytes: Vec<u8>) -> Result<(), WireError> {
        self.0.borrow_mut().insert(name.to_string(), bytes);
        Ok(())
    }

    async fn delete_prefix(&self, prefix: &str) -> Result<(), WireError> {
        self.0.borrow_mut().retain(|name, _| !name.starts_with(prefix));
        Ok(())
    }
}

/// The same objects, with one action run inside the put of the object whose name ends with
/// `during`, before that object lands: a `DELETE /account` running while a Durable Object awaits an
/// R2 put.
struct BucketWithAPause<'a> {
    objects: Objects,
    during: &'static str,
    action: std::cell::RefCell<Option<Box<dyn FnOnce() + 'a>>>,
}

impl CopySink for BucketWithAPause<'_> {
    async fn put(&self, name: &str, bytes: Vec<u8>) -> Result<(), WireError> {
        if name.ends_with(self.during) {
            if let Some(action) = self.action.borrow_mut().take() {
                action();
            }
        }
        self.objects.borrow_mut().insert(name.to_string(), bytes);
        Ok(())
    }

    async fn delete_prefix(&self, prefix: &str) -> Result<(), WireError> {
        self.objects.borrow_mut().retain(|name, _| !name.starts_with(prefix));
        Ok(())
    }
}

#[test]
fn an_account_deleted_while_its_daily_copy_runs_leaves_no_part_behind() {
    for during in ["part-000001", "manifest.json"] {
        each(|server| {
            let phone = std::cell::RefCell::new(signed_up(server));
            phone.borrow_mut().spend(server, 1);
            phone.borrow_mut().sync(server).unwrap();
            let account_id = phone.borrow().account_id;
            let objects: Objects = Default::default();
            let copies = Interleaved { server, account_id, before_part: &|_| {} };
            let bucket = BucketWithAPause {
                objects: objects.clone(),
                during,
                action: std::cell::RefCell::new(Some(Box::new(|| {
                    phone.borrow_mut().delete_account(server, PASSPHRASE).unwrap();
                    let right_after = Interleaved { server, account_id, before_part: &|_| {} };
                    block_on(run_alarm(&right_after, &SharedBucket(objects.clone()))).unwrap();
                }))),
            };
            server.host.advance(SERVER_BACKUP_INTERVAL_MS);
            assert_eq!(block_on(run_alarm(&copies, &bucket)), Ok(false), "a copy the deletion ran into is no copy");
            for _ in 0..3 {
                server.host.advance(SERVER_BACKUP_INTERVAL_MS);
                assert_eq!(block_on(run_alarm(&copies, &SharedBucket(objects.clone()))), Ok(false));
            }
            let prefix = sync_server::backup::account_prefix(account_id);
            let left: Vec<String> = objects.borrow().keys().filter(|name| name.starts_with(&prefix)).cloned().collect();
            assert!(left.is_empty(), "deleted during {during}: {left:?}");
        });
    }
}
