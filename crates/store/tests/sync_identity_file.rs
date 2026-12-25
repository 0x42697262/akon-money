//! The sealed identity and marks files on disk and the §8 write order of identity flows
//! (`docs/sync-protocol.md` §8, §14.7, §19.2), with the in-memory stand-in for AndroidKeyStore.
#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use rusqlite::Connection;
use store::models::NewExpense;
use store::sync::identity::{check_on_open, Identity, IdentityStatus};
use store::sync::identity_file::{
    commit_flow, sign_out, write_atomic, IdentityStore, MarksRead, IDENTITY_FILE_NAME, MARKS_FILE_NAME,
};
use support::{count, mem, now, scratch_dir, ACCOUNT, DEVICE_A, DEVICE_B};
use sync::crypto::SecretKey;
use sync::identity::{DeviceToken, IdentityFile, TestKeystoreSealer};
use sync::marks::Marks;

fn phone_keystore() -> TestKeystoreSealer {
    TestKeystoreSealer { device_key: SecretKey::from_bytes([0x31; 32]) }
}

fn tablet_keystore() -> TestKeystoreSealer {
    TestKeystoreSealer { device_key: SecretKey::from_bytes([0x32; 32]) }
}

fn identity(device_id: sync::Uuid) -> IdentityFile {
    IdentityFile {
        account_id: ACCOUNT,
        device_id,
        key_epoch: 1,
        device_token: DeviceToken::from_bytes([0x44; 32]),
        data_key: SecretKey::from_bytes([0x55; 32]),
    }
}

fn expense(amount_minor: u64) -> NewExpense {
    NewExpense { amount_minor, spent_at: "2026-07-07T12:00:00+08:00".into(), ..Default::default() }
}

fn signed_up(files: &IdentityStore) -> Connection {
    let mut conn = mem();
    store::write::expenses::create(&mut conn, &expense(100), now()).unwrap();
    commit_flow(&mut conn, files, &identity(DEVICE_A), |conn| {
        store::sync::account::sign_up(conn, ACCOUNT, DEVICE_A, now())
    })
    .unwrap();
    conn
}

#[test]
fn a_sign_up_commits_in_the_section_8_order_and_the_check_on_open_matches() {
    let dir = scratch_dir("identity_sign_up");
    let keystore = phone_keystore();
    let files = IdentityStore::new(&dir, &keystore);
    let mut conn = signed_up(&files);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_pending_identity"), 0, "step 3 deleted the pending row");
    let (named, file) = files.read();
    assert_eq!(named, Identity::Known { account_id: ACCOUNT, device_id: DEVICE_A });
    assert_eq!(file.unwrap().data_key.expose(), &[0x55; 32]);
    assert_eq!(check_on_open(&mut conn, &named).unwrap(), IdentityStatus::Match);
    assert!(!dir.join(format!("{IDENTITY_FILE_NAME}.tmp")).exists(), "no temporary file is left");
}

#[test]
fn the_sealed_files_never_hold_their_secrets_in_the_clear() {
    let dir = scratch_dir("identity_sealed");
    let keystore = phone_keystore();
    let files = IdentityStore::new(&dir, &keystore);
    files.write(&identity(DEVICE_A)).unwrap();
    let bytes = std::fs::read(dir.join(IDENTITY_FILE_NAME)).unwrap();
    assert!(!bytes.windows(32).any(|window| window == [0x55; 32]), "DK is sealed");
    assert!(!bytes.windows(32).any(|window| window == [0x44; 32]), "the token is sealed");
    assert!(!bytes.windows(16).any(|window| window == ACCOUNT.as_bytes()), "the ids are sealed too");
}

#[test]
fn an_unreadable_or_foreign_identity_file_is_unknown_and_never_destructive() {
    let dir = scratch_dir("identity_unreadable");
    let keystore = phone_keystore();
    let files = IdentityStore::new(&dir, &keystore);
    let mut conn = signed_up(&files);
    store::write::expenses::create(&mut conn, &expense(200), now()).unwrap();
    let outbox_before = support::outbox_len(&conn);
    let register_before = count(&conn, "SELECT COUNT(*) FROM sync_entity");
    let tablet = tablet_keystore();
    let foreign = IdentityStore::new(&dir, &tablet);
    assert_eq!(foreign.read().0, Identity::Unreadable, "a blob sealed on another device does not open");
    assert_eq!(check_on_open(&mut conn, &foreign.read().0).unwrap(), IdentityStatus::Unknown);
    std::fs::write(dir.join(IDENTITY_FILE_NAME), b"garbage").unwrap();
    assert_eq!(files.read().0, Identity::Unreadable);
    assert_eq!(check_on_open(&mut conn, &files.read().0).unwrap(), IdentityStatus::Unknown);
    assert_eq!(support::outbox_len(&conn), outbox_before);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_entity"), register_before);
    store::write::expenses::create(&mut conn, &expense(300), now()).unwrap();
    assert_eq!(support::outbox_len(&conn), outbox_before + 1, "edits are still captured");
    files.write(&identity(DEVICE_A)).unwrap();
    assert_eq!(check_on_open(&mut conn, &files.read().0).unwrap(), IdentityStatus::Match, "a later read succeeds");
}

