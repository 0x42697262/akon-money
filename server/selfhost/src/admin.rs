//! The owner's tools: the OPAQUE setup, invites, backups, a restore and the integrity check. Each
//! prints what the owner needs on stdout (a key, a code, a path) and explanations on stderr, and
//! returns a [`Failure`] with a plain message otherwise.

use std::fs::{self, OpenOptions};
use std::io::Write;
use std::os::unix::fs::OpenOptionsExt;
use std::path::{Path, PathBuf};
use std::time::Duration;

use rand_core::OsRng;
use rusqlite::Connection;
use sync::invite::InviteCode;
use sync::wire::Bytes;
use sync_server::constants::MS_PER_DAY;
use sync_server::directory::{self, name_object, DirectoryCall};
use sync_server::invite::{self, InviteAnswer, InviteCall, FIRST_ACCOUNT_KEY};
use sync_server::model::InviteRow;
use sync_server::opaque::OpaqueSetup;
use sync_server::sql::{Role, SqlStore};
use sync_server::sqlite::transaction;
use sync_server::storage::{AccountStore, StorageError, Stored};
use uuid::Uuid;

use crate::clock;
use crate::config::{AccountArgs, BackupArgs, CheckArgs, InviteArgs, RestoreArgs};
use crate::constants::{
    BACKUP_PAGES_PER_STEP, BACKUP_PARTIAL_PREFIX, BACKUP_PARTIAL_SUFFIX, BACKUP_PREFIX, BACKUP_STEP_PAUSE_MS,
    BACKUP_SUFFIX, BACKUP_TIME_FORMAT, BEFORE_RESTORE_FILE, BEFORE_RESTORE_KEEP, INVITE_ID_HEX_DIGITS, RESTORING_FILE,
    SECRET_FILE_MODE, SETUP_FILE, STALE_PARTIAL_S,
};
use crate::database::{
    self, account_ids, check_owner_only, database_path, ensure_private_dir, fail, integrity, is_server_database, lock,
    open, open_read_only, restore_lock, sync_dir, tool_lock, Failure,
};
use crate::database::{account_scope, invite_scope, object_scope, scope_exists};
use crate::host::invite_call;

/// The suffixes of SQLite's write-ahead log files next to a database.
const WAL_SUFFIXES: [&str; 2] = ["-wal", "-shm"];

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|byte| format!("{byte:02x}")).collect()
}

fn setup_path(data_dir: &Path) -> PathBuf {
    data_dir.join(SETUP_FILE)
}

/// Reads the OPAQUE setup, refusing a file others may read.
pub fn load_setup(data_dir: &Path) -> Result<OpaqueSetup, Failure> {
    let path = setup_path(data_dir);
    if !path.exists() {
        return Err(Failure(format!("{} is missing; run `akon-sync setup` first", path.display())));
    }
    check_owner_only(&path)?;
    let text = fs::read_to_string(&path).map_err(|error| fail(&format!("cannot read {}", path.display()), error))?;
    Bytes::decode(text.trim())
        .and_then(|bytes| OpaqueSetup::from_bytes(&bytes))
        .ok_or_else(|| Failure(format!("{} does not hold an OPAQUE server setup", path.display())))
}

/// `setup`: a new OPAQUE setup, written once (0600); never overwritten, since a new one locks
/// every account out until it goes through recovery and needs an app build with the new key.
pub fn setup(data_dir: &Path) -> Result<String, Failure> {
    ensure_private_dir(data_dir)?;
    let path = setup_path(data_dir);
    if path.exists() {
        return Err(Failure(format!(
            "{} exists; a new setup would lock every account out, so it is never replaced (see the runbook)",
            path.display()
        )));
    }
    let setup = OpaqueSetup::generate(&mut OsRng);
    let mut file = OpenOptions::new()
        .write(true)
        .create_new(true)
        .mode(SECRET_FILE_MODE)
        .open(&path)
        .map_err(|error| fail(&format!("cannot create {}", path.display()), error))?;
    let text = format!("{}\n", Bytes::encode(&setup.to_bytes()));
    file.write_all(text.as_bytes())
        .and_then(|()| file.sync_all())
        .map_err(|error| fail(&format!("cannot write {}", path.display()), error))?;
    sync_dir(data_dir).map_err(|error| fail("cannot flush the data directory", error))?;
    Ok(hex(&setup.public_key()))
}

