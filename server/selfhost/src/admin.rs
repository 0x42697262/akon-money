//! The owner's tools: the OPAQUE setup, invites, backups, a restore and the integrity check. Each
//! prints what the owner needs on stdout (a key, a code, a path) and explanations on stderr, and
//! returns a [`Failure`] with a plain message otherwise.

use std::fs::{self, OpenOptions};
use std::io::Write;
use std::os::unix::fs::OpenOptionsExt;
use std::path::{Path, PathBuf};
use std::time::Duration;

use rand_core::OsRng;
use sync::invite::InviteCode;
use sync::wire::Bytes;
use sync_server::constants::MS_PER_DAY;
use sync_server::invite::{InviteAnswer, InviteCall, FIRST_ACCOUNT_KEY};
use sync_server::model::InviteRow;
use sync_server::opaque::OpaqueSetup;

use crate::clock;
use crate::config::{BackupArgs, CheckArgs, InviteArgs, RestoreArgs};
use crate::constants::{
    BACKUP_PAGES_PER_STEP, BACKUP_PARTIAL_PREFIX, BACKUP_PARTIAL_SUFFIX, BACKUP_PREFIX, BACKUP_STEP_PAUSE_MS,
    BACKUP_SUFFIX, BACKUP_TIME_FORMAT, BEFORE_RESTORE_FILE, INVITE_ID_HEX_DIGITS, RESTORING_FILE, SECRET_FILE_MODE,
    SETUP_FILE,
};
use crate::database::{
    self, account_ids, check_owner_only, database_path, ensure_private_dir, fail, integrity, lock, open,
    open_read_only, sync_dir, Failure,
};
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
    let connection = open_read_only(&path)?;
    integrity(&connection).map_err(|problems| Failure(format!("{}: {}", path.display(), problems.join("; "))))?;
    let accounts = account_ids(&connection).map_err(|error| fail("cannot list the accounts", error))?.len();
    Ok(format!("ok: {} ({accounts} accounts)", path.display()))
}

/// `restore`: replaces the database with a checked backup while no server runs; the replaced
/// database is kept as `sync.db.before-restore` (the newest only). Restoring is a server rollback:
/// devices notice it and the owner runs a server reset from one of them (the runbook).
pub fn restore(args: &RestoreArgs) -> Result<String, Failure> {
    let data_dir = &args.data.data_dir;
    ensure_private_dir(data_dir)?;
    let _lock = lock(data_dir)?;
    {
        let candidate = open_read_only(&args.file)?;
        integrity(&candidate).map_err(|problems| {
            Failure(format!("{} failed its check: {}", args.file.display(), problems.join("; ")))
        })?;
    }
    let restoring = data_dir.join(RESTORING_FILE);
    let _stale = fs::remove_file(&restoring);
    OpenOptions::new()
        .write(true)
        .create_new(true)
        .mode(SECRET_FILE_MODE)
        .open(&restoring)
        .map_err(|error| fail(&format!("cannot create {}", restoring.display()), error))?;
    fs::copy(&args.file, &restoring).map_err(|error| fail("cannot copy the backup", error))?;
    OpenOptions::new()
        .read(true)
        .open(&restoring)
        .and_then(|file| file.sync_all())
        .map_err(|error| fail("cannot flush the copy", error))?;
    let live = database_path(data_dir);
    if live.exists() {
        let current = database::open(&live)?;
        current
            .pragma_update(None, "wal_checkpoint", "TRUNCATE")
            .map_err(|error| fail("cannot checkpoint the current database", error))?;
        drop(current);
        fs::rename(&live, data_dir.join(BEFORE_RESTORE_FILE))
            .map_err(|error| fail("cannot keep the current database", error))?;
    }
    for suffix in WAL_SUFFIXES {
        let _absent = fs::remove_file(PathBuf::from(format!("{}{suffix}", live.display())));
    }
    fs::rename(&restoring, &live).map_err(|error| fail("cannot put the backup in place", error))?;
    sync_dir(data_dir).map_err(|error| fail("cannot flush the data directory", error))?;
    Ok(format!("restored {} (the previous database is {BEFORE_RESTORE_FILE})", args.file.display()))
}
