//! No secret reaches the database, `app_state`, a `.db` backup, an error's text or a `Debug`
//! print (`AGENTS.md` sync rules, `docs/sync-protocol.md` §6, §14.7): a whole signed-in life of a
//! device (sign-up through the §8 write order, edits, a sealed push and pull, an encrypted
//! snapshot, a backup and a restore) is run with known secrets, then every byte it wrote is
//! scanned for them, raw, in hex and as text.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

mod support;

use rusqlite::Connection;
use store::models::NewExpense;
use store::sync::apply::{apply_sealed_page, PullContext, SealedOp, SealedPage};
use store::sync::identity_file::{commit_flow, IdentityStore};
use support::sim::{zone, Server};
use support::{later, mem, now, scratch_dir, ACCOUNT, DEVICE_A, DEVICE_B};
use sync::crypto::SecretKey;
use sync::envelope::AeadSealer;
use sync::error::{SyncError, TamperCheck};
use sync::identity::{DeviceToken, IdentityFile, TestKeystoreSealer};
use sync::keys::{seal_wrap, EpochKeys, ExportKey, WrapKind, WrapVersion};
use sync::marks::Marks;
use sync::passphrase::Passphrase;
use sync::recovery::RecoveryKey;
use sync::snapshot_crypto::{seal_snapshot, SnapshotPlace};

const PASSPHRASE: &str = "lighthouse keepers count waves at dusk";

struct Secrets {
    data_key: SecretKey,
    export_key: ExportKey,
    recovery: RecoveryKey,
    token: DeviceToken,
    wrap_p: Vec<u8>,
    wrap_r: Vec<u8>,
}

fn secrets() -> Secrets {
    let data_key = SecretKey::random().unwrap();
    let export_key = ExportKey::from_bytes(&sync::crypto::random_bytes::<64>().unwrap());
    let recovery = RecoveryKey::generate().unwrap();
    let token = DeviceToken::from_bytes(sync::crypto::random_bytes().unwrap());
    let version = WrapVersion { version: 1, generation: 1 };
    let wrap_p =
        seal_wrap(WrapKind::Passphrase, &export_key.wrap_key().unwrap(), ACCOUNT, 1, version, &data_key).unwrap();
    let wrap_r = seal_wrap(WrapKind::Recovery, &recovery.wrap_key().unwrap(), ACCOUNT, 1, version, &data_key).unwrap();
    Secrets { data_key, export_key, recovery, token, wrap_p, wrap_r }
}

fn hex(bytes: &[u8]) -> Vec<u8> {
    bytes.iter().flat_map(|byte| format!("{byte:02x}").into_bytes()).collect()
}