/// `public-key`: the key of the existing setup, for `akon.syncServerKey`.
pub fn public_key(data_dir: &Path) -> Result<String, Failure> {
    Ok(hex(&load_setup(data_dir)?.public_key()))
}

fn utc(ms: u64) -> String {
    clock::timestamp(ms).map_or_else(|| "never".to_string(), |time| time.to_string())
}

fn describe(row: &InviteRow) -> String {
    let id = if row.key == FIRST_ACCOUNT_KEY {
        "first-account".to_string()
    } else {
        hex(&row.key).chars().take(INVITE_ID_HEX_DIGITS).collect()
    };
    let expires = if row.expires_at == u64::MAX { "never".to_string() } else { utc(row.expires_at) };
    let state = match (row.redeemed_by, row.redeemed_at) {
        (Some(account_id), Some(at)) => format!("used {} by account {account_id}", utc(at)),
        _ => "unused".to_string(),
    };
    format!("{id}  created {}  expires {expires}  {state}", utc(row.created_at))
}

/// `invite`: mints a code (printed on stdout, its expiry on stderr), lists the invites, or revokes
/// one.
pub fn invite(args: &InviteArgs) -> Result<String, Failure> {
    ensure_private_dir(&args.data.data_dir)?;
    let _tools = tool_lock(&args.data.data_dir)?;
    let connection = open(&database_path(&args.data.data_dir))?;
    let now = clock::now_ms();
    let call = |call: InviteCall| -> Result<InviteAnswer, Failure> {
        invite_call(&connection, now, call)
            .map_err(|_| Failure("the database refused the call".to_string()))?
            .map_err(|error| Failure(format!("refused: {}", error.code_name())))
    };
    if args.list {
        let InviteAnswer::Listed { invites } = call(InviteCall::List)? else {
            return Err(Failure("unexpected answer".to_string()));
        };
        return Ok(invites.iter().map(describe).collect::<Vec<_>>().join("\n"));
    }
    if let Some(typed) = &args.revoke {
        let code = InviteCode::parse(typed).ok_or_else(|| Failure("that is not an invite code".to_string()))?;
        return match call(InviteCall::Revoke { code_hash: Bytes(code.hash().to_vec()) })? {
            InviteAnswer::Revoked { found: true } => Ok("revoked".to_string()),
            _ => Err(Failure("no such invite (never minted, revoked or expired)".to_string())),
        };
    }
    let code = InviteCode::generate().map_err(|_| Failure("the OS random generator failed".to_string()))?;
    let ttl = args.days.checked_mul(MS_PER_DAY).ok_or_else(|| Failure("too many days".to_string()))?;
    let expires_at = now.checked_add(ttl).ok_or_else(|| Failure("too many days".to_string()))?;
    call(InviteCall::Mint { code_hash: Bytes(code.hash().to_vec()), expires_at })?;
    eprintln!("one sign-up, valid until {} ({} days)", utc(expires_at), args.days);
    Ok(code.to_written().to_string())
}

fn is_backup_name(name: &str) -> bool {
    name.strip_prefix(BACKUP_PREFIX)
        .and_then(|rest| rest.strip_suffix(BACKUP_SUFFIX))
        .is_some_and(|stamp| jiff::fmt::strtime::parse(BACKUP_TIME_FORMAT, stamp).is_ok())
}

/// The backups in `dir`, oldest first.
pub fn backups(dir: &Path) -> Result<Vec<PathBuf>, Failure> {
    let entries = fs::read_dir(dir).map_err(|error| fail(&format!("cannot list {}", dir.display()), error))?;
    let mut found: Vec<PathBuf> = entries
        .filter_map(Result::ok)
        .map(|entry| entry.path())
        .filter(|path| path.file_name().and_then(|name| name.to_str()).is_some_and(is_backup_name))
        .collect();
    found.sort();
    Ok(found)
}

