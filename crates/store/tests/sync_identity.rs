#![allow(clippy::unwrap_used, clippy::expect_used)]

mod support;

use store::sync::identity::{check_on_open, Identity, IdentityStatus};
use support::{count, mem, now, sign_up, ACCOUNT, DEVICE_A, DEVICE_B};
use sync::Uuid;

const OTHER_ACCOUNT: Uuid = Uuid::from_u128(0x7777_0000_0000_4000_8000_0000_0000_0001);

fn signed_in() -> rusqlite::Connection {
    let mut conn = mem();
    sign_up(&mut conn, DEVICE_A);
    store::write::app_state::put(&mut conn, "akon-money:theme-mode:v1", "dark", now()).unwrap();
    conn
}

fn known(account: Uuid, device: Uuid) -> Identity {
    Identity::Known { account_id: account, device_id: device }
}

#[test]
fn a_matching_identity_syncs_as_normal() {
    let mut conn = signed_in();
    assert_eq!(check_on_open(&mut conn, &known(ACCOUNT, DEVICE_A)).unwrap(), IdentityStatus::Match);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_outbox"), 1);
}

#[test]
fn an_unknown_identity_keeps_everything_and_capture_goes_on() {
    for identity in [Identity::Missing, Identity::Unreadable] {
        let mut conn = signed_in();
        assert_eq!(check_on_open(&mut conn, &identity).unwrap(), IdentityStatus::Unknown);
        store::write::app_state::put(&mut conn, "akon-money:theme-mode:v1", "light", now()).unwrap();
        assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_outbox"), 2);
        assert_eq!(check_on_open(&mut conn, &known(ACCOUNT, DEVICE_A)).unwrap(), IdentityStatus::Match);
    }
    let mut empty = mem();
    assert_eq!(check_on_open(&mut empty, &known(ACCOUNT, DEVICE_A)).unwrap(), IdentityStatus::Unknown);
    assert_eq!(check_on_open(&mut empty, &Identity::Missing).unwrap(), IdentityStatus::SignedOut);
}

#[test]
fn a_pending_identity_or_a_former_id_means_resume_never_mismatch() {
    let mut conn = signed_in();
    store::sync::rejoin::begin(&mut conn, OTHER_ACCOUNT, DEVICE_B).unwrap();
    assert_eq!(
        check_on_open(&mut conn, &known(OTHER_ACCOUNT, DEVICE_B)).unwrap(),
        IdentityStatus::Resume { file_written: true }
    );
    assert_eq!(
        check_on_open(&mut conn, &known(ACCOUNT, DEVICE_A)).unwrap(),
        IdentityStatus::Resume { file_written: false }
    );
    assert_eq!(
        count(&conn, "SELECT COUNT(*) FROM sync_pending_identity"),
        0,
        "an unwritten file deletes the pending row"
    );
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_entity") > 0, true);
    conn.execute("INSERT INTO sync_former_ids (device_id) VALUES (?1)", [DEVICE_B.to_string()]).unwrap();
    assert_eq!(
        check_on_open(&mut conn, &known(ACCOUNT, DEVICE_B)).unwrap(),
        IdentityStatus::Resume { file_written: false }
    );
}

#[test]
fn only_a_readable_identity_of_another_account_or_device_is_a_mismatch_and_empties_sync_tables() {
    let mut conn = signed_in();
    assert_eq!(check_on_open(&mut conn, &known(OTHER_ACCOUNT, DEVICE_A)).unwrap(), IdentityStatus::Mismatch);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_account"), 0);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_entity"), 0);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_outbox"), 0);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM app_state WHERE value = 'dark'"), 1, "the data stays");
    let mut other_device = signed_in();
    assert_eq!(check_on_open(&mut other_device, &known(ACCOUNT, DEVICE_B)).unwrap(), IdentityStatus::Mismatch);
}

#[test]
fn a_stage_without_a_pending_identity_is_deleted_on_open() {
    let mut conn = signed_in();
    conn.execute(
        "INSERT INTO sync_rejoin_stage (kind, id, hlc, deleted, payload) VALUES ('tag', 'x', 'y', 0, '{}')",
        [],
    )
    .unwrap();
    check_on_open(&mut conn, &known(ACCOUNT, DEVICE_A)).unwrap();
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_rejoin_stage"), 0);
    assert_eq!(count(&conn, "SELECT COUNT(*) FROM sync_entity") > 0, true);
}
