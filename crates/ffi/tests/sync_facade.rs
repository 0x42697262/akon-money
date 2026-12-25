//! The sync facade end to end (phase 5, §19.4 on the Rust side): two or three phones, each a real
//! `Store` and `SyncClient`, talk to the host-neutral server in memory through an `HttpSender`
//! that plays Kotlin's role, with a stand-in keystore. Every flow the screens will call runs here.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing, clippy::panic)]

use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};

use akon_ffi::error::FfiError;
use akon_ffi::records::NewExpenseInput;
use akon_ffi::store_object::Store;
use akon_ffi::sync::client::SyncClient;
use akon_ffi::sync::http::{HttpFailure, HttpHeaderRecord, HttpRequestRecord, HttpResponseRecord, HttpSender};
use akon_ffi::sync::keystore::{KeystoreFailure, KeystoreSealer};
use akon_ffi::sync::records::{
    AutomaticBackupKind, RecoveryKeyNoticeOut, SignInConfirmations, SignInOut, SyncConfig, SyncStateOut,
};
use rand_core::OsRng;
use store::error::ErrorCode;
use sync::transport::{HttpRequest, Method};
use sync_server::local::{Backend, LocalHost};
use sync_server::opaque::OpaqueSetup;

const PASSPHRASE: &str = "lighthouse keepers count waves at dusk";
const NEW_PASSPHRASE: &str = "orchards bloom quietly under a copper moon";
const MANILA: &str = "Asia/Manila";
const SEAL_MAGIC: &[u8] = b"TESTSEAL";

#[allow(clippy::disallowed_methods)]
fn now_ms() -> u64 {
    u64::try_from(std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_millis()).unwrap()
}

struct Server {
    host: Arc<Mutex<LocalHost>>,
    key: Vec<u8>,
}

fn server() -> Server {
    let setup = OpaqueSetup::generate(&mut OsRng);
    let key = setup.public_key().to_vec();
    Server { host: Arc::new(Mutex::new(LocalHost::new(Backend::Memory, setup, now_ms()))), key }
}

/// Kotlin's HTTP client: the request as built by Rust, sent to the server in memory.
struct Sender {
    host: Arc<Mutex<LocalHost>>,
    ip: String,
    offline: AtomicBool,
    block_snapshots: AtomicBool,
}

impl HttpSender for Sender {
    fn send(&self, request: HttpRequestRecord) -> Result<HttpResponseRecord, HttpFailure> {
        if self.offline.load(Ordering::SeqCst) {
            return Err(HttpFailure::Unreachable);
        }
        if self.block_snapshots.load(Ordering::SeqCst) && request.path.starts_with("/v1/snapshots") {
            return Err(HttpFailure::Unreachable);
        }
        let built = HttpRequest {
            method: Method::parse(&request.method).unwrap(),
            path: request.path,
            headers: request.headers.into_iter().map(|header| (header.name, header.value)).collect(),
            body: request.body,
        };
        let response = self.host.lock().unwrap().send(&built, &self.ip);
        if response.body.len() as u64 > request.max_response_bytes {
            return Err(HttpFailure::TooLarge);
        }
        Ok(HttpResponseRecord {
            status: response.status,
            headers: response.headers.into_iter().map(|(name, value)| HttpHeaderRecord { name, value }).collect(),
            body: response.body,
        })
    }
}

/// The keystore stand-in: a tagged copy, and a switch for a key the OS invalidated.
struct Keystore {
    lost: AtomicBool,
}

impl KeystoreSealer for Keystore {
    fn seal(&self, plaintext: Vec<u8>) -> Result<Vec<u8>, KeystoreFailure> {
        if self.lost.load(Ordering::SeqCst) {
            return Err(KeystoreFailure::Refused);
        }
        Ok([SEAL_MAGIC, &plaintext].concat())
    }

    fn unseal(&self, sealed: Vec<u8>) -> Result<Vec<u8>, KeystoreFailure> {
        if self.lost.load(Ordering::SeqCst) {
            return Err(KeystoreFailure::Refused);
        }
        sealed.strip_prefix(SEAL_MAGIC).map(<[u8]>::to_vec).ok_or(KeystoreFailure::Refused)
    }
}