/// `backup`: an online copy of the live database (consistent, the WAL included), checked, flushed
/// and renamed into place, then only the newest `keep` copies stay.
pub fn backup(args: &BackupArgs) -> Result<String, Failure> {
    ensure_private_dir(&args.dir)?;
    let source_path = database_path(&args.data.data_dir);
    if !source_path.exists() {
        return Err(Failure(format!("{} is missing", source_path.display())));
    }
    let _tools = tool_lock(&args.data.data_dir)?;
    remove_stale_partials(&args.dir)?;
    let source = open(&source_path)?;
    let stamp = clock::now().strftime(BACKUP_TIME_FORMAT).to_string();
    let name = format!("{BACKUP_PREFIX}{stamp}{BACKUP_SUFFIX}");
    let partial = args.dir.join(format!("{BACKUP_PARTIAL_PREFIX}{name}{BACKUP_PARTIAL_SUFFIX}"));
    let target = args.dir.join(&name);
    if target.exists() {
        return Err(Failure(format!("{} exists already; try again in a second", target.display())));
    }
    OpenOptions::new()
        .write(true)
        .create_new(true)
        .mode(SECRET_FILE_MODE)
        .open(&partial)
        .map_err(|error| fail(&format!("cannot create {}", partial.display()), error))?;
    let copied = copy_into(&source, &partial);
    if let Err(error) = copied {
        let _removed = fs::remove_file(&partial);
        return Err(error);
    }
    fs::rename(&partial, &target).map_err(|error| fail(&format!("cannot rename to {}", target.display()), error))?;
    sync_dir(&args.dir).map_err(|error| fail("cannot flush the backup directory", error))?;
    let all = backups(&args.dir)?;
    let keep = usize::try_from(args.keep).unwrap_or(usize::MAX);
    for old in all.iter().take(all.len().saturating_sub(keep)) {
        fs::remove_file(old).map_err(|error| fail(&format!("cannot delete {}", old.display()), error))?;
    }
    Ok(target.display().to_string())
}

fn is_partial_name(name: &str) -> bool {
    name.strip_prefix(BACKUP_PARTIAL_PREFIX).is_some_and(|rest| rest.starts_with(BACKUP_PREFIX))
        && name.contains(BACKUP_PARTIAL_SUFFIX)
}

/// Deletes the partial files (and their journals) of backups that were killed: those not written to
/// for `STALE_PARTIAL_S`. A running backup's partial file is recent, so it stays.
fn remove_stale_partials(dir: &Path) -> Result<(), Failure> {
    let entries = fs::read_dir(dir).map_err(|error| fail(&format!("cannot list {}", dir.display()), error))?;
    let epoch = std::time::SystemTime::UNIX_EPOCH;
    let now = epoch.checked_add(Duration::from_millis(clock::now_ms())).unwrap_or(epoch);
    for entry in entries.filter_map(Result::ok) {
        let is_partial = entry.file_name().to_str().is_some_and(is_partial_name);
        let age = entry.metadata().and_then(|meta| meta.modified()).ok().and_then(|at| now.duration_since(at).ok());
        if is_partial && age.is_some_and(|age| age.as_secs() >= STALE_PARTIAL_S) {
            let path = entry.path();
            fs::remove_file(&path).map_err(|error| fail(&format!("cannot delete {}", path.display()), error))?;
        }
    }
    Ok(())
}

fn copy_into(source: &rusqlite::Connection, partial: &Path) -> Result<(), Failure> {
    let mut target = rusqlite::Connection::open(partial)
        .map_err(|error| fail(&format!("cannot open {}", partial.display()), error))?;
    {
        let step = rusqlite::backup::Backup::new(source, &mut target)
            .map_err(|error| fail("cannot start the backup", error))?;
        step.run_to_completion(BACKUP_PAGES_PER_STEP, Duration::from_millis(BACKUP_STEP_PAUSE_MS), None)
            .map_err(|error| fail("the backup failed", error))?;
    }
    target.pragma_update(None, "journal_mode", "DELETE").map_err(|error| fail("cannot finish the backup", error))?;
    integrity(&target).map_err(|problems| Failure(format!("the copy failed its check: {}", problems.join("; "))))?;
    drop(target);
    OpenOptions::new()
        .read(true)
        .open(partial)
        .and_then(|file| file.sync_all())
        .map_err(|error| fail(&format!("cannot flush {}", partial.display()), error))
}

/// `check`: the integrity check, and the number of accounts.
pub fn check(args: &CheckArgs) -> Result<String, Failure> {
    let path = args.file.clone().unwrap_or_else(|| database_path(&args.data.data_dir));
    if !path.exists() {
        return Err(Failure(format!("{} is missing", path.display())));
    }
    let _tools = if args.file.is_none() { Some(tool_lock(&args.data.data_dir)?) } else { None };
    let connection = open_read_only(&path)?;
    integrity(&connection).map_err(|problems| Failure(format!("{}: {}", path.display(), problems.join("; "))))?;
    let accounts = account_ids(&connection).map_err(|error| fail("cannot list the accounts", error))?.len();
    Ok(format!("ok: {} ({accounts} accounts)", path.display()))
}

