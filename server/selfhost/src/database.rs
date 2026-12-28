//! The one SQLite file: every role's tables under its own scope prefix (`SqlStore::open_scoped`),
//! WAL with `synchronous = FULL`, so an answered write survives a power cut. The data directory and
//! its files are the owner's only (0700, 0600); the lock file keeps `serve` and `restore` apart.

use std::fs::{self, File, OpenOptions};
use std::io;
use std::os::unix::fs::{DirBuilderExt, MetadataExt, OpenOptionsExt, PermissionsExt};
use std::path::{Path, PathBuf};
use std::time::Duration;

use rusqlite::{Connection, OpenFlags};
use sync_server::invite::INVITE_OBJECT;
use uuid::Uuid;

use crate::constants::{
    BUSY_TIMEOUT_MS, DATABASE_FILE, INTEGRITY_OK, LOCK_FILE, NOT_OWNER_BITS, PRIVATE_DIR_MODE, SECRET_FILE_MODE,
    TOOLS_LOCK_FILE,
};

/// Where Linux tells a process its user ids, and which of them is the effective one.
const PROC_STATUS: &str = "/proc/self/status";
const PROC_UID_FIELD: &str = "Uid:";
const EFFECTIVE_UID_INDEX: usize = 1;

/// The scopes of the roles' tables: an account's `a_<32 hex digits>_`, a name or address shard's
/// `names_<n>_` or `addresses_<n>_`, and the registration role's `invites_`.
const SHARD_PREFIXES: [&str; 2] = ["names_", "addresses_"];
const INVITES_SCOPE: &str = "invites_";
const ACCOUNT_ID_HEX_DIGITS: usize = 32;

/// The account table of a scope: `a_<id without hyphens>_account`.
const ACCOUNT_SCOPE_PREFIX: &str = "a_";
const SCOPE_END: &str = "_";
const ACCOUNT_TABLE: &str = "account";
/// The table that says a scope exists.
const SCHEMA_TABLE: &str = "schema_version";

/// A failure of the admin tools or of starting the server, with the message the owner reads.
#[derive(Debug)]
pub struct Failure(pub String);

impl std::fmt::Display for Failure {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter.write_str(&self.0)
    }
}

impl std::error::Error for Failure {}

pub fn fail(context: &str, error: impl std::fmt::Display) -> Failure {
    Failure(format!("{context}: {error}"))
}

/// The scope of an account's tables.
pub fn account_scope(account_id: Uuid) -> String {
    format!("{ACCOUNT_SCOPE_PREFIX}{}{SCOPE_END}", account_id.simple())
}

/// The scope of a name or address object (`names-3` → `names_3_`).
pub fn object_scope(object: &str) -> String {
    format!("{}{SCOPE_END}", object.replace('-', "_"))
}

/// The scope of the registration role.
pub fn invite_scope() -> String {
    object_scope(INVITE_OBJECT)
}

/// Whether a scope's tables exist (an account has them from its creation until it is gone).
pub fn scope_exists(connection: &Connection, scope: &str) -> rusqlite::Result<bool> {
    let name = format!("{scope}{SCHEMA_TABLE}");
    let mut statement = connection.prepare("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?1")?;
    statement.exists([name])
}

/// Every account that has tables.
pub fn account_ids(connection: &Connection) -> rusqlite::Result<Vec<Uuid>> {
    let mut statement = connection.prepare("SELECT name FROM sqlite_master WHERE type = 'table'")?;
    let names = statement.query_map([], |row| row.get::<_, String>(0))?.collect::<rusqlite::Result<Vec<_>>>()?;
    Ok(names
        .iter()
        .filter_map(|name| {
            let inner = name.strip_prefix(ACCOUNT_SCOPE_PREFIX)?.strip_suffix(ACCOUNT_TABLE)?;
            Uuid::try_parse(inner.strip_suffix(SCOPE_END)?).ok()
        })
        .collect())
}

pub fn database_path(data_dir: &Path) -> PathBuf {
    data_dir.join(DATABASE_FILE)
}

/// The process's effective user id (Linux: the second id of `Uid:` in `/proc/self/status`).
fn effective_uid() -> Result<u32, Failure> {
    let status = fs::read_to_string(PROC_STATUS).map_err(|error| fail("cannot read this process's user id", error))?;
    status
        .lines()
        .find_map(|line| line.strip_prefix(PROC_UID_FIELD))
        .and_then(|ids| ids.split_whitespace().nth(EFFECTIVE_UID_INDEX))
        .and_then(|id| id.parse().ok())
        .ok_or_else(|| Failure("cannot read this process's user id".to_string()))
}

