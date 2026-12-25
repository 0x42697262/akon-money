//! Round 2 (gate B M3, L2, L3): the §8 commit order of identity flows and sign-out pinned by
//! failures injected at each step, and a marks file that is unreadable for a while.
#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use std::cell::Cell;

use rusqlite::Connection;
use store::models::NewExpense;
use store::sync::identity::{check_on_open, Identity, IdentityStatus};
use store::sync::identity_file::{commit_flow, sign_out, IdentityStore};
use support::{count, mem, now, scratch_dir, ACCOUNT, DEVICE_A, DEVICE_B};
use sync::crypto::SecretKey;
use sync::identity::{DeviceToken, IdentityFile, SealFailed, Sealer, TestKeystoreSealer};
use sync::marks::Marks;
use zeroize::Zeroizing;

/// The test keystore, with switches that make sealing or unsealing fail (a keystore error).
struct FlakyKeystore {
    inner: TestKeystoreSealer,
    fail_seal: Cell<bool>,
    fail_unseal: Cell<bool>,
}

impl FlakyKeystore {
    fn new() -> Self {
        Self {
            inner: TestKeystoreSealer { device_key: SecretKey::from_bytes([0x51; 32]) },
            fail_seal: Cell::new(false),
            fail_unseal: Cell::new(false),
        }
    }
}

impl Sealer for FlakyKeystore {
    fn seal(&self, plaintext: &[u8]) -> Result<Vec<u8>, SealFailed> {
        if self.fail_seal.get() {
            return Err(SealFailed);
        }
        self.inner.seal(plaintext)
    }

    fn unseal(&self, sealed: &[u8]) -> Result<Zeroizing<Vec<u8>>, SealFailed> {
        if self.fail_unseal.get() {
            return Err(SealFailed);
        }
        self.inner.unseal(sealed)
    }
}

fn identity(device_id: sync::Uuid) -> IdentityFile {
    IdentityFile {
        account_id: ACCOUNT,
        device_id,
        key_epoch: 1,
        device_token: DeviceToken::from_bytes([0x52; 32]),
        data_key: SecretKey::from_bytes([0x53; 32]),
    }
}

fn signed_up(files: &IdentityStore) -> Connection {
    let mut conn = mem();
    commit_flow(&mut conn, files, &identity(DEVICE_A), |conn| {
        store::sync::account::sign_up(conn, ACCOUNT, DEVICE_A, now())
    })
    .unwrap();
    let expense = NewExpense { amount_minor: 100, spent_at: "2026-07-07T12:00:00+08:00".into(), ..Default::default() };
    store::write::expenses::create(&mut conn, &expense, now()).unwrap();
    conn
}

#[test]
fn the_pending_row_commits_before_the_identity_file_is_written() {
    let dir = scratch_dir("order_pending_first");
    let keystore = FlakyKeystore::new();
    let files = IdentityStore::new(&dir, &keystore);
    let mut conn = signed_up(&files);
    keystore.fail_seal.set(true);
    let failed = commit_flow(&mut conn, &files, &identity(DEVICE_B), |_| -> Result<(), _> {
        panic!("step 3 never runs when step 2 failed")
    });
    assert!(failed.is_err());
    keystore.fail_seal.set(false);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_pending_identity"), 1, "step 1 committed before step 2 ran");
    let named = files.read().0;
    assert_eq!(named, Identity::Known { account_id: ACCOUNT, device_id: DEVICE_A }, "the old file is untouched");
    assert_eq!(check_on_open(&mut conn, &named).unwrap(), IdentityStatus::Resume { file_written: false });
    assert_eq!(support::outbox_len(&conn), 1, "resume keeps the outbox: never a mismatch");
    assert_eq!(check_on_open(&mut conn, &named).unwrap(), IdentityStatus::Match);
}

#[test]
fn sign_out_deletes_the_identity_file_only_after_its_database_step_committed() {
    let dir = scratch_dir("order_sign_out");
    let keystore = FlakyKeystore::new();
    let files = IdentityStore::new(&dir, &keystore);
    let mut conn = signed_up(&files);
    conn.execute_batch(
        "CREATE TEMP TRIGGER fail_sign_out BEFORE DELETE ON sync_account BEGIN SELECT RAISE(ABORT, 'injected'); END;",
    )
    .unwrap();
    assert!(sign_out(&mut conn, &files).is_err());
    assert_eq!(files.read().0, Identity::Known { account_id: ACCOUNT, device_id: DEVICE_A }, "the file stays");
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_account"), 1);
    assert_eq!(check_on_open(&mut conn, &files.read().0).unwrap(), IdentityStatus::Match);
}