/// `restore`: replaces the database with a checked akon-sync backup while no server and no other
/// tool runs. The replaced database is first copied with the online backup, checked, and kept as
/// `sync.db.before-restore` (older copies move to `.1`, `.2`, the newest `BEFORE_RESTORE_KEEP`
/// stay). Any failure before the swap changes nothing. Restoring is a server rollback: devices
/// notice it and the owner runs a server reset from one of them (the runbook).
pub fn restore(args: &RestoreArgs) -> Result<String, Failure> {
    let data_dir = &args.data.data_dir;
    ensure_private_dir(data_dir)?;
    let _lock = lock(data_dir)?;
    let _tools = restore_lock(data_dir)?;
    let restoring = data_dir.join(RESTORING_FILE);
    let _stale = fs::remove_file(&restoring);
    let prepared =
        copy_candidate(&args.file, &restoring).and_then(|()| check_copy(&restoring, &args.file)).and_then(|()| {
            let live = database_path(data_dir);
            if live.exists() {
                keep_undo_copy(data_dir, &live)?;
            }
            Ok(live)
        });
    let live = match prepared {
        Ok(live) => live,
        Err(error) => {
            let _removed = fs::remove_file(&restoring);
            return Err(error);
        }
    };
    for suffix in WAL_SUFFIXES {
        let _absent = fs::remove_file(PathBuf::from(format!("{}{suffix}", live.display())));
    }
    fs::rename(&restoring, &live).map_err(|error| fail("cannot put the backup in place", error))?;
    sync_dir(data_dir).map_err(|error| fail("cannot flush the data directory", error))?;
    Ok(format!("restored {} (the previous database is {BEFORE_RESTORE_FILE})", args.file.display()))
}

/// Copies the candidate into a new owner-only file with SQLite's online backup, so the copy holds
/// exactly what SQLite reads from the candidate, its write-ahead log included (a hand-copied live
/// database), checked with `integrity_check` and in rollback-journal mode.
fn copy_candidate(file: &Path, to: &Path) -> Result<(), Failure> {
    let candidate = open_read_only(file)?;
    OpenOptions::new()
        .write(true)
        .create_new(true)
        .mode(SECRET_FILE_MODE)
        .open(to)
        .map_err(|error| fail(&format!("cannot create {}", to.display()), error))?;
    copy_into(&candidate, to).map_err(|failure| Failure(format!("{} failed its check: {}", file.display(), failure.0)))
}

/// Refuses a copy that is not an akon-sync database: the check runs on the very file that goes in
/// place.
fn check_copy(copy: &Path, file: &Path) -> Result<(), Failure> {
    let installed = open_read_only(copy)?;
    match is_server_database(&installed) {
        Ok(true) => Ok(()),
        Ok(false) => {
            Err(Failure(format!("{} is not an akon-sync database (no backup of this server)", file.display())))
        }
        Err(error) => Err(fail(&format!("cannot read {}", file.display()), error)),
    }
}

/// Copies the live database (the write-ahead log included) into a checked undo copy and rotates the
/// older ones, after making sure no other process has it open: then its log is empty and the swap
/// loses nothing. Fails, changing nothing, otherwise.
fn keep_undo_copy(data_dir: &Path, live: &Path) -> Result<(), Failure> {
    let unchanged = "nothing was changed";
    let damaged = |problem: &str| {
        Failure(format!(
            "the current database is damaged or unreadable ({problem}), so no undo copy of it can be kept; \
             {unchanged}. To restore anyway, move it aside first: mv {} {}.damaged",
            live.display(),
            live.display()
        ))
    };
    let current = database::open(live).map_err(|failure| damaged(&failure.0))?;
    let (busy, log, checkpointed): (i64, i64, i64) = current
        .query_row("PRAGMA wal_checkpoint(TRUNCATE)", [], |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?)))
        .map_err(|error| damaged(&error.to_string()))?;
    if busy != 0 || log != checkpointed {
        return Err(Failure(format!(
            "another process has the database open (busy {busy}, {checkpointed} of {log} log frames written back); \
             stop it and try again; {unchanged}"
        )));
    }
    let partial = data_dir.join(format!("{BEFORE_RESTORE_FILE}{BACKUP_PARTIAL_SUFFIX}"));
    let _stale = fs::remove_file(&partial);
    OpenOptions::new()
        .write(true)
        .create_new(true)
        .mode(SECRET_FILE_MODE)
        .open(&partial)
        .map_err(|error| fail(&format!("cannot create {}", partial.display()), error))?;
    let checked = copy_into(&current, &partial).map_err(|failure| failure.0);
    if let Err(problem) = checked {
        let _removed = fs::remove_file(&partial);
        return Err(damaged(&problem));
    }
    drop(current);
    for index in (1..BEFORE_RESTORE_KEEP).rev() {
        let older = undo_name(data_dir, index.saturating_sub(1));
        if older.exists() {
            fs::rename(&older, undo_name(data_dir, index))
                .map_err(|error| fail("cannot rotate the undo copies", error))?;
        }
    }
    fs::rename(&partial, undo_name(data_dir, 0)).map_err(|error| fail("cannot keep the undo copy", error))?;
    sync_dir(data_dir).map_err(|error| fail("cannot flush the data directory", error))
}