/// Every form a secret could take in bytes that leave the sealed files.
fn needles(secrets: &Secrets) -> Vec<(&'static str, Vec<u8>)> {
    let keys = EpochKeys::derive(1, &secrets.data_key).unwrap();
    let mut needles = Vec::new();
    let raw: [(&'static str, Vec<u8>); 10] = [
        ("DK", secrets.data_key.expose().to_vec()),
        ("K_op", keys.op.expose().to_vec()),
        ("K_snap", keys.snapshot.expose().to_vec()),
        ("export_key", secrets.export_key.expose().to_vec()),
        ("K_wrap_p", secrets.export_key.wrap_key().unwrap().expose().to_vec()),
        ("recovery key", secrets.recovery.expose().to_vec()),
        ("auth_r", secrets.recovery.auth().unwrap().expose().to_vec()),
        ("device token", secrets.token.expose().to_vec()),
        ("W_p", secrets.wrap_p.clone()),
        ("W_r", secrets.wrap_r.clone()),
    ];
    for (name, bytes) in raw {
        needles.push((name, hex(&bytes)));
        needles.push((name, bytes));
    }
    needles.push(("passphrase", PASSPHRASE.as_bytes().to_vec()));
    needles.push(("recovery key, written", secrets.recovery.to_written().as_bytes().to_vec()));
    needles
}

fn assert_absent(what: &str, haystack: &[u8], needles: &[(&'static str, Vec<u8>)]) {
    for (name, needle) in needles {
        assert!(!haystack.windows(needle.len()).any(|window| window == needle.as_slice()), "{name} found in {what}");
    }
}

fn expense(amount_minor: u64, notes: &str) -> NewExpense {
    NewExpense { amount_minor, notes: notes.into(), spent_at: "2026-07-07T12:00:00+08:00".into(), ..Default::default() }
}

fn pulled(conn: &Connection) -> u64 {
    store::sync::account::load(conn).unwrap().unwrap().pulled_seq
}

#[test]
fn a_whole_signed_in_life_writes_no_secret_anywhere_outside_the_sealed_files() {
    let secrets = secrets();
    let needles = needles(&secrets);
    let dir = scratch_dir("secrets");
    let db_path = dir.join("akon.db");
    let mut phone = store::db::open(db_path.to_str().unwrap(), now()).unwrap();
    store::write::expenses::create(&mut phone, &expense(100, "before sign-up"), now()).unwrap();
    let keystore = TestKeystoreSealer { device_key: SecretKey::random().unwrap() };
    let files = IdentityStore::new(&dir, &keystore);
    let identity = IdentityFile {
        account_id: ACCOUNT,
        device_id: DEVICE_A,
        key_epoch: 1,
        device_token: secrets.token.clone(),
        data_key: secrets.data_key.clone(),
    };
    commit_flow(&mut phone, &files, &identity, |conn| store::sync::account::sign_up(conn, ACCOUNT, DEVICE_A, now()))
        .unwrap();
    let keys = EpochKeys::derive(1, &secrets.data_key).unwrap();
    let sealer = AeadSealer::new(keys.clone());
    let mut server = Server::default();
    let snapshot = store::sync::snapshot::build(&phone, false).unwrap();
    let snapshot_id = server.commit_snapshot(None, snapshot.clone()).unwrap();
    store::sync::snapshot::committed(&mut phone, &snapshot_id, &snapshot).unwrap();
    let place = SnapshotPlace {
        account_id: ACCOUNT,
        snapshot_id: sync::ids::parse_canonical(&snapshot_id).unwrap(),
        key_epoch: 1,
        base_seq: snapshot.base_seq,
    };
    let chunks = seal_snapshot(&keys, &place, &snapshot).unwrap();
    store::write::expenses::create(&mut phone, &expense(200, "after sign-up"), later(1)).unwrap();
    store::write::app_state::put(&mut phone, "akon-money:theme:v1", "dark", later(1)).unwrap();
    let envelopes = store::sync::outbox::sealed_pending(&phone, 500, &sealer).unwrap();
    let acks = server.append(pulled(&phone), &envelopes).unwrap();
    store::sync::outbox::acknowledge(&mut phone, &acks).unwrap();

    let mut tablet = mem();
    let zone = zone();
    let context = PullContext { zone: &zone, revoked: Vec::new(), at_head: true };
    store::sync::snapshot::join(&mut tablet, ACCOUNT, DEVICE_B, &snapshot, &snapshot_id, &context, now()).unwrap();
    let ops: Vec<SealedOp> =
        server.log.iter().map(|op| SealedOp { seq: op.seq, envelope: op.envelope.clone() }).collect();
    let page = SealedPage { ops: &ops, head_seq: server.head() };
    let (_, marks) = apply_sealed_page(&mut tablet, &page, &sealer, &Marks::default(), &context, later(2)).unwrap();
    files.raise_marks(ACCOUNT, &marks).unwrap();

    let backup = dir.join("backup.db");
    store::read::backup::snapshot_to_file(&phone, backup.to_str().unwrap()).unwrap();
    store::write::backup::restore_from_file(&mut phone, backup.to_str().unwrap(), later(3)).unwrap();
    drop(phone);

    for entry in std::fs::read_dir(&dir).unwrap() {
        let path = entry.unwrap().path();
        let bytes = std::fs::read(&path).unwrap();
        assert_absent(&path.display().to_string(), &bytes, &needles);
    }
    for op in &server.log {
        assert_absent("an envelope on the server", &op.envelope, &needles);
    }
    for chunk in &chunks {
        assert_absent("a snapshot chunk", chunk, &needles);
    }
    let reopened = Connection::open(&db_path).unwrap();
    let mut statement = reopened.prepare("SELECT key || char(0) || value FROM app_state").unwrap();
    let app_state: Vec<String> = statement.query_map([], |row| row.get(0)).unwrap().map(Result::unwrap).collect();
    assert_absent("app_state", app_state.join("\n").as_bytes(), &needles);
    let mut statement = tablet.prepare("SELECT payload FROM sync_entity").unwrap();
    let register: Vec<String> = statement.query_map([], |row| row.get(0)).unwrap().map(Result::unwrap).collect();
    assert_absent("the tablet's register", register.join("\n").as_bytes(), &needles);
}

#[test]
fn no_debug_print_error_text_or_ffi_detail_carries_a_secret() {
    let secrets = secrets();
    let needles = needles(&secrets);
    let identity = IdentityFile {
        account_id: ACCOUNT,
        device_id: DEVICE_A,
        key_epoch: 1,
        device_token: secrets.token.clone(),
        data_key: secrets.data_key.clone(),
    };
    let printed = format!(
        "{identity:?} {:?} {:?} {:?} {:?} {:?}",
        secrets.data_key,
        secrets.export_key,
        secrets.recovery,
        Passphrase::normalize(PASSPHRASE),
        EpochKeys::derive(1, &secrets.data_key).unwrap(),
    );
    assert_absent("a Debug print", printed.as_bytes(), &needles);
    for number in secrets.data_key.expose() {
        assert!(!printed.contains(&format!(", {number}, ")), "a byte list was printed");
    }
    let errors = [
        SyncError::TamperSuspected { check: TamperCheck::Aead },
        SyncError::LoginFailed,
        SyncError::RecoveryKeyTypo,
        SyncError::PassphraseWeak,
        SyncError::ServerKeyMismatch,
        SyncError::CryptoFailed,
    ];
    for error in errors {
        let store_error = store::error::StoreError::Sync(error);
        let text = format!("{error} {error:?} {} {store_error} {store_error:?}", error.code_name());
        assert_absent("an error's text", text.as_bytes(), &needles);
        assert!(!text.contains(PASSPHRASE));
    }
}
