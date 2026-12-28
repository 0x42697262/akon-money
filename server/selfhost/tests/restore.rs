//! `akon-sync restore` and `backup` on the owner's data: a restore either replaces the database and
//! keeps verified undo copies of the one it replaced, or changes nothing and says why; it takes only
//! an akon-sync database; a backup cleans up what a killed run left behind.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing, clippy::panic)]

mod common;

use std::fs;
use std::os::unix::fs::PermissionsExt;
use std::path::{Path, PathBuf};
use std::time::{Duration, SystemTime};

use common::{akon, data_dir, errors, mint, path, text};

fn backup(dir: &Path, into: &Path) -> PathBuf {
    let output = akon(&["backup", "--data-dir", path(dir), path(into)]);
    assert!(output.status.success(), "{}", errors(&output));
    PathBuf::from(text(&output))
}

fn restore(dir: &Path, file: &Path) -> std::process::Output {
    akon(&["restore", "--data-dir", path(dir), path(file)])
}

fn invites(dir: &Path) -> usize {
    let output = akon(&["invite", "--data-dir", path(dir), "--list"]);
    assert!(output.status.success(), "{}", errors(&output));
    text(&output).lines().count()
}

/// The files in `dir`, the lock files left out.
fn names(dir: &Path) -> Vec<String> {
    let mut found: Vec<String> = fs::read_dir(dir)
        .unwrap()
        .map(|entry| entry.unwrap().file_name().to_string_lossy().into_owned())
        .filter(|name| !name.ends_with(".lock"))
        .collect();
    found.sort();
    found
}

fn mode(file: &Path) -> u32 {
    fs::metadata(file).unwrap().permissions().mode() & 0o777
}

/// A data directory with `count` invites and a backup of it taken after the first.
fn served(name: &str, count: usize) -> (PathBuf, PathBuf) {
    let dir = data_dir(name);
    mint(&dir);
    let copy = backup(&dir, &data_dir(&format!("{name}-copies")));
    for _ in 1..count {
        mint(&dir);
    }
    (dir, copy)
}

#[test]
fn a_restore_while_another_process_reads_the_database_changes_nothing_and_says_why() {
    let (dir, copy) = served("restore-busy", 1);
    let reader = rusqlite::Connection::open(dir.join("sync.db")).unwrap();
    reader.execute_batch("BEGIN; SELECT COUNT(*) FROM sqlite_master;").unwrap();
    mint(&dir);
    mint(&dir);
    let before = names(&dir);
    let refused = restore(&dir, &copy);
    assert!(!refused.status.success(), "restored under a reader: {}", text(&refused));
    assert!(errors(&refused).contains("another process has the database open"), "{}", errors(&refused));
    assert!(errors(&refused).contains("nothing was changed"), "{}", errors(&refused));
    assert_eq!(names(&dir), before);
    reader.execute_batch("COMMIT").unwrap();
    drop(reader);
    assert_eq!(invites(&dir), 3);
}

#[test]
fn a_restore_over_a_damaged_database_changes_nothing_and_says_how_to_go_on() {
    let (dir, copy) = served("restore-damaged", 2);
    let live = dir.join("sync.db");
    let mut bytes = fs::read(&live).unwrap();
    assert!(bytes.len() > 8_192, "{}", bytes.len());
    bytes[4_096..8_192].fill(0xa5);
    fs::write(&live, &bytes).unwrap();
    let refused = restore(&dir, &copy);
    assert!(!refused.status.success(), "restored over a damaged database: {}", text(&refused));
    assert!(errors(&refused).contains("move it aside"), "{}", errors(&refused));
    assert_eq!(fs::read(&live).unwrap(), bytes);
    assert!(!names(&dir).iter().any(|name| name.contains("before-restore") || name.contains("restoring")));
}

#[test]
fn a_restore_takes_only_an_akon_sync_database() {
    let (dir, _copy) = served("restore-foreign", 1);
    let other = data_dir("restore-foreign-files");
    fs::create_dir_all(&other).unwrap();
    let export = other.join("akon-money.db");
    rusqlite::Connection::open(&export).unwrap().execute_batch("CREATE TABLE expenses (id INTEGER);").unwrap();
    let empty = other.join("empty.db");
    rusqlite::Connection::open(&empty).unwrap().execute_batch("PRAGMA user_version = 1;").unwrap();
    for file in [&export, &empty] {
        let refused = restore(&dir, file);
        assert!(!refused.status.success(), "restored {}", file.display());
        assert!(errors(&refused).contains("is not an akon-sync database"), "{}", errors(&refused));
    }
    assert_eq!(invites(&dir), 1);
}

#[test]
fn a_restore_refuses_a_damaged_backup() {
    let (dir, copy) = served("restore-bad-copy", 2);
    let mut bytes = fs::read(&copy).unwrap();
    let middle = bytes.len() / 2;
    bytes[middle..middle + 1_024].fill(0xa5);
    fs::write(&copy, &bytes).unwrap();
    let refused = restore(&dir, &copy);
    assert!(!refused.status.success(), "restored a damaged backup");
    assert_eq!(invites(&dir), 2);
}