/// The undo copy `index` (0: the newest, `sync.db.before-restore`; then `.1`, `.2`, …).
fn undo_name(data_dir: &Path, index: usize) -> PathBuf {
    if index == 0 {
        data_dir.join(BEFORE_RESTORE_FILE)
    } else {
        data_dir.join(format!("{BEFORE_RESTORE_FILE}.{index}"))
    }
}

/// `account`: lists the accounts (id, name, creation), or deletes one at once, in one transaction:
/// its tables go, so every device of it is signed out, and its name is handed back. For an account
/// made with a leaked invite; an owner deletes their own account from the app instead.
pub fn account(args: &AccountArgs) -> Result<String, Failure> {
    let data_dir = &args.data.data_dir;
    let path = database_path(data_dir);
    if !path.exists() {
        return Err(Failure(format!("{} is missing", path.display())));
    }
    let _tools = tool_lock(data_dir)?;
    let connection = open(&path)?;
    let refused = |_: StorageError| Failure("the database refused the call".to_string());
    let Some(account_id) = args.delete else {
        let ids = account_ids(&connection).map_err(|error| fail("cannot list the accounts", error))?;
        let mut lines = Vec::new();
        for id in ids {
            let row = transaction(&connection, || {
                SqlStore::open_scoped(&connection, Role::Account, &account_scope(id))?.account()
            })
            .map_err(refused)?;
            if let Some(row) = row {
                let state = if row.deleted_at.is_some() { "  (deleted, gone at the end of its notice)" } else { "" };
                lines.push(format!("{id}  {}  created {}{state}", row.account_name, utc(row.created_at)));
            }
        }
        return Ok(lines.join("\n"));
    };
    match delete_account(&connection, account_id, clock::now_ms()).map_err(refused)? {
        Some(name) => {
            Ok(format!("deleted account {account_id} ({name}): its devices are signed out, its name is free"))
        }
        None => Err(Failure(format!("no account {account_id}"))),
    }
}

/// Deletes `account_id` in one transaction: its tables go (every device of it is signed out), its
/// name is handed back, and the invites it redeemed are revoked for good, so a leaked code cannot
/// make a new account once the deleted one reads as never created (the first-account slot is left
/// to free up, as it does for any deleted holder). Its name, or `None` when there is no such
/// account.
pub fn delete_account(connection: &Connection, account_id: Uuid, now: u64) -> Stored<Option<String>> {
    let scope = account_scope(account_id);
    transaction(connection, || {
        if !scope_exists(connection, &scope).map_err(|_| StorageError)? {
            return Ok(None);
        }
        let mut store = SqlStore::open_scoped(connection, Role::Account, &scope)?;
        let name = store.account()?.map(|row| row.account_name).unwrap_or_default();
        store.drop_tables(Role::Account)?;
        if !name.is_empty() {
            let mut names = SqlStore::open_scoped(connection, Role::Directory, &object_scope(&name_object(&name)))?;
            let hand = DirectoryCall::Hand { account_name: name.clone(), from: account_id, to: None };
            directory::handle(&mut names, now, hand)?.map_err(|_| StorageError)?;
        }
        let mut invites = SqlStore::open_scoped(connection, Role::Invites, &invite_scope())?;
        let Ok(InviteAnswer::Listed { invites: rows }) = invite::handle(&mut invites, now, InviteCall::List)? else {
            return Err(StorageError);
        };
        for row in rows.into_iter().filter(|row| row.redeemed_by == Some(account_id) && row.key != FIRST_ACCOUNT_KEY) {
            invite::handle(&mut invites, now, InviteCall::Revoke { code_hash: Bytes(row.key) })?
                .map_err(|_| StorageError)?;
        }
        Ok(Some(name))
    })
}