struct Phone {
    store: Arc<Store>,
    client: SyncClient,
    sender: Arc<Sender>,
    keystore: Arc<Keystore>,
    dir: PathBuf,
}

fn phone(server: &Server, name: &str, ip: &str) -> Phone {
    let dir = std::env::temp_dir().join(format!("akon_ffi_sync_{}_{name}", std::process::id()));
    if dir.exists() {
        std::fs::remove_dir_all(&dir).unwrap();
    }
    std::fs::create_dir_all(dir.join("no-backup")).unwrap();
    let store = Arc::new(Store::open(dir.join("akon.db").to_string_lossy().to_string()).unwrap());
    let sender = Arc::new(Sender {
        host: server.host.clone(),
        ip: ip.into(),
        offline: AtomicBool::new(false),
        block_snapshots: AtomicBool::new(false),
    });
    let keystore = Arc::new(Keystore { lost: AtomicBool::new(false) });
    let config = SyncConfig {
        server_key: server.key.clone(),
        identity_dir: dir.join("no-backup").to_string_lossy().to_string(),
        backup_dir: dir.join("backups").to_string_lossy().to_string(),
        zone_id: MANILA.into(),
    };
    let client = SyncClient::new(store.clone(), config, keystore.clone(), sender.clone()).unwrap();
    Phone { store, client, sender, keystore, dir }
}

impl Phone {
    fn spend(&self, amount_minor: i64, notes: &str) {
        let input = NewExpenseInput {
            amount_minor,
            notes: notes.into(),
            spent_at: "2026-07-07T12:00:00+08:00".into(),
            tag_ids: Vec::new(),
            currency_code: None,
            rate: None,
        };
        self.store.create_expense(input, MANILA.into()).unwrap();
    }

    fn expenses(&self) -> i64 {
        self.store.db_stats().unwrap().expense_count
    }

    fn state(&self) -> SyncStateOut {
        self.client.status().unwrap().state
    }

    fn sign_in(&self, passphrase: &str, confirm: SignInConfirmations) -> Result<SignInOut, FfiError> {
        self.client.sign_in("juan.delacruz".into(), passphrase.as_bytes().to_vec(), confirm)
    }
}

fn code(error: FfiError) -> ErrorCode {
    match error {
        FfiError::Validation { code, .. } | FfiError::NotFound { code, .. } | FfiError::Storage { code, .. } => code,
    }
}

fn refused<T>(result: Result<T, FfiError>) -> ErrorCode {
    match result {
        Err(error) => code(error),
        Ok(_) => panic!("expected a refusal"),
    }
}

fn last_group(written: &[u8]) -> String {
    String::from_utf8(written.to_vec()).unwrap().rsplit('-').next().unwrap().to_string()
}

fn signed_up(server: &Server, name: &str) -> (Phone, Vec<u8>) {
    let first = phone(server, &format!("first-{name}"), "203.0.113.10");
    first.spend(1250, "lunch");
    let out = first.client.sign_up("Juan.DelaCruz".into(), PASSPHRASE.as_bytes().to_vec()).unwrap();
    (first, out.recovery_key)
}

