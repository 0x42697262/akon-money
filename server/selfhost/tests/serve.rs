//! The real `akon-sync serve` over HTTP with the app's real client code (the shared §19.3
//! harness): the registration modes, a backup and restore round trip, a kill during appends, and
//! the log lines (ADR 0031). The rest of the clock-free contract suite runs against the binary
//! through `contract-over-http.sh`.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing, clippy::panic)]

mod common;
#[path = "../../../crates/sync-server/tests/support/mod.rs"]
mod support;

use std::path::Path;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Arc;
use std::time::Duration;

use common::{akon, data_dir, errors, mint, path, setup, start, text, Running};
use support::{append, cheap_registration, envelope, head, pull, random_uuid, Server, Session, PASSPHRASE};
use sync::invite::InviteCode;
use sync::keys::WrapVersion;
use sync::opaque::ServerKey;
use sync::transport;
use sync::wire::{Bytes, RegisterFinishRequest, RegisterFinishResponse, RegisterStartRequest, WireError};

const BUCKET: usize = 1_024;
const PHONE_IP: &str = "203.0.113.10";

fn client(running: &Running, key: &ServerKey) -> Server {
    Server::remote(&running.address, ServerKey(key.0))
}

/// A sign-up with `invite`, through the same requests the app sends.
fn sign_up(server: &Server, name: &str, invite: Option<&str>) -> Result<Session, WireError> {
    let code = invite.map(|text| InviteCode::parse(text).unwrap());
    let upload = cheap_registration(server, name, PASSPHRASE, |request| {
        let body = RegisterStartRequest { account_name: name.into(), registration_request: Bytes(request) };
        support::call(
            server,
            &transport::with_invite(transport::register_start(&body).unwrap(), code.as_ref()),
            PHONE_IP,
        )
    })?;
    let account_id = random_uuid();
    let device_id = random_uuid();
    let (wrap_p, wrap_r) = support::test_wraps(account_id, 1, WrapVersion { version: 1, generation: 1 }, 1);
    let body = RegisterFinishRequest {
        account_id,
        account_name: name.into(),
        registration_upload: Bytes(upload),
        wrap_p: Bytes(wrap_p),
        wrap_r: Bytes(wrap_r),
        recovery_auth_hash: Bytes(vec![0x11; 32]),
        ksf_version: 1,
        device: support::device_info(device_id),
    };
    let request = transport::with_invite(transport::register_finish(&body).unwrap(), code.as_ref());
    let answer: RegisterFinishResponse = support::call(server, &request, PHONE_IP)?;
    Ok(Session { name: name.into(), account_id, device_id, token: answer.device_token.0, ip: PHONE_IP.into() })
}

fn push(server: &Server, session: &Session, base_seq: u64, device_seq: u64) -> Result<u64, WireError> {
    let op = envelope(session, random_uuid(), device_seq, 1, BUCKET);
    append(server, session, base_seq, vec![op]).map(|stored| stored.head_seq)
}

fn started(name: &str, extra: &[&str]) -> (std::path::PathBuf, ServerKey, Running) {
    let dir = data_dir(name);
    let key = setup(&dir);
    let running = start(&dir, extra);
    (dir, key, running)
}

#[test]
fn an_invite_server_takes_a_minted_code_once_and_refuses_a_sign_up_without_one() {
    let (dir, key, running) = started("serve-invite", &[]);
    let server = client(&running, &key);
    assert_eq!(sign_up(&server, "juan", None).unwrap_err(), WireError::InviteInvalid);
    let code = mint(&dir);
    let juan = sign_up(&server, "juan", Some(&code)).unwrap();
    assert_eq!(head(&server, &juan).unwrap().head_seq, 0);
    assert_eq!(sign_up(&server, "maria", Some(&code)).unwrap_err(), WireError::InviteInvalid);
    let listed = text(&akon(&["invite", "--data-dir", path(&dir), "--list"]));
    assert!(listed.contains(&format!("by account {}", juan.account_id)), "{listed}");
}

