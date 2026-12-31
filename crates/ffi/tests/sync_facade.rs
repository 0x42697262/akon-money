//! The sync facade end to end (phase 5, §19.4 on the Rust side): two or three phones, each a real
//! `Store` and `SyncClient`, talk to the host-neutral server in memory through an `HttpSender`
//! that plays Kotlin's role, with a stand-in keystore. Every flow the screens will call runs here.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing, clippy::panic)]

use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};

use akon_ffi::error::FfiError;
use akon_ffi::records::{NewExpenseInput, NewTagInput};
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
    calls: AtomicUsize,
    in_flight: AtomicUsize,
    max_in_flight: AtomicUsize,
    /// One-shot answers: (method, path prefix, status, body) replace the server's next answer.
    inject: Mutex<Vec<(String, String, u16, String)>>,
    /// A request whose path starts with this reaches the server, but its answer is lost.
    lose_answer: Mutex<Option<String>>,
    /// `register/finish` is sent twice (a retry after a lost answer) and the second answer returned.
    repeat_register_finish: AtomicBool,
}

impl Sender {
    fn new(host: Arc<Mutex<LocalHost>>, ip: &str) -> Self {
        Self {
            host,
            ip: ip.into(),
            offline: AtomicBool::new(false),
            block_snapshots: AtomicBool::new(false),
            calls: AtomicUsize::new(0),
            in_flight: AtomicUsize::new(0),
            max_in_flight: AtomicUsize::new(0),
            inject: Mutex::new(Vec::new()),
            lose_answer: Mutex::new(None),
            repeat_register_finish: AtomicBool::new(false),
        }
    }

    fn calls(&self) -> usize {
        self.calls.load(Ordering::SeqCst)
    }

    fn answer_next(&self, method: &str, path: &str, status: u16, body: &str) {
        self.inject.lock().unwrap().push((method.into(), path.into(), status, body.into()));
    }
}

impl HttpSender for Sender {
    fn send(&self, request: HttpRequestRecord) -> Result<HttpResponseRecord, HttpFailure> {
        self.calls.fetch_add(1, Ordering::SeqCst);
        let now = self.in_flight.fetch_add(1, Ordering::SeqCst) + 1;
        self.max_in_flight.fetch_max(now, Ordering::SeqCst);
        std::thread::sleep(std::time::Duration::from_millis(2));
        let answer = self.deliver(request);
        self.in_flight.fetch_sub(1, Ordering::SeqCst);
        answer
    }
}