#[test]
fn a_transiently_unreadable_marks_file_is_kept_and_merged_back_once_it_opens() {
    let dir = scratch_dir("order_marks_kept");
    let keystore = FlakyKeystore::new();
    let files = IdentityStore::new(&dir, &keystore);
    let high = Marks { key_epoch: 3, wrap_p: (3, 4), passphrase_generation: 3, head_seq: 70, snapshot_base_seq: 40 };
    files.raise_marks(ACCOUNT, &high).unwrap();
    let other_account = sync::Uuid::from_u128(0x99);
    files.raise_marks(other_account, &Marks { key_epoch: 1, head_seq: 5, ..Marks::default() }).unwrap();
    keystore.fail_unseal.set(true);
    let page = Marks { key_epoch: 3, head_seq: 72, ..Marks::default() };
    files.raise_marks(ACCOUNT, &page).unwrap();
    keystore.fail_unseal.set(false);
    let merged = files.read_marks().file();
    assert_eq!(merged.marks(ACCOUNT), Marks { head_seq: 72, ..high }, "the W_p pair and the generation survive");
    assert_eq!(merged.marks(other_account).head_seq, 5, "other accounts' marks survive");
    files.raise_marks(ACCOUNT, &page).unwrap();
    let names: Vec<String> =
        std::fs::read_dir(&dir).unwrap().map(|entry| entry.unwrap().file_name().into_string().unwrap()).collect();
    assert!(
        !names.iter().any(|name| name.contains("unreadable")),
        "the kept copy is folded in, then removed: {names:?}"
    );
}

#[test]
fn two_raises_in_a_row_during_a_keystore_outage_keep_the_wrap_marks() {
    let dir = scratch_dir("order_marks_two_raises");
    let keystore = FlakyKeystore::new();
    let files = IdentityStore::new(&dir, &keystore);
    let full = Marks { key_epoch: 3, wrap_p: (3, 4), passphrase_generation: 3, head_seq: 70, snapshot_base_seq: 40 };
    files.raise_marks(ACCOUNT, &full).unwrap();
    keystore.fail_unseal.set(true);
    for head_seq in [71, 72, 73] {
        files.raise_marks(ACCOUNT, &Marks { key_epoch: 3, head_seq, ..Marks::default() }).unwrap();
    }
    keystore.fail_unseal.set(false);
    let marks = files.read_marks().file().marks(ACCOUNT);
    assert_eq!((marks.wrap_p, marks.passphrase_generation), ((3, 4), 3), "the outage erased nothing");
    assert_eq!(marks.head_seq, 73);
}

fn full_marks() -> Marks {
    Marks { key_epoch: 3, wrap_p: (3, 4), passphrase_generation: 3, head_seq: 70, snapshot_base_seq: 40 }
}

fn file_names(dir: &std::path::Path) -> Vec<String> {
    let mut names: Vec<String> =
        std::fs::read_dir(dir).unwrap().map(|entry| entry.unwrap().file_name().into_string().unwrap()).collect();
    names.sort();
    names
}

#[test]
fn a_kept_copy_that_never_opens_does_not_block_keeping_the_next_outages_file() {
    let dir = scratch_dir("order_marks_dead_kept");
    let keystore = FlakyKeystore::new();
    let files = IdentityStore::new(&dir, &keystore);
    std::fs::write(dir.join("sync-marks"), b"sealed under a key the OS invalidated").unwrap();
    files.raise_marks(ACCOUNT, &full_marks()).unwrap();
    keystore.fail_unseal.set(true);
    files.raise_marks(ACCOUNT, &Marks { key_epoch: 3, head_seq: 71, ..Marks::default() }).unwrap();
    keystore.fail_unseal.set(false);
    let marks = files.read_marks().file().marks(ACCOUNT);
    assert_eq!((marks.wrap_p, marks.passphrase_generation), ((3, 4), 3), "the outage erased nothing");
    assert_eq!(marks.head_seq, 71);
}

#[test]
fn dead_kept_copies_are_set_aside_with_their_bytes_so_every_later_outage_keeps_its_file() {
    let dir = scratch_dir("order_marks_two_dead_kept");
    let keystore = FlakyKeystore::new();
    let files = IdentityStore::new(&dir, &keystore);
    for dead in [b"first invalidated key".as_slice(), b"second invalidated key".as_slice()] {
        std::fs::write(dir.join("sync-marks"), dead).unwrap();
        files.raise_marks(ACCOUNT, &full_marks()).unwrap();
        files.raise_marks(ACCOUNT, &full_marks()).unwrap();
    }
    keystore.fail_unseal.set(true);
    for head_seq in [71, 72] {
        files.raise_marks(ACCOUNT, &Marks { key_epoch: 3, head_seq, ..Marks::default() }).unwrap();
    }
    keystore.fail_unseal.set(false);
    let marks = files.read_marks().file().marks(ACCOUNT);
    assert_eq!((marks.wrap_p, marks.passphrase_generation), ((3, 4), 3), "the outage erased nothing");
    assert_eq!(marks.head_seq, 72);
    let kept: Vec<Vec<u8>> = file_names(&dir)
        .iter()
        .filter(|name| name.as_str() != "sync-marks" && name.starts_with("sync-marks"))
        .map(|name| std::fs::read(dir.join(name)).unwrap())
        .collect();
    assert!(kept.contains(&b"first invalidated key".to_vec()), "never discarded: {:?}", file_names(&dir));
    assert!(kept.contains(&b"second invalidated key".to_vec()), "never discarded: {:?}", file_names(&dir));
}