#[test]
fn a_missing_identity_file_is_missing() {
    let dir = scratch_dir("identity_missing");
    let keystore = phone_keystore();
    let files = IdentityStore::new(&dir, &keystore);
    assert_eq!(files.read().0, Identity::Missing);
    assert!(files.read().1.is_none());
}

#[test]
fn a_crash_after_the_pending_row_or_after_the_file_is_resumed() {
    let dir = scratch_dir("identity_crash");
    let keystore = phone_keystore();
    let files = IdentityStore::new(&dir, &keystore);
    let mut conn = signed_up(&files);
    let crashed = commit_flow(&mut conn, &files, &identity(DEVICE_B), |_| -> Result<(), _> {
        Err(store::error::StoreError::Corrupt)
    });
    assert!(crashed.is_err());
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_pending_identity"), 1, "step 1 committed");
    let (named, _) = files.read();
    assert_eq!(named, Identity::Known { account_id: ACCOUNT, device_id: DEVICE_B }, "step 2 committed");
    assert_eq!(check_on_open(&mut conn, &named).unwrap(), IdentityStatus::Resume { file_written: true });
    files.write(&identity(DEVICE_A)).unwrap();
    assert_eq!(
        check_on_open(&mut conn, &files.read().0).unwrap(),
        IdentityStatus::Resume { file_written: false },
        "a pending row whose file was never written is dropped"
    );
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_pending_identity"), 0);
}

#[test]
fn sign_out_empties_the_sync_tables_then_deletes_the_identity_and_keeps_the_marks() {
    let dir = scratch_dir("identity_sign_out");
    let keystore = phone_keystore();
    let files = IdentityStore::new(&dir, &keystore);
    let mut conn = signed_up(&files);
    let marks = Marks { key_epoch: 1, wrap_p: (1, 1), passphrase_generation: 1, head_seq: 9, snapshot_base_seq: 0 };
    files.raise_marks(ACCOUNT, &marks).unwrap();
    sign_out(&mut conn, &files).unwrap();
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_account"), 0);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_entity"), 0);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM expenses"), 1, "local data stays");
    assert_eq!(files.read().0, Identity::Missing);
    assert_eq!(files.read_marks().file().marks(ACCOUNT), marks, "the marks survive sign-out");
}

#[test]
fn a_sign_out_interrupted_after_its_database_step_is_unknown() {
    let dir = scratch_dir("identity_sign_out_crash");
    let keystore = phone_keystore();
    let files = IdentityStore::new(&dir, &keystore);
    let mut conn = signed_up(&files);
    sign_out(&mut conn, &files).unwrap();
    files.write(&identity(DEVICE_A)).unwrap();
    assert_eq!(check_on_open(&mut conn, &files.read().0).unwrap(), IdentityStatus::Unknown);
}

#[test]
fn marks_only_rise_survive_a_restore_and_an_unreadable_marks_file_counts_as_none() {
    let dir = scratch_dir("identity_marks");
    let keystore = phone_keystore();
    let files = IdentityStore::new(&dir, &keystore);
    assert_eq!(files.read_marks(), MarksRead::Missing);
    let high = Marks { key_epoch: 2, wrap_p: (2, 3), passphrase_generation: 2, head_seq: 50, snapshot_base_seq: 20 };
    assert_eq!(files.raise_marks(ACCOUNT, &high).unwrap(), high);
    let lower = Marks { key_epoch: 2, head_seq: 10, ..Marks::default() };
    assert_eq!(files.raise_marks(ACCOUNT, &lower).unwrap(), high, "marks never go down");
    let mut conn = signed_up(&files);
    let backup = dir.join("backup.db");
    store::read::backup::snapshot_to_file(&conn, backup.to_str().unwrap()).unwrap();
    store::write::backup::restore_from_file(&mut conn, backup.to_str().unwrap(), now()).unwrap();
    assert_eq!(files.read_marks().file().marks(ACCOUNT), high, "a restore never touches the marks");
    std::fs::write(dir.join(MARKS_FILE_NAME), b"garbage").unwrap();
    assert_eq!(files.read_marks(), MarksRead::Unreadable);
    assert_eq!(files.raise_marks(ACCOUNT, &lower).unwrap(), lower, "the next raise rewrites it");
    assert_eq!(files.read_marks().file().marks(ACCOUNT), lower);
}

#[test]
fn an_atomic_write_replaces_the_whole_file_and_leaves_no_temporary_file() {
    let dir = scratch_dir("identity_atomic");
    let path = dir.join("file");
    write_atomic(&path, b"first version").unwrap();
    write_atomic(&path, b"second").unwrap();
    assert_eq!(std::fs::read(&path).unwrap(), b"second");
    let names: Vec<String> =
        std::fs::read_dir(&dir).unwrap().map(|entry| entry.unwrap().file_name().into_string().unwrap()).collect();
    assert_eq!(names, vec!["file".to_string()]);
}