#[test]
fn restores_keep_the_newest_checked_undo_copies_and_an_owner_only_database() {
    let (dir, copy) = served("restore-undo", 1);
    fs::set_permissions(&copy, fs::Permissions::from_mode(0o644)).unwrap();
    for round in 0..4 {
        mint(&dir);
        let restored = restore(&dir, &copy);
        assert!(restored.status.success(), "round {round}: {}", errors(&restored));
    }
    let undo: Vec<String> = names(&dir).into_iter().filter(|name| name.contains("before-restore")).collect();
    assert_eq!(undo, ["sync.db.before-restore", "sync.db.before-restore.1", "sync.db.before-restore.2"]);
    for name in &undo {
        let checked = akon(&["check", "--data-dir", path(&dir), "--file", path(&dir.join(name))]);
        assert!(checked.status.success(), "{name}: {}", errors(&checked));
    }
    assert_eq!(mode(&dir.join("sync.db")), 0o600);
    assert_eq!(invites(&dir), 1);
}

#[test]
fn a_restore_waits_for_no_admin_tool_and_refuses_while_one_runs() {
    let (dir, copy) = served("restore-tool", 1);
    let tool = fs::File::open(dir.join("akon-sync-tools.lock")).expect("the tools take a lock");
    tool.lock_shared().unwrap();
    let refused = restore(&dir, &copy);
    assert!(!refused.status.success());
    assert!(errors(&refused).contains("an akon-sync tool is running"), "{}", errors(&refused));
    drop(tool);
    assert!(restore(&dir, &copy).status.success());
}

#[test]
fn a_backup_removes_what_a_killed_run_left_behind_but_not_a_running_one() {
    let dir = data_dir("backup-partials");
    mint(&dir);
    let copies = data_dir("backup-partials-copies");
    fs::create_dir_all(&copies).unwrap();
    let stale = [".sync-20200101T000000Z.db.partial", ".sync-20200101T000000Z.db.partial-journal"];
    for name in stale {
        let file = fs::File::create(copies.join(name)).unwrap();
        file.set_modified(SystemTime::UNIX_EPOCH + Duration::from_secs(1_577_836_800)).unwrap();
    }
    let running = ".sync-20990101T000000Z.db.partial";
    fs::write(copies.join(running), b"").unwrap();
    let written = backup(&dir, &copies);
    let left = names(&copies);
    assert!(!left.iter().any(|name| stale.contains(&name.as_str())), "{left:?}");
    assert!(left.contains(&running.to_string()), "{left:?}");
    assert!(left.contains(&written.file_name().unwrap().to_string_lossy().into_owned()), "{left:?}");
}

#[test]
fn a_backup_directory_the_tool_creates_is_owner_only() {
    let dir = data_dir("backup-new-dir");
    mint(&dir);
    let copies = data_dir("backup-new-dir-copies").join("nested");
    backup(&dir, &copies);
    assert_eq!(mode(&copies), 0o700);
}

#[test]
fn a_restore_installs_exactly_the_state_it_checked_a_hand_copied_live_database_included() {
    let (dir, copy) = served("restore-wal", 1);
    let live = data_dir("restore-wal-live");
    fs::create_dir_all(&live).unwrap();
    fs::copy(&copy, live.join("sync.db")).unwrap();
    let writer = rusqlite::Connection::open(live.join("sync.db")).unwrap();
    writer
        .execute_batch("PRAGMA journal_mode = WAL; PRAGMA wal_autocheckpoint = 0; DELETE FROM invites_invites;")
        .unwrap();
    let hand = data_dir("restore-wal-hand");
    fs::create_dir_all(&hand).unwrap();
    for name in ["sync.db", "sync.db-wal"] {
        fs::copy(live.join(name), hand.join(name)).unwrap();
    }
    drop(writer);
    let restored = restore(&dir, &hand.join("sync.db"));
    assert!(restored.status.success(), "{}", errors(&restored));
    assert_eq!(invites(&dir), 0, "the restore installed the main file without the write-ahead log it checked");
    let checked = akon(&["check", "--data-dir", path(&dir)]);
    assert!(checked.status.success(), "{}", errors(&checked));
}

#[test]
fn a_restore_refuses_a_file_whose_tables_only_look_like_akon_syncs() {
    let (dir, _copy) = served("restore-lookalike", 1);
    let other = data_dir("restore-lookalike-files");
    fs::create_dir_all(&other).unwrap();
    let lookalike = other.join("lookalike.db");
    rusqlite::Connection::open(&lookalike).unwrap().execute_batch("CREATE TABLE a_x (id INTEGER);").unwrap();
    let refused = restore(&dir, &lookalike);
    assert!(!refused.status.success(), "restored a file with a table named a_x");
    assert!(errors(&refused).contains("is not an akon-sync database"), "{}", errors(&refused));
    assert_eq!(invites(&dir), 1);
}

#[test]
fn a_backup_refuses_while_a_restore_runs() {
    let dir = data_dir("backup-during-restore");
    mint(&dir);
    let restoring = fs::File::open(dir.join("akon-sync-tools.lock")).unwrap();
    restoring.lock().unwrap();
    let copies = data_dir("backup-during-restore-copies");
    let refused = akon(&["backup", "--data-dir", path(&dir), path(&copies)]);
    assert!(!refused.status.success(), "a backup ran next to a restore");
    assert!(errors(&refused).contains("a restore is running"), "{}", errors(&refused));
    drop(restoring);
    backup(&dir, &copies);
}