/// Refuses to go on unless this process runs as the data directory's owner (the service user), so
/// every file a command creates there (the database, its log, the lock files) stays the service's:
/// one admin command run as root would otherwise leave files the service cannot open. A missing
/// directory is created by this run, as its owner.
pub fn run_as_owner(data_dir: &Path) -> Result<(), Failure> {
    let Ok(metadata) = fs::metadata(data_dir) else {
        return Ok(());
    };
    let me = effective_uid()?;
    if metadata.uid() == me {
        return Ok(());
    }
    Err(Failure(format!(
        "{dir} belongs to uid {owner}, but this runs as uid {me}: run it as the owner of {dir} \
         (sudo -u akon-sync akon-sync …), so every file it makes there stays the service's",
        dir = data_dir.display(),
        owner = metadata.uid(),
    )))
}

/// Creates the data directory (0700) if it is missing.
pub fn ensure_private_dir(dir: &Path) -> Result<(), Failure> {
    if !dir.exists() {
        fs::DirBuilder::new()
            .recursive(true)
            .mode(PRIVATE_DIR_MODE)
            .create(dir)
            .map_err(|error| fail(&format!("cannot create {}", dir.display()), error))?;
    }
    Ok(())
}

/// Opens (creating if needed, 0600) the database with the server's settings.
pub fn open(path: &Path) -> Result<Connection, Failure> {
    if !path.exists() {
        OpenOptions::new()
            .write(true)
            .create_new(true)
            .mode(SECRET_FILE_MODE)
            .open(path)
            .map_err(|error| fail(&format!("cannot create {}", path.display()), error))?;
    }
    let connection = Connection::open(path).map_err(|error| fail(&format!("cannot open {}", path.display()), error))?;
    configure(&connection).map_err(|error| fail("cannot configure the database", error))?;
    Ok(connection)
}

fn configure(connection: &Connection) -> rusqlite::Result<()> {
    connection.busy_timeout(Duration::from_millis(BUSY_TIMEOUT_MS))?;
    connection.pragma_update(None, "journal_mode", "WAL")?;
    connection.pragma_update(None, "synchronous", "FULL")?;
    Ok(())
}

/// Opens a database or a backup read-only, for a check.
pub fn open_read_only(path: &Path) -> Result<Connection, Failure> {
    let flags = OpenFlags::SQLITE_OPEN_READ_ONLY | OpenFlags::SQLITE_OPEN_NO_MUTEX;
    let connection = Connection::open_with_flags(path, flags)
        .map_err(|error| fail(&format!("cannot open {}", path.display()), error))?;
    connection
        .busy_timeout(Duration::from_millis(BUSY_TIMEOUT_MS))
        .map_err(|error| fail("cannot configure the database", error))?;
    Ok(connection)
}

/// SQLite's integrity check: `Ok` when it answers "ok", else every problem it lists.
pub fn integrity(connection: &Connection) -> Result<(), Vec<String>> {
    let found = connection
        .prepare("PRAGMA integrity_check")
        .and_then(|mut statement| {
            statement.query_map([], |row| row.get::<_, String>(0))?.collect::<rusqlite::Result<Vec<_>>>()
        })
        .map_err(|error| vec![error.to_string()])?;
    if found.iter().map(String::as_str).eq([INTEGRITY_OK]) {
        Ok(())
    } else {
        Err(found)
    }
}