#[test]
fn a_first_account_server_takes_one_account_and_a_closed_server_none() {
    let (_, key, running) = started("serve-first", &["--registration", "first-account"]);
    let server = client(&running, &key);
    sign_up(&server, "juan", None).unwrap();
    assert_eq!(sign_up(&server, "maria", None).unwrap_err(), WireError::RegistrationClosed);
    drop(running);
    let (dir, key, running) = started("serve-closed", &["--registration", "closed"]);
    let server = client(&running, &key);
    let code = mint(&dir);
    assert_eq!(sign_up(&server, "juan", Some(&code)).unwrap_err(), WireError::RegistrationClosed);
}

#[test]
fn the_log_has_one_line_per_request_with_method_route_status_and_duration_only() {
    let (dir, key, running) = started("serve-log", &[]);
    let server = client(&running, &key);
    let code = mint(&dir);
    let juan = sign_up(&server, "juan", Some(&code)).unwrap();
    push(&server, &juan, 0, 1).unwrap();
    std::thread::sleep(Duration::from_millis(200));
    let log = running.log();
    let requests: Vec<&String> = log.iter().filter(|line| line.starts_with("method=")).collect();
    assert_eq!(requests.len(), 3, "{log:?}");
    for line in &requests {
        let keys: Vec<&str> = line.split(' ').map(|pair| pair.split('=').next().unwrap()).collect();
        assert_eq!(keys, ["method", "route", "status", "ms"], "{line}");
    }
    let all = log.join("\n");
    let token = Bytes::encode(&juan.token);
    assert!(!all.contains(&token) && !all.contains(&juan.account_id.to_string()), "{all}");
    assert!(!all.contains(InviteCode::parse(&code).unwrap().canonical()) && !all.contains(&code), "{all}");
    assert!(requests[2].starts_with("method=POST route=ops/append status=200 ms="), "{}", requests[2]);
}

fn backup(dir: &Path, into: &Path, keep: &str) -> String {
    let output = akon(&["backup", "--data-dir", path(dir), path(into), "--keep", keep]);
    assert!(output.status.success(), "{}", errors(&output));
    text(&output)
}

#[test]
fn a_backup_taken_while_serving_restores_the_server_to_that_moment() {
    let (dir, key, mut running) = started("serve-backup", &[]);
    let backups = data_dir("serve-backup-copies");
    let server = client(&running, &key);
    let juan = sign_up(&server, "juan", Some(&mint(&dir))).unwrap();
    push(&server, &juan, 0, 1).unwrap();
    push(&server, &juan, 1, 2).unwrap();
    let copy = backup(&dir, &backups, "2");
    push(&server, &juan, 2, 3).unwrap();
    assert_eq!(head(&server, &juan).unwrap().head_seq, 3);
    let refused = akon(&["restore", "--data-dir", path(&dir), &copy]);
    assert!(!refused.status.success(), "restore must refuse while serve runs");
    assert!(errors(&refused).contains("stop `akon-sync serve` first"), "{}", errors(&refused));
    running.kill();
    let checked = akon(&["check", "--data-dir", path(&dir), "--file", &copy]);
    assert!(text(&checked).contains("(1 accounts)"), "{}", text(&checked));
    let restored = akon(&["restore", "--data-dir", path(&dir), &copy]);
    assert!(restored.status.success(), "{}", errors(&restored));
    assert!(dir.join("sync.db.before-restore").exists());
    let running = start(&dir, &[]);
    let server = client(&running, &key);
    assert_eq!(head(&server, &juan).unwrap().head_seq, 2);
    assert_eq!(pull(&server, &juan, 0).unwrap().ops.len(), 2);
    let mode = std::os::unix::fs::PermissionsExt::mode(&std::fs::metadata(&copy).unwrap().permissions());
    assert_eq!(mode & 0o777, 0o600);
}

