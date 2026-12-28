//! The admin tools and the server's start-up checks, through the real binary (ADR 0031).
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing, clippy::panic)]

mod common;

use std::os::unix::fs::PermissionsExt;

use common::{akon, data_dir, errors, mint, path, setup, start, text};
use sync::invite::InviteCode;

#[test]
fn setup_writes_an_owner_only_secret_once_and_prints_the_pinned_key() {
    let dir = data_dir("setup");
    let key = setup(&dir);
    let file = dir.join("server-setup");
    assert_eq!(std::fs::metadata(&file).unwrap().permissions().mode() & 0o777, 0o600);
    assert_eq!(std::fs::metadata(&dir).unwrap().permissions().mode() & 0o777, 0o700);
    let before = std::fs::read(&file).unwrap();
    let again = akon(&["setup", "--data-dir", path(&dir)]);
    assert!(!again.status.success());
    assert!(errors(&again).contains("never replaced"), "{}", errors(&again));
    assert_eq!(std::fs::read(&file).unwrap(), before);
    let shown = akon(&["public-key", "--data-dir", path(&dir)]);
    let hex: String = key.0.iter().map(|byte| format!("{byte:02x}")).collect();
    assert_eq!(text(&shown), hex);
}

#[test]
fn serve_refuses_a_missing_or_readable_setup_an_unknown_mode_and_a_second_instance() {
    let dir = data_dir("start-checks");
    let missing = akon(&["serve", "--data-dir", path(&dir), "--port", "0"]);
    assert!(!missing.status.success());
    assert!(errors(&missing).contains("run `akon-sync setup` first"), "{}", errors(&missing));
    setup(&dir);
    let file = dir.join("server-setup");
    std::fs::set_permissions(&file, std::fs::Permissions::from_mode(0o640)).unwrap();
    let readable = akon(&["serve", "--data-dir", path(&dir), "--port", "0"]);
    assert!(!readable.status.success());
    assert!(errors(&readable).contains("readable by others"), "{}", errors(&readable));
    std::fs::set_permissions(&file, std::fs::Permissions::from_mode(0o600)).unwrap();
    let unknown = akon(&["serve", "--data-dir", path(&dir), "--port", "0", "--registration", "open"]);
    assert!(!unknown.status.success());
    assert!(errors(&unknown).contains("expected one of: invite, first-account, closed"), "{}", errors(&unknown));
    let _running = start(&dir, &[]);
    let second = akon(&["serve", "--data-dir", path(&dir), "--port", "0"]);
    assert!(!second.status.success());
    assert!(errors(&second).contains("stop `akon-sync serve` first"), "{}", errors(&second));
}

#[test]
fn invites_are_minted_listed_without_their_code_and_revoked() {
    let dir = data_dir("invites");
    let code = mint(&dir);
    let parsed = InviteCode::parse(&code).unwrap();
    assert_eq!(parsed.to_written().as_str(), code);
    let listed = text(&akon(&["invite", "--data-dir", path(&dir), "--list"]));
    assert_eq!(listed.lines().count(), 1, "{listed}");
    assert!(listed.contains("unused"), "{listed}");
    assert!(!listed.contains(parsed.canonical()) && !listed.contains(&code), "{listed}");
    assert!(!akon(&["invite", "--data-dir", path(&dir), "--days", "31"]).status.success());
    let revoked = akon(&["invite", "--data-dir", path(&dir), "--revoke", &code.to_lowercase()]);
    assert!(revoked.status.success(), "{}", errors(&revoked));
    assert!(text(&akon(&["invite", "--data-dir", path(&dir), "--list"])).is_empty());
    assert!(!akon(&["invite", "--data-dir", path(&dir), "--revoke", &code]).status.success());
}

#[test]
fn check_passes_a_sound_database_and_fails_a_damaged_one() {
    let dir = data_dir("check");
    mint(&dir);
    let sound = akon(&["check", "--data-dir", path(&dir)]);
    assert!(sound.status.success(), "{}", errors(&sound));
    assert!(text(&sound).starts_with("ok: "), "{}", text(&sound));
    let damaged = dir.join("damaged.db");
    let mut bytes = std::fs::read(dir.join("sync.db")).unwrap();
    let page = 4_096;
    for byte in bytes.iter_mut().skip(page).take(page) {
        *byte = 0xa5;
    }
    std::fs::write(&damaged, bytes).unwrap();
    let failed = akon(&["check", "--data-dir", path(&dir), "--file", path(&damaged)]);
    assert!(!failed.status.success());
}

/// The effective user id of this test, from `/proc/self/status`.
fn effective_uid() -> u32 {
    let status = std::fs::read_to_string("/proc/self/status").unwrap();
    let line = status.lines().find(|line| line.starts_with("Uid:")).unwrap();
    line.split_whitespace().nth(2).unwrap().parse().unwrap()
}

#[test]
fn every_command_refuses_to_run_as_anyone_but_the_data_directorys_owner() {
    assert_ne!(effective_uid(), 0, "this test needs a data directory another user owns: run it as a normal user");
    let foreign = "/";
    let copies = data_dir("owner-copies");
    let backup = copies.join("sync-20260101T000000Z.db");
    let account = "0123456789ab4def8123456789abcdef";
    let commands: [&[&str]; 9] = [
        &["setup"],
        &["public-key"],
        &["invite"],
        &["invite", "--list"],
        &["backup", path(&copies)],
        &["restore", path(&backup)],
        &["check"],
        &["account", "--delete", account],
        &["serve", "--port", "0"],
    ];
    for command in commands {
        let mut args = command.to_vec();
        args.extend(["--data-dir", foreign]);
        let refused = akon(&args);
        assert!(!refused.status.success(), "{command:?} ran");
        let message = errors(&refused);
        assert!(message.contains("run it as the owner of /"), "{command:?}: {message}");
        assert!(message.contains("sudo -u"), "{command:?}: {message}");
    }
    assert!(!copies.exists(), "a refused backup created its directory");
}