/// The data directory's lock, held while `serve` or `restore` runs.
pub struct DataLock(#[allow(dead_code)] File);

/// Takes the data directory's lock without waiting.
pub fn lock(data_dir: &Path) -> Result<DataLock, Failure> {
    let path = data_dir.join(LOCK_FILE);
    let file = OpenOptions::new()
        .read(true)
        .write(true)
        .create(true)
        .truncate(false)
        .mode(SECRET_FILE_MODE)
        .open(&path)
        .map_err(|error| fail(&format!("cannot open {}", path.display()), error))?;
    match file.try_lock() {
        Ok(()) => Ok(DataLock(file)),
        Err(fs::TryLockError::WouldBlock) => {
            Err(Failure(format!("another akon-sync holds {}; stop `akon-sync serve` first", path.display())))
        }
        Err(fs::TryLockError::Error(error)) => Err(fail(&format!("cannot lock {}", path.display()), error)),
    }
}

fn lock_file(data_dir: &Path, name: &str) -> Result<File, Failure> {
    let path = data_dir.join(name);
    OpenOptions::new()
        .read(true)
        .write(true)
        .create(true)
        .truncate(false)
        .mode(SECRET_FILE_MODE)
        .open(&path)
        .map_err(|error| fail(&format!("cannot open {}", path.display()), error))
}

/// The admin tools' lock: shared by `backup`, `invite` and `check`, taken alone by `restore`.
pub struct ToolsLock(#[allow(dead_code)] File);

/// Takes the tools' lock shared (a tool), refused while a restore runs.
pub fn tool_lock(data_dir: &Path) -> Result<ToolsLock, Failure> {
    let file = lock_file(data_dir, TOOLS_LOCK_FILE)?;
    match file.try_lock_shared() {
        Ok(()) => Ok(ToolsLock(file)),
        Err(fs::TryLockError::WouldBlock) => Err(Failure("a restore is running; try again when it has ended".into())),
        Err(fs::TryLockError::Error(error)) => Err(fail("cannot lock the admin tools", error)),
    }
}

/// Takes the tools' lock alone (a restore), refused while any tool runs.
pub fn restore_lock(data_dir: &Path) -> Result<ToolsLock, Failure> {
    let file = lock_file(data_dir, TOOLS_LOCK_FILE)?;
    match file.try_lock() {
        Ok(()) => Ok(ToolsLock(file)),
        Err(fs::TryLockError::WouldBlock) => Err(Failure(
            "an akon-sync tool is running (a backup, an invite or a check); try again when it has ended".into(),
        )),
        Err(fs::TryLockError::Error(error)) => Err(fail("cannot lock the admin tools", error)),
    }
}

/// The scope of a table name (`a_<id>_`, `names_<n>_`, `addresses_<n>_`, `invites_`), if it has
/// one, with the table's own name after it.
fn split_scope(name: &str) -> Option<(&str, &str)> {
    if let Some(table) = name.strip_prefix(INVITES_SCOPE) {
        return Some((INVITES_SCOPE, table));
    }
    let (prefix, rest) = if let Some(rest) = name.strip_prefix(ACCOUNT_SCOPE_PREFIX) {
        (ACCOUNT_SCOPE_PREFIX, rest)
    } else {
        let prefix = SHARD_PREFIXES.iter().find(|prefix| name.starts_with(**prefix))?;
        (*prefix, name.get(prefix.len()..)?)
    };
    let (key, table) = rest.split_once(SCOPE_END)?;
    let valid = if prefix == ACCOUNT_SCOPE_PREFIX {
        key.len() == ACCOUNT_ID_HEX_DIGITS && key.chars().all(|digit| digit.is_ascii_hexdigit())
    } else {
        !key.is_empty() && key.chars().all(|digit| digit.is_ascii_digit())
    };
    let scope_len = prefix.len().checked_add(key.len())?.checked_add(SCOPE_END.len())?;
    valid.then_some((name.get(..scope_len)?, table)).filter(|(_, table)| !table.is_empty())
}

/// Whether `connection` holds an akon-sync database: every table in one of the roles' scopes, and
/// every scope with its `schema_version` table (an app export, any other SQLite file, or one whose
/// table names only look like akon-sync's, is not one).
pub fn is_server_database(connection: &Connection) -> rusqlite::Result<bool> {
    let mut statement = connection
        .prepare("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite\\_%' ESCAPE '\\'")?;
    let names = statement.query_map([], |row| row.get::<_, String>(0))?.collect::<rusqlite::Result<Vec<_>>>()?;
    let Some(scopes) = names.iter().map(|name| split_scope(name).map(|(scope, _)| scope)).collect::<Option<Vec<_>>>()
    else {
        return Ok(false);
    };
    Ok(!scopes.is_empty()
        && scopes.iter().all(|scope| names.iter().any(|name| *name == format!("{scope}{SCHEMA_TABLE}"))))
}

/// Refuses a secret file that its group or others may read.
pub fn check_owner_only(path: &Path) -> Result<(), Failure> {
    let mode = fs::metadata(path).map_err(|error| fail(&format!("cannot read {}", path.display()), error))?;
    if mode.permissions().mode() & NOT_OWNER_BITS != 0 {
        return Err(Failure(format!("{} is readable by others; run `chmod 600 {}`", path.display(), path.display())));
    }
    Ok(())
}

/// Flushes a directory entry (after a rename) to disk.
pub fn sync_dir(dir: &Path) -> io::Result<()> {
    File::open(dir)?.sync_all()
}