#[test]
fn a_build_without_a_pinned_server_key_has_sync_not_configured() {
    let server = server();
    let dir = std::env::temp_dir().join(format!("akon_ffi_sync_{}_unconfigured", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let store = Arc::new(Store::open(dir.join("akon.db").to_string_lossy().to_string()).unwrap());
    let sender = Arc::new(Sender {
        host: server.host.clone(),
        ip: "203.0.113.1".into(),
        offline: AtomicBool::new(false),
        block_snapshots: AtomicBool::new(false),
    });
    let config = SyncConfig {
        server_key: Vec::new(),
        identity_dir: dir.to_string_lossy().to_string(),
        backup_dir: dir.to_string_lossy().to_string(),
        zone_id: MANILA.into(),
    };
    let built = SyncClient::new(store, config, Arc::new(Keystore { lost: AtomicBool::new(false) }), sender);
    assert_eq!(code(built.err().unwrap()), ErrorCode::SyncNotConfigured);
}

#[test]
fn sign_up_then_a_fresh_phone_joins_and_both_converge_and_the_recovery_key_is_confirmed_once() {
    let server = server();
    let (first, recovery_key) = signed_up(&server, "t1");
    assert_eq!(first.state(), SyncStateOut::SignedIn);
    assert_eq!(first.client.status().unwrap().account_name.as_deref(), Some("juan.delacruz"));

    let wrong = first.client.confirm_recovery_key("ZZZZZ".into()).unwrap_err();
    assert_eq!(code(wrong), ErrorCode::SyncRecoveryKeyLastGroupWrong);
    first.client.confirm_recovery_key(last_group(&recovery_key)).unwrap();
    let again = first.client.confirm_recovery_key(last_group(&recovery_key)).unwrap_err();
    assert_eq!(code(again), ErrorCode::SyncRecoveryKeyUnavailable);

    let second = phone(&server, "second-join", "203.0.113.20");
    let joined = second.sign_in(PASSPHRASE, SignInConfirmations::default()).unwrap();
    assert!(matches!(joined, SignInOut::Joined { backup_path: None }));
    assert_eq!(second.expenses(), 1);
    assert_eq!(second.client.status().unwrap().recovery_key, RecoveryKeyNoticeOut::None);

    second.spend(900, "jeepney");
    let pushed = second.client.sync_now().unwrap();
    assert_eq!(pushed.pushed, 1);
    first.client.sync_now().unwrap();
    assert_eq!(first.expenses(), 2);
    assert_eq!(first.client.status().unwrap().unpushed, 0);
    let devices = first.client.devices().unwrap();
    assert_eq!(devices.len(), 2);
    assert_eq!(devices.iter().filter(|device| device.current).count(), 1);
}

#[test]
fn joining_a_phone_that_holds_data_needs_the_confirmation_and_writes_a_join_backup_first() {
    let server = server();
    let (_first, _) = signed_up(&server, "t2");
    let second = phone(&server, "second-holds-data", "203.0.113.21");
    second.spend(4400, "groceries");
    second.spend(300, "coffee");
    let refused = refused(second.sign_in(PASSPHRASE, SignInConfirmations::default()));
    assert_eq!(refused, ErrorCode::SyncSignInReplacesData);
    assert_eq!(second.expenses(), 2);
    assert_eq!(second.state(), SyncStateOut::SignedOut);

    let confirmed = SignInConfirmations { replace_local_data: true, ..Default::default() };
    let joined = second.sign_in(PASSPHRASE, confirmed).unwrap();
    let SignInOut::Joined { backup_path: Some(path) } = joined else { panic!("a join with a backup") };
    assert!(std::path::Path::new(&path).exists());
    assert_eq!(second.expenses(), 1);
    let backups = second.client.automatic_backups();
    assert_eq!(backups.len(), 1);
    assert_eq!(backups[0].kind, AutomaticBackupKind::BeforeSignIn);
    let saved = Store::open(path).unwrap();
    assert_eq!(saved.db_stats().unwrap().expense_count, 2);
}

#[test]
fn a_removed_phone_re_joins_with_the_passphrase_and_keeps_its_offline_edit() {
    let server = server();
    let (first, _) = signed_up(&server, "t3");
    let second = phone(&server, "second-revoked", "203.0.113.22");
    second.sign_in(PASSPHRASE, SignInConfirmations::default()).unwrap();
    let other = first.client.devices().unwrap().into_iter().find(|device| !device.current).unwrap();
    first.client.revoke_device(PASSPHRASE.as_bytes().to_vec(), other.device_id).unwrap();

    second.spend(777, "made offline");
    let stopped = second.client.sync_now().unwrap_err();
    assert_eq!(code(stopped), ErrorCode::SyncDeviceRevoked);
    let rejoined = second.sign_in(PASSPHRASE, SignInConfirmations::default()).unwrap();
    assert!(matches!(rejoined, SignInOut::Rejoined { kept: 1, .. }));
    assert_eq!(second.client.automatic_backups()[0].kind, AutomaticBackupKind::BeforeRejoin);
    second.client.sync_now().unwrap();
    first.client.sync_now().unwrap();
    assert_eq!(first.expenses(), 2);
}

#[test]
fn a_rotation_signs_the_others_out_and_they_re_join_at_the_new_epoch() {
    let server = server();
    let (first, _) = signed_up(&server, "t4");
    let second = phone(&server, "second-rotation", "203.0.113.23");
    second.sign_in(PASSPHRASE, SignInConfirmations::default()).unwrap();
    let new_key = first.client.rotate_keys(PASSPHRASE.as_bytes().to_vec()).unwrap();
    first.client.confirm_recovery_key(last_group(&new_key)).unwrap();
    assert_eq!(first.client.status().unwrap().key_epoch, 2);
    first.spend(5000, "after rotation");
    first.client.sync_now().unwrap();

    let stopped = second.client.sync_now().unwrap_err();
    assert!(matches!(code(stopped), ErrorCode::SyncDeviceRevoked | ErrorCode::SyncKeyEpochChanged));
    second.sign_in(PASSPHRASE, SignInConfirmations::default()).unwrap();
    assert_eq!(second.client.status().unwrap().key_epoch, 2);
    assert_eq!(second.expenses(), 2);
}

#[test]
fn a_passphrase_change_keeps_the_others_signed_in_and_only_the_new_passphrase_signs_in() {
    let server = server();
    let (first, _) = signed_up(&server, "t5");
    let same = first
        .client
        .change_passphrase(PASSPHRASE.as_bytes().to_vec(), PASSPHRASE.as_bytes().to_vec(), false)
        .unwrap_err();
    assert_eq!(code(same), ErrorCode::SyncPassphraseUnchanged);
    first.client.change_passphrase(PASSPHRASE.as_bytes().to_vec(), NEW_PASSPHRASE.as_bytes().to_vec(), false).unwrap();
    first.client.sync_now().unwrap();

    let second = phone(&server, "second-new-passphrase", "203.0.113.24");
    let old = refused(second.sign_in(PASSPHRASE, SignInConfirmations::default()));
    assert_eq!(old, ErrorCode::SyncLoginFailed);
    second.sign_in(NEW_PASSPHRASE, SignInConfirmations::default()).unwrap();
    assert_eq!(second.expenses(), 1);
}

#[test]
fn recovery_with_the_recovery_key_sets_a_new_passphrase_and_this_phone_re_joins() {
    let server = server();
    let (first, recovery_key) = signed_up(&server, "t6");
    first.spend(250, "unpushed before recovery");
    let typo = first.client.recover(
        "juan.delacruz".into(),
        b"AAAAA-AAAAA".to_vec(),
        NEW_PASSPHRASE.as_bytes().to_vec(),
        SignInConfirmations::default(),
    );
    assert_eq!(refused(typo), ErrorCode::SyncRecoveryKeyTypo);
    let recovered = first
        .client
        .recover(
            "juan.delacruz".into(),
            recovery_key,
            NEW_PASSPHRASE.as_bytes().to_vec(),
            SignInConfirmations::default(),
        )
        .unwrap();
    assert!(matches!(recovered, SignInOut::Rejoined { kept: 1, .. }));
    first.client.sync_now().unwrap();
    let second = phone(&server, "second-after-recovery", "203.0.113.25");
    second.sign_in(NEW_PASSPHRASE, SignInConfirmations::default()).unwrap();
    assert_eq!(second.expenses(), 2);
}

#[test]
fn sign_out_with_unpushed_edits_needs_the_warning_and_keeps_the_local_data() {
    let server = server();
    let (first, _) = signed_up(&server, "t7");
    first.spend(640, "offline edit");
    first.sender.offline.store(true, Ordering::SeqCst);
    let refused = first.client.sign_out(false).unwrap_err();
    assert_eq!(code(refused), ErrorCode::SyncNetworkFailed);
    assert_eq!(first.state(), SyncStateOut::SignedIn);
    assert_eq!(first.client.status().unwrap().unpushed, 1);
    first.client.sign_out(true).unwrap();
    assert_eq!(first.state(), SyncStateOut::SignedOut);
    assert_eq!(first.expenses(), 2);
}

#[test]
fn a_lost_keystore_key_is_never_destructive_and_a_sign_in_re_joins_with_the_kept_edits() {
    let server = server();
    let (first, _) = signed_up(&server, "t8");
    first.keystore.lost.store(true, Ordering::SeqCst);
    assert_eq!(first.state(), SyncStateOut::IdentityUnknown);
    first.spend(1500, "captured while unknown");
    assert_eq!(first.client.status().unwrap().unpushed, 1);
    let stopped = first.client.sync_now().unwrap_err();
    assert_eq!(code(stopped), ErrorCode::SyncIdentityUnknown);
    assert_eq!(first.expenses(), 2);

    first.keystore.lost.store(false, Ordering::SeqCst);
    std::fs::remove_file(first.dir.join("no-backup").join("sync-identity")).unwrap();
    assert_eq!(first.state(), SyncStateOut::IdentityUnknown);
    let rejoined = first.sign_in(PASSPHRASE, SignInConfirmations::default()).unwrap();
    assert!(matches!(rejoined, SignInOut::Rejoined { kept: 1, .. }));
    first.client.sync_now().unwrap();
    let second = phone(&server, "second-after-keystore", "203.0.113.26");
    second.sign_in(PASSPHRASE, SignInConfirmations::default()).unwrap();
    assert_eq!(second.expenses(), 2);
}

#[test]
fn deleting_the_account_signs_this_phone_out_and_the_other_phone_hears_account_deleted() {
    let server = server();
    let (first, _) = signed_up(&server, "t9");
    let second = phone(&server, "second-deleted", "203.0.113.27");
    second.sign_in(PASSPHRASE, SignInConfirmations::default()).unwrap();
    first.client.delete_account(PASSPHRASE.as_bytes().to_vec()).unwrap();
    assert_eq!(first.state(), SyncStateOut::SignedOut);
    assert_eq!(first.expenses(), 1);
    let heard = second.client.sync_now().unwrap_err();
    assert_eq!(code(heard), ErrorCode::SyncAccountDeleted);
}

#[test]
fn a_rolled_back_server_is_reported_and_reset_from_this_phone_and_the_other_re_joins() {
    let server = server();
    let (first, _) = signed_up(&server, "t10");
    let second = phone(&server, "second-reset", "203.0.113.28");
    second.sign_in(PASSPHRASE, SignInConfirmations::default()).unwrap();
    let restore_point = server.host.lock().unwrap().checkpoint();
    first.spend(111, "lost by the rollback");
    first.client.sync_now().unwrap();
    server.host.lock().unwrap().restore(&restore_point);

    let stopped = first.client.sync_now().unwrap_err();
    assert!(matches!(code(stopped), ErrorCode::SyncTamperSuspected { .. }), "rollback reported");
    let reused =
        first.client.reset_server(PASSPHRASE.as_bytes().to_vec(), PASSPHRASE.as_bytes().to_vec(), false).unwrap_err();
    assert_eq!(code(reused), ErrorCode::SyncResetKeepNeedsConfirmation);
    first.client.reset_server(PASSPHRASE.as_bytes().to_vec(), NEW_PASSPHRASE.as_bytes().to_vec(), false).unwrap();
    first.client.sync_now().unwrap();

    second.client.sync_now().unwrap_err();
    second.sign_in(NEW_PASSPHRASE, SignInConfirmations::default()).unwrap();
    assert_eq!(second.expenses(), 2);
}

#[test]
fn signing_in_to_an_account_with_no_data_yet_completes_it_from_this_phone_after_the_confirmation() {
    let server = server();
    let crashed = phone(&server, "crashed-sign-up", "203.0.113.29");
    crashed.sender.block_snapshots.store(true, Ordering::SeqCst);
    let out = crashed.client.sign_up("juan.delacruz".into(), PASSPHRASE.as_bytes().to_vec()).unwrap();
    assert!(!out.recovery_key.is_empty());
    drop(crashed);

    let completing = phone(&server, "completing", "203.0.113.30");
    completing.spend(2000, "the data that becomes the account's");
    let needs = refused(completing.sign_in(PASSPHRASE, SignInConfirmations::default()));
    assert_eq!(needs, ErrorCode::SyncAccountEmpty);
    assert_eq!(completing.state(), SyncStateOut::SignedOut);
    let confirmed = SignInConfirmations { become_account_data: true, ..Default::default() };
    let completed = completing.sign_in(PASSPHRASE, confirmed).unwrap();
    let SignInOut::CompletedEmptyAccount { recovery_key } = completed else { panic!("the account is completed") };
    completing.client.confirm_recovery_key(last_group(&recovery_key)).unwrap();

    let third = phone(&server, "third-after-completion", "203.0.113.31");
    third.sign_in(PASSPHRASE, SignInConfirmations::default()).unwrap();
    assert_eq!(third.expenses(), 1);
}
