//! The self-hosted server's defaults and fixed names. Every default is also a command-line option
//! (`config.rs`) and a NixOS module option (`module.nix`); a test keeps the module in step.

/// Where the database, the OPAQUE setup and the lock file live.
pub const DEFAULT_DATA_DIR: &str = "/var/lib/akon-sync";
/// The address `serve` listens on: loopback only, behind a tunnel or a reverse proxy.
pub const DEFAULT_LISTEN: &str = "127.0.0.1";
/// The port `serve` listens on.
pub const DEFAULT_PORT: u16 = 8790;
/// How many backups `backup` keeps in its directory, and the bounds of the option.
pub const DEFAULT_BACKUP_KEEP: u32 = 14;
pub const BACKUP_KEEP_MIN: u32 = 1;
pub const BACKUP_KEEP_MAX: u32 = 3_650;
/// Requests answered at once; one more is refused with `503` and `retry-after`.
pub const DEFAULT_MAX_CONCURRENT_REQUESTS: usize = 32;
/// Connections open at once; one more waits in the listen queue until another closes. Each holds
/// at most `MAX_HEAD_BYTES` of an unfinished head, so the open connections hold at most 16 MiB.
pub const DEFAULT_MAX_CONNECTIONS: usize = 256;
/// Seconds a connection may take to send a request's head, counted from its opening or from the end
/// of its previous answer, so it also closes an idle kept-alive connection.
pub const DEFAULT_HEADER_TIMEOUT_S: u64 = 20;
/// Seconds a connection may stay unable to write (its client reads no answers) before it is
/// closed: a client that pipelines requests and never reads would otherwise hold its place forever.
pub const DEFAULT_WRITE_TIMEOUT_S: u64 = 20;
/// Seconds a connection may stay open, however busy: then it finishes the request it is on and
/// closes (the tunnel opens a new one), and one that has not finished `SHUTDOWN_WAIT_S` later is
/// dropped. This bounds a client that reads its answers just fast enough to beat the write timeout.
pub const DEFAULT_CONNECTION_LIFETIME_S: u64 = 600;
/// The bytes a connection may buffer while it reads a request's head (hyper's read buffer); a
/// longer head is answered `431` and the connection closed.
pub const MAX_HEAD_BYTES: usize = 64 * 1024;
/// The pause after the listener fails to accept a connection (out of file descriptors, say).
pub const ACCEPT_ERROR_PAUSE_MS: u64 = 1_000;
/// How long a stopping server lets its open connections finish.
pub const SHUTDOWN_WAIT_S: u64 = 10;
/// A body over the request limit is still read, and dropped, up to this many bytes, so the client
/// gets its `413` instead of a reset; one declared or sent beyond it is answered at once and its
/// connection closed. Four times the request limit; the request timeout bounds the reading too.
pub const TOO_LARGE_DRAIN_BYTES: usize = 8 << 20;
/// The longest a request may take, reading its body included, before it is answered `503`.
pub const DEFAULT_REQUEST_TIMEOUT_S: u64 = 30;
/// How often `serve` expires what has run out in every account (login states, tokens, staged
/// snapshots, deleted accounts at the end of their notice).
pub const HOUSEKEEPING_INTERVAL_S: u64 = 3_600;

/// The database file in the data directory.
pub const DATABASE_FILE: &str = "sync.db";
/// The OPAQUE `ServerSetup` (base64url) in the data directory, mode 0600.
pub const SETUP_FILE: &str = "server-setup";
/// The lock `serve` and `restore` hold, so neither runs next to the other.
pub const LOCK_FILE: &str = "akon-sync.lock";
/// The lock the admin tools share and `restore` takes alone, so a restore never runs next to a
/// backup, an invite or a check.
pub const TOOLS_LOCK_FILE: &str = "akon-sync-tools.lock";
/// A restore keeps a checked copy of the database it replaced under this name; older ones move to
/// `.1`, `.2`, …, and only the newest `BEFORE_RESTORE_KEEP` stay.
pub const BEFORE_RESTORE_FILE: &str = "sync.db.before-restore";
pub const BEFORE_RESTORE_KEEP: usize = 3;
/// A backup's partial file older than this was left by a run that was killed; the next run deletes
/// it (a running backup writes to its own partial file all the time).
pub const STALE_PARTIAL_S: u64 = 3_600;
/// A restore's copy before it replaces the database.
pub const RESTORING_FILE: &str = "sync.db.restoring";
/// Backups are named `sync-<UTC time>.db`, written as `.sync-<UTC time>.db.partial` first.
pub const BACKUP_PREFIX: &str = "sync-";
pub const BACKUP_SUFFIX: &str = ".db";
pub const BACKUP_PARTIAL_PREFIX: &str = ".";
pub const BACKUP_PARTIAL_SUFFIX: &str = ".partial";
/// The UTC time in a backup's name.
pub const BACKUP_TIME_FORMAT: &str = "%Y%m%dT%H%M%SZ";
/// Pages copied per step of the online backup, and the pause between steps.
pub const BACKUP_PAGES_PER_STEP: std::ffi::c_int = 1_024;
pub const BACKUP_STEP_PAUSE_MS: u64 = 5;

/// Owner-only modes of the secret file, the database, the backups and their directories.
pub const SECRET_FILE_MODE: u32 = 0o600;
pub const PRIVATE_DIR_MODE: u32 = 0o700;
/// The mode bits a secret file must not have (group and other).
pub const NOT_OWNER_BITS: u32 = 0o077;

/// How long a database call waits for another process's lock (an admin tool next to `serve`).
pub const BUSY_TIMEOUT_MS: u64 = 5_000;
/// Random bytes of a request id.
pub const REQUEST_ID_BYTES: usize = 8;
/// The answer of SQLite's integrity check when nothing is wrong.
pub const INTEGRITY_OK: &str = "ok";
/// Hex digits of an invite's hash that `invite --list` shows as its id.
pub const INVITE_ID_HEX_DIGITS: usize = 8;