#[test]
fn backups_keep_only_the_newest_ones() {
    let dir = data_dir("serve-rotation");
    mint(&dir);
    let backups = data_dir("serve-rotation-copies");
    let mut written = Vec::new();
    for _ in 0..3 {
        written.push(backup(&dir, &backups, "2"));
        std::thread::sleep(Duration::from_millis(1_100));
    }
    std::fs::write(backups.join("notes.txt"), "kept").unwrap();
    let mut left: Vec<String> =
        std::fs::read_dir(&backups).unwrap().map(|entry| entry.unwrap().path().display().to_string()).collect();
    left.sort();
    let mut expected = vec![written[1].clone(), written[2].clone(), backups.join("notes.txt").display().to_string()];
    expected.sort();
    assert_eq!(left, expected);
}

#[test]
fn a_server_killed_during_appends_keeps_every_acknowledged_op_and_a_sound_database() {
    let (dir, key, mut running) = started("serve-crash", &[]);
    let server = client(&running, &key);
    let juan = Arc::new(sign_up(&server, "juan", Some(&mint(&dir))).unwrap());
    let acknowledged = Arc::new(AtomicU64::new(0));
    let address = running.address.clone();
    let writer = {
        let (juan, acknowledged, key) = (Arc::clone(&juan), Arc::clone(&acknowledged), ServerKey(key.0));
        std::thread::spawn(move || {
            let server = Server::remote(&address, key);
            let mut seq = 0;
            loop {
                let pushed =
                    std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| push(&server, &juan, seq, seq + 1)));
                match pushed {
                    Ok(Ok(head)) => {
                        seq = head;
                        acknowledged.store(head, Ordering::SeqCst);
                    }
                    _ => return,
                }
            }
        })
    };
    std::thread::sleep(Duration::from_millis(1_500));
    running.kill();
    let _ended = writer.join();
    let last = acknowledged.load(Ordering::SeqCst);
    assert!(last > 0, "no append was acknowledged before the kill");
    let checked = akon(&["check", "--data-dir", path(&dir)]);
    assert!(checked.status.success(), "{}", errors(&checked));
    let running = start(&dir, &[]);
    let server = client(&running, &key);
    let after = head(&server, &juan).unwrap().head_seq;
    assert!(after >= last, "acknowledged {last}, after the restart {after}");
    let mut seqs = Vec::new();
    let mut cursor = 0;
    while cursor < after {
        let page = pull(&server, &juan, cursor).unwrap();
        seqs.extend(page.ops.iter().map(|op| op.seq));
        cursor = page.ops.last().map_or(after, |op| op.seq);
    }
    assert_eq!(seqs, (1..=after).collect::<Vec<_>>());
    assert_eq!(push(&server, &juan, after, after + 1).unwrap(), after + 1);
}

#[test]
fn the_owner_lists_the_accounts_and_deletes_one_made_with_a_leaked_invite() {
    let (dir, key, running) = started("serve-account", &[]);
    let server = client(&running, &key);
    let stranger = sign_up(&server, "juan", Some(&mint(&dir))).unwrap();
    let maria = sign_up(&server, "maria", Some(&mint(&dir))).unwrap();
    let listed = akon(&["account", "--data-dir", path(&dir)]);
    assert!(listed.status.success(), "{}", errors(&listed));
    let id = stranger.account_id.to_string();
    assert!(
        text(&listed).lines().any(|line| line.starts_with(&format!("{id}  juan")) && line.contains("  created ")),
        "{}",
        text(&listed)
    );
    let deleted = akon(&["account", "--data-dir", path(&dir), "--delete", &id]);
    assert!(deleted.status.success(), "{}", errors(&deleted));
    assert_eq!(head(&server, &stranger).unwrap_err(), WireError::Unauthenticated);
    assert_eq!(head(&server, &maria).unwrap().head_seq, 0);
    sign_up(&server, "juan", Some(&mint(&dir))).expect("the name is free again");
    let listed = text(&akon(&["account", "--data-dir", path(&dir)]));
    assert!(!listed.contains(&id), "{listed}");
    let again = akon(&["account", "--data-dir", path(&dir), "--delete", &id]);
    assert!(!again.status.success());
    assert!(errors(&again).contains(&format!("no account {id}")), "{}", errors(&again));
}