impl Sender {
    fn deliver(&self, request: HttpRequestRecord) -> Result<HttpResponseRecord, HttpFailure> {
        if self.offline.load(Ordering::SeqCst) {
            return Err(HttpFailure::Unreachable);
        }
        let injected = {
            let mut inject = self.inject.lock().unwrap();
            let found = inject
                .iter()
                .position(|(method, path, _, _)| *method == request.method && request.path.starts_with(path.as_str()));
            found.map(|index| inject.remove(index))
        };
        if let Some((_, _, status, body)) = injected {
            return Ok(HttpResponseRecord {
                status,
                headers: vec![HttpHeaderRecord { name: "content-type".into(), value: "application/json".into() }],
                body: body.into_bytes(),
            });
        }
        let lose = self.lose_answer.lock().unwrap().as_ref().is_some_and(|path| request.path.contains(path.as_str()));
        let repeat = self.repeat_register_finish.load(Ordering::SeqCst) && request.path == "/v1/register/finish";
        if self.block_snapshots.load(Ordering::SeqCst) && request.path.starts_with("/v1/snapshots") {
            return Err(HttpFailure::Unreachable);
        }
        let built = HttpRequest {
            method: Method::parse(&request.method).unwrap(),
            path: request.path,
            headers: request.headers.into_iter().map(|header| (header.name, header.value)).collect(),
            body: request.body,
        };
        if repeat {
            self.host.lock().unwrap().send(&built, &self.ip);
        }
        let response = self.host.lock().unwrap().send(&built, &self.ip);
        if lose {
            *self.lose_answer.lock().unwrap() = None;
            return Err(HttpFailure::Unreachable);
        }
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
    let sender = Arc::new(Sender::new(server.host.clone(), ip));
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

/// The same phone after its process died: a new store and client on the same files.
fn reopened(server: &Server, old: Phone) -> Phone {
    let Phone { dir, .. } = old;
    let store = Arc::new(Store::open(dir.join("akon.db").to_string_lossy().to_string()).unwrap());
    let sender = Arc::new(Sender::new(server.host.clone(), "203.0.113.99"));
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
    let sender = Arc::new(Sender::new(server.host.clone(), "203.0.113.1"));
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

    let wrong = first.client.confirm_recovery_key(b"ZZZZZ".to_vec()).unwrap_err();
    assert_eq!(code(wrong), ErrorCode::SyncRecoveryKeyLastGroupWrong);
    first.client.confirm_recovery_key(last_group(&recovery_key).into_bytes()).unwrap();
    let again = first.client.confirm_recovery_key(last_group(&recovery_key).into_bytes()).unwrap_err();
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

fn tag_rows(phone: &Phone) -> Vec<(i64, String, String, String, bool)> {
    let mut rows: Vec<_> = phone
        .store
        .list_tags()
        .unwrap()
        .into_iter()
        .map(|tag| (tag.id, tag.name, tag.category, tag.color, tag.is_transfer))
        .collect();
    rows.sort();
    rows
}

#[test]
fn a_new_phone_with_its_untouched_default_tags_joins_without_a_confirmation_and_takes_the_accounts_tags() {
    let server = server();
    let (first, _) = signed_up(&server, "t-defaults");
    let custom = NewTagInput {
        id: None,
        name: "Board Games".into(),
        color: "#123456".into(),
        category: "Fun".into(),
        is_transfer: false,
    };
    first.store.create_tag(custom).unwrap();
    first.store.put_app_state("akon-money.categories".into(), r#"["Fun","Food"]"#.into()).unwrap();
    first.client.sync_now().unwrap();
    let second = phone(&server, "second-defaults", "203.0.113.40");
    assert_eq!(second.store.list_tags().unwrap().len(), 30);
    assert!(second.store.list_tags().unwrap().iter().all(|tag| tag.name != "Board Games"));

    let joined = second.sign_in(PASSPHRASE, SignInConfirmations::default()).unwrap();

    assert!(matches!(joined, SignInOut::Joined { backup_path: None }));
    assert!(second.client.automatic_backups().is_empty());
    assert_eq!(tag_rows(&second), tag_rows(&first));
    let categories = second.store.list_app_state().unwrap();
    let categories = categories.iter().find(|entry| entry.key == "akon-money.categories").unwrap();
    assert_eq!(categories.value, r#"["Fun","Food"]"#);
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
    first.client.confirm_recovery_key(last_group(&new_key).into_bytes()).unwrap();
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
    completing.client.confirm_recovery_key(last_group(&recovery_key).into_bytes()).unwrap();

    let third = phone(&server, "third-after-completion", "203.0.113.31");
    third.sign_in(PASSPHRASE, SignInConfirmations::default()).unwrap();
    assert_eq!(third.expenses(), 1);
}

#[test]
fn a_revoked_phone_stops_background_sync_without_contacting_the_server_until_it_signs_in_again() {
    let server = server();
    let (first, _) = signed_up(&server, "r2-revoked-stop");
    let second = phone(&server, "r2-second-revoked-stop", "203.0.113.40");
    second.sign_in(PASSPHRASE, SignInConfirmations::default()).unwrap();
    let other = first.client.devices().unwrap().into_iter().find(|device| !device.current).unwrap();
    first.client.revoke_device(PASSPHRASE.as_bytes().to_vec(), other.device_id).unwrap();

    assert_eq!(refused(second.client.sync_now()), ErrorCode::SyncDeviceRevoked);
    assert_eq!(second.client.status().unwrap().stopped, Some(ErrorCode::SyncDeviceRevoked));
    let before = second.sender.calls();
    assert_eq!(refused(second.client.sync_now()), ErrorCode::SyncDeviceRevoked);
    assert_eq!(second.sender.calls(), before, "a stopped phone sends nothing");

    second.sign_in(PASSPHRASE, SignInConfirmations::default()).unwrap();
    assert_eq!(second.client.status().unwrap().stopped, None);
    second.client.sync_now().unwrap();
}

#[test]
fn the_phone_that_loses_the_first_snapshot_race_joins_the_account_after_its_confirmation() {
    let server = server();
    let loser = phone(&server, "r2-race-loser", "203.0.113.41");
    loser.spend(7_000, "the loser's own data");
    loser.sender.block_snapshots.store(true, Ordering::SeqCst);
    loser.client.sign_up("juan.delacruz".into(), PASSPHRASE.as_bytes().to_vec()).unwrap();
    loser.sender.block_snapshots.store(false, Ordering::SeqCst);

    let winner = phone(&server, "r2-race-winner", "203.0.113.42");
    winner.spend(3_000, "the winner's data");
    let confirmed = SignInConfirmations { become_account_data: true, ..Default::default() };
    assert!(matches!(winner.sign_in(PASSPHRASE, confirmed).unwrap(), SignInOut::CompletedEmptyAccount { .. }));

    assert_eq!(refused(loser.client.sync_now()), ErrorCode::SyncSignInReplacesData);
    assert_eq!(refused(loser.client.sync_now()), ErrorCode::SyncSignInReplacesData);
    assert_eq!(loser.expenses(), 1, "nothing is replaced without the confirmation");
    let replace = SignInConfirmations { replace_local_data: true, ..Default::default() };
    let SignInOut::Joined { backup_path: Some(path) } = loser.sign_in(PASSPHRASE, replace).unwrap() else {
        panic!("the loser joins with a backup")
    };
    assert_eq!(Store::open(path).unwrap().db_stats().unwrap().expense_count, 1);
    loser.client.sync_now().unwrap();
    assert_eq!(loser.expenses(), 1);
    assert_eq!(loser.store.list_expenses(all(), MANILA.into()).unwrap().items[0].notes, "the winner's data");
}

fn all() -> akon_ffi::records::ExpenseQueryInput {
    akon_ffi::records::ExpenseQueryInput {
        search: None,
        tag_ids: Vec::new(),
        exclude_tag_ids: Vec::new(),
        from: None,
        to: None,
        min_amount_minor: None,
        max_amount_minor: None,
        weekdays: Vec::new(),
        sort: akon_ffi::records::SortInput::Oldest,
        page: 0,
        page_size: 50,
    }
}

#[test]
fn an_idle_sync_asks_only_for_the_head() {
    let server = server();
    let (first, _) = signed_up(&server, "r2-idle");
    first.client.sync_now().unwrap();
    let before = first.sender.calls();
    first.client.sync_now().unwrap();
    assert_eq!(first.sender.calls() - before, 1, "head only: nothing moved and nothing to push");
    first.spend(10, "one edit");
    assert!(first.client.has_unpushed().unwrap());
    first.client.sync_now().unwrap();
    assert!(!first.client.has_unpushed().unwrap());
}

#[test]
fn quota_exceeded_writes_a_snapshot_and_retries_the_push_once() {
    let server = server();
    let (first, _) = signed_up(&server, "r2-quota");
    first.spend(5, "pushed before the quota");
    first.client.sync_now().unwrap();
    first.spend(10, "over quota");
    first.sender.answer_next("POST", "/v1/ops", 507, r#"{"code":"QuotaExceeded","limit_bytes":1}"#);
    let run = first.client.sync_now().unwrap();
    assert!(run.snapshot_written);
    assert_eq!(run.pushed, 1);
    first.sender.answer_next("POST", "/v1/ops", 507, r#"{"code":"QuotaExceeded","limit_bytes":1}"#);
    first.sender.answer_next("POST", "/v1/ops", 507, r#"{"code":"QuotaExceeded","limit_bytes":1}"#);
    first.spend(20, "still over quota");
    assert_eq!(refused(first.client.sync_now()), ErrorCode::SyncQuotaExceeded);
}

#[test]
fn a_stale_wrap_version_is_read_again_and_the_change_retried_once() {
    let server = server();
    let (first, _) = signed_up(&server, "r2-wrap-stale");
    first.sender.answer_next("PUT", "/v1/recovery-key", 409, r#"{"code":"WrapVersionStale","wrap_version":2}"#);
    let key = first.client.replace_recovery_key(PASSPHRASE.as_bytes().to_vec()).unwrap();
    first.client.confirm_recovery_key(last_group(&key).into_bytes()).unwrap();
    first.sender.answer_next("PUT", "/v1/passphrase", 409, r#"{"code":"WrapVersionStale","wrap_version":2}"#);
    first.client.change_passphrase(PASSPHRASE.as_bytes().to_vec(), NEW_PASSPHRASE.as_bytes().to_vec(), false).unwrap();
    let second = phone(&server, "r2-wrap-stale-second", "203.0.113.43");
    second.sign_in(NEW_PASSPHRASE, SignInConfirmations::default()).unwrap();
}

#[test]
fn a_server_reset_entered_with_the_recovery_key_works_and_the_other_phone_re_joins() {
    let server = server();
    let (first, recovery_key) = signed_up(&server, "r2-reset-rk");
    let second = phone(&server, "r2-reset-rk-second", "203.0.113.44");
    second.sign_in(PASSPHRASE, SignInConfirmations::default()).unwrap();
    let restore_point = server.host.lock().unwrap().checkpoint();
    first.spend(111, "lost by the rollback");
    first.client.sync_now().unwrap();
    server.host.lock().unwrap().restore(&restore_point);
    assert!(matches!(code(first.client.sync_now().unwrap_err()), ErrorCode::SyncTamperSuspected { .. }));

    let new_key =
        first.client.reset_server_with_recovery_key(recovery_key, NEW_PASSPHRASE.as_bytes().to_vec()).unwrap();
    first.client.confirm_recovery_key(last_group(&new_key).into_bytes()).unwrap();
    first.client.sync_now().unwrap();
    second.client.sync_now().unwrap_err();
    second.sign_in(NEW_PASSPHRASE, SignInConfirmations::default()).unwrap();
    assert_eq!(second.expenses(), 2);
}

#[test]
fn a_rotation_is_refused_when_the_phone_clock_is_far_behind_or_ahead_of_the_server() {
    let server = server();
    let (first, _) = signed_up(&server, "r2-clock");
    let ten_minutes = 600_000;
    server.host.lock().unwrap().set_now(now_ms() + ten_minutes);
    assert_eq!(refused(first.client.rotate_keys(PASSPHRASE.as_bytes().to_vec())), ErrorCode::SyncDeviceClockWrong);
    server.host.lock().unwrap().set_now(now_ms() - ten_minutes);
    assert_eq!(refused(first.client.rotate_keys(PASSPHRASE.as_bytes().to_vec())), ErrorCode::SyncDeviceClockWrong);
    server.host.lock().unwrap().set_now(now_ms());
    first.client.rotate_keys(PASSPHRASE.as_bytes().to_vec()).unwrap();
}

#[test]
fn a_retried_register_finish_reads_as_registered_and_a_lost_answer_completes_from_sign_in() {
    let server = server();
    let retried = phone(&server, "r2-register-retry", "203.0.113.45");
    retried.sender.repeat_register_finish.store(true, Ordering::SeqCst);
    let again = retried.client.sign_up("maria.santos".into(), PASSPHRASE.as_bytes().to_vec());
    assert_eq!(refused(again), ErrorCode::SyncAlreadyRegistered);
    assert_eq!(retried.state(), SyncStateOut::SignedOut);

    let lost = phone(&server, "r2-register-lost", "203.0.113.46");
    lost.spend(500, "data of the crashed sign-up");
    *lost.sender.lose_answer.lock().unwrap() = Some("/v1/register/finish".into());
    let failed = lost.client.sign_up("pedro.reyes".into(), PASSPHRASE.as_bytes().to_vec());
    assert_eq!(refused(failed), ErrorCode::SyncNetworkFailed);
    let confirmed = SignInConfirmations { become_account_data: true, ..Default::default() };
    let completed = lost.client.sign_in("pedro.reyes".into(), PASSPHRASE.as_bytes().to_vec(), confirmed).unwrap();
    assert!(matches!(completed, SignInOut::CompletedEmptyAccount { .. }));
    assert_eq!(lost.expenses(), 1);
}

#[test]
fn concurrent_sync_runs_on_one_phone_never_overlap() {
    let server = server();
    let (first, _) = signed_up(&server, "r2-single-flight");
    first.spend(10, "edit");
    let client = Arc::new(first.client);
    let runs: Vec<_> = (0..4)
        .map(|_| {
            let client = client.clone();
            std::thread::spawn(move || client.sync_now().map(|_| ()).map_err(code))
        })
        .collect();
    for run in runs {
        run.join().unwrap().unwrap();
    }
    assert_eq!(first.sender.max_in_flight.load(Ordering::SeqCst), 1);
}

#[test]
fn a_join_interrupted_by_process_death_resumes_in_the_next_process() {
    let server = server();
    let (_first, _) = signed_up(&server, "r2-resume");
    let second = phone(&server, "r2-resume-second", "203.0.113.47");
    second.sender.block_snapshots.store(true, Ordering::SeqCst);
    assert_eq!(refused(second.sign_in(PASSPHRASE, SignInConfirmations::default())), ErrorCode::SyncNetworkFailed);
    assert_eq!(second.state(), SyncStateOut::Resuming);

    let second = reopened(&server, second);
    assert_eq!(second.state(), SyncStateOut::Resuming);
    second.client.sync_now().unwrap();
    assert_eq!(second.state(), SyncStateOut::SignedIn);
    assert_eq!(second.expenses(), 1);
}

#[test]
fn values_too_large_to_sync_are_named_and_an_unread_one_is_removed_after_a_kept_backup() {
    let server = server();
    let crowded = phone(&server, "r2-oversized", "203.0.113.48");
    let huge = "x".repeat(70_000);
    crowded.store.put_app_state("akon-money:metrics:impulse-cats:v1".into(), huge).unwrap();
    let oversized = crowded.client.oversized_values().unwrap();
    assert_eq!(oversized.len(), 1);
    assert_eq!(oversized[0].setting_key.as_deref(), Some("akon-money:metrics:impulse-cats:v1"));
    let refused_sign_up = crowded.client.sign_up("ana.cruz".into(), PASSPHRASE.as_bytes().to_vec());
    assert!(matches!(code(refused_sign_up.err().unwrap()), ErrorCode::SyncValueTooLarge { .. }));

    let backup = crowded.client.remove_setting_with_backup("akon-money:metrics:impulse-cats:v1".into()).unwrap();
    assert!(crowded.client.oversized_values().unwrap().is_empty());
    let kinds: Vec<_> = crowded.client.automatic_backups().into_iter().map(|backup| backup.kind).collect();
    assert_eq!(kinds, vec![AutomaticBackupKind::BeforeSignUp]);
    assert!(std::path::Path::new(&backup).exists());
    crowded.client.sign_up("ana.cruz".into(), PASSPHRASE.as_bytes().to_vec()).unwrap();
}

#[test]
fn a_lost_answer_to_the_first_snapshot_commit_is_adopted_and_never_forces_a_join() {
    let server = server();
    let only = phone(&server, "r3-lost-commit", "203.0.113.50");
    only.spend(1_000, "before sign-up");
    *only.sender.lose_answer.lock().unwrap() = Some("/commit".into());
    only.client.sign_up("juan.delacruz".into(), PASSPHRASE.as_bytes().to_vec()).unwrap();
    only.spend(2_000, "after sign-up");

    let run = only.client.sync_now().unwrap();
    assert_eq!(run.pushed, 1);
    assert_eq!(only.client.status().unwrap().stopped, None);
    assert_eq!(only.expenses(), 2);
    let second = phone(&server, "r3-lost-commit-second", "203.0.113.51");
    second.sign_in(PASSPHRASE, SignInConfirmations::default()).unwrap();
    assert_eq!(second.expenses(), 2);
}

#[test]
fn a_sign_in_interrupted_after_a_revocation_resumes_on_its_own_in_the_next_process() {
    let server = server();
    let (first, _) = signed_up(&server, "r3-stop-resume");
    let second = phone(&server, "r3-stop-resume-second", "203.0.113.52");
    second.sign_in(PASSPHRASE, SignInConfirmations::default()).unwrap();
    let other = first.client.devices().unwrap().into_iter().find(|device| !device.current).unwrap();
    first.client.revoke_device(PASSPHRASE.as_bytes().to_vec(), other.device_id).unwrap();
    second.spend(333, "made while revoked");
    assert_eq!(refused(second.client.sync_now()), ErrorCode::SyncDeviceRevoked);

    second.sender.block_snapshots.store(true, Ordering::SeqCst);
    assert_eq!(refused(second.sign_in(PASSPHRASE, SignInConfirmations::default())), ErrorCode::SyncNetworkFailed);
    assert_eq!(second.state(), SyncStateOut::Resuming);
    let second = reopened(&server, second);
    second.client.sync_now().unwrap();
    assert_eq!(second.client.status().unwrap().stopped, None);
    assert_eq!(second.state(), SyncStateOut::SignedIn);
    first.client.sync_now().unwrap();
    assert_eq!(first.expenses(), 2);
}

#[test]
fn only_a_setting_no_screen_reads_can_be_removed_and_a_live_one_is_refused_without_a_backup() {
    let server = server();
    let crowded = phone(&server, "r5b-oversized-live", "203.0.113.60");
    let huge = "x".repeat(70_000);
    crowded.store.put_app_state("akon-money.categories".into(), huge.clone()).unwrap();
    crowded.store.put_app_state("akon-money:metrics:impulse-threshold:v1".into(), huge.clone()).unwrap();

    let oversized = crowded.client.oversized_values().unwrap();
    let removable: Vec<_> =
        oversized.iter().map(|value| (value.setting_key.clone().unwrap_or_default(), value.removable)).collect();
    assert!(removable.contains(&("akon-money.categories".to_string(), false)));
    assert!(removable.contains(&("akon-money:metrics:impulse-threshold:v1".to_string(), true)));

    assert_eq!(refused(crowded.client.remove_setting_with_backup("akon-money.categories".into())), ErrorCode::NotFound);
    assert!(crowded.client.automatic_backups().is_empty());
    let kept = crowded.store.list_app_state().unwrap();
    assert!(kept.iter().any(|entry| entry.key == "akon-money.categories" && entry.value == huge));
}

fn invite_server(mode: sync_server::invite::RegistrationMode) -> Server {
    let server = server();
    server.host.lock().unwrap().registration = sync_server::invite::Registration::Mode(mode);
    server
}

#[test]
fn a_sign_up_on_an_invite_server_needs_a_minted_code_and_a_used_one_is_refused() {
    let server = invite_server(sync_server::invite::RegistrationMode::Invite);
    let first = phone(&server, "invite-first", "203.0.113.70");
    let none = first.client.sign_up_with_invite("juan".into(), Vec::new(), PASSPHRASE.as_bytes().to_vec());
    assert_eq!(refused(none), ErrorCode::SyncInviteInvalid);
    let unknown = first.client.sign_up_with_invite(
        "juan".into(),
        b"00000-00000-00000-00000".to_vec(),
        PASSPHRASE.as_bytes().to_vec(),
    );
    assert_eq!(refused(unknown), ErrorCode::SyncInviteInvalid);
    let code = server.host.lock().unwrap().mint_invite(86_400_000).unwrap();
    let typed = code.to_written().to_lowercase().into_bytes();
    first.client.sign_up_with_invite("juan".into(), typed.clone(), PASSPHRASE.as_bytes().to_vec()).unwrap();
    assert_eq!(first.state(), SyncStateOut::SignedIn);
    let second = phone(&server, "invite-second", "203.0.113.71");
    let used = second.client.sign_up_with_invite("maria".into(), typed, PASSPHRASE.as_bytes().to_vec());
    assert_eq!(refused(used), ErrorCode::SyncInviteInvalid);
    assert_eq!(second.state(), SyncStateOut::SignedOut);
}

#[test]
fn a_typed_invite_that_is_not_a_code_is_refused_before_anything_is_sent() {
    let server = invite_server(sync_server::invite::RegistrationMode::Invite);
    let first = phone(&server, "invite-typo", "203.0.113.72");
    let typo = first.client.sign_up_with_invite("juan".into(), b"not a code".to_vec(), PASSPHRASE.as_bytes().to_vec());
    assert_eq!(refused(typo), ErrorCode::SyncInviteInvalid);
    assert_eq!(first.sender.calls(), 0);
}

#[test]
fn a_closed_server_and_a_taken_first_account_slot_refuse_with_registration_closed() {
    let closed = invite_server(sync_server::invite::RegistrationMode::Closed);
    let phone_one = phone(&closed, "closed", "203.0.113.73");
    let refused_here = phone_one.client.sign_up_with_invite("juan".into(), Vec::new(), PASSPHRASE.as_bytes().to_vec());
    assert_eq!(refused(refused_here), ErrorCode::SyncRegistrationClosed);
    let single = invite_server(sync_server::invite::RegistrationMode::FirstAccount);
    let owner = phone(&single, "first-owner", "203.0.113.74");
    owner.client.sign_up_with_invite("juan".into(), Vec::new(), PASSPHRASE.as_bytes().to_vec()).unwrap();
    let guest = phone(&single, "first-guest", "203.0.113.75");
    let late = guest.client.sign_up_with_invite("maria".into(), Vec::new(), PASSPHRASE.as_bytes().to_vec());
    assert_eq!(refused(late), ErrorCode::SyncRegistrationClosed);
}
