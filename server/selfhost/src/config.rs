//! The command line: every setting is an option with a safe default (`constants.rs`), parsed once
//! here. The registration mode is the typed `RegistrationMode` of `crates/sync-server`; an unknown
//! value stops the program with the list of the values it takes.

use std::net::IpAddr;
use std::path::PathBuf;

use clap::{Args, Parser, Subcommand};
use sync_server::constants::{
    Limits, ACCOUNT_QUOTA_BYTES, INVITE_TTL_DAYS, INVITE_TTL_MAX_DAYS, INVITE_TTL_MIN_DAYS, MAX_DEVICES,
    MAX_OPS_PER_DAY, MAX_SNAPSHOT_BYTES,
};
use sync_server::invite::RegistrationMode;

use crate::constants::{
    BACKUP_KEEP_MAX, BACKUP_KEEP_MIN, DEFAULT_BACKUP_KEEP, DEFAULT_CONNECTION_LIFETIME_S, DEFAULT_DATA_DIR,
    DEFAULT_HEADER_TIMEOUT_S, DEFAULT_LISTEN, DEFAULT_MAX_CONCURRENT_REQUESTS, DEFAULT_MAX_CONNECTIONS, DEFAULT_PORT,
    DEFAULT_REQUEST_TIMEOUT_S, DEFAULT_WRITE_TIMEOUT_S,
};

/// The smallest value of a limit option.
const LIMIT_MIN: u64 = 1;
const DEVICES_MIN: u32 = 1;

#[derive(Debug, Parser)]
#[command(name = "akon-sync", version, about = "The self-hosted Akon Money sync server and its admin tools")]
pub struct Cli {
    #[command(subcommand)]
    pub command: Command,
}

#[derive(Debug, Subcommand)]
pub enum Command {
    /// Answers the sync protocol over HTTP.
    Serve(ServeArgs),
    /// Generates the OPAQUE server setup (once) and prints the public key the app pins.
    Setup(DataDir),
    /// Prints the public key of the existing server setup.
    PublicKey(DataDir),
    /// Mints a one-time invite code, lists the invites, or revokes one.
    Invite(InviteArgs),
    /// Writes a consistent copy of the database into a directory and keeps the newest ones.
    Backup(BackupArgs),
    /// Replaces the database with a backup (stop `serve` first).
    Restore(RestoreArgs),
    /// Runs SQLite's integrity check on the database or on a backup.
    Check(CheckArgs),
    /// Lists the accounts, or deletes one (say, one made with a leaked invite).
    Account(AccountArgs),
}

#[derive(Debug, Clone, Args)]
pub struct DataDir {
    /// The directory of the database, the server setup and the lock file.
    #[arg(long, default_value = DEFAULT_DATA_DIR)]
    pub data_dir: PathBuf,
}

#[derive(Debug, Clone, Args)]
pub struct ServeArgs {
    #[command(flatten)]
    pub data: DataDir,
    /// The address to listen on. `cf-connecting-ip` is trusted only from a loopback peer.
    #[arg(long, default_value = DEFAULT_LISTEN)]
    pub listen: IpAddr,
    /// The port to listen on (0: any free port, printed on start).
    #[arg(long, default_value_t = DEFAULT_PORT)]
    pub port: u16,
    /// Who may create an account: invite, first-account or closed.
    #[arg(long, default_value = RegistrationMode::DEFAULT.as_str(), value_parser = parse_registration)]
    pub registration: RegistrationMode,
    /// Bytes of ops and snapshots one account may store.
    #[arg(long, default_value_t = ACCOUNT_QUOTA_BYTES, value_parser = clap::value_parser!(u64).range(LIMIT_MIN..))]
    pub account_quota_bytes: u64,
    /// Ops one account may push per UTC day.
    #[arg(long, default_value_t = MAX_OPS_PER_DAY, value_parser = clap::value_parser!(u64).range(LIMIT_MIN..))]
    pub max_ops_per_day: u64,
    /// Devices one account may have.
    #[arg(long, default_value_t = MAX_DEVICES, value_parser = clap::value_parser!(u32).range(i64::from(DEVICES_MIN)..))]
    pub max_devices: u32,
    /// Encrypted bytes of one snapshot.
    #[arg(long, default_value_t = MAX_SNAPSHOT_BYTES, value_parser = clap::value_parser!(u64).range(LIMIT_MIN..))]
    pub max_snapshot_bytes: u64,
    /// Requests answered at once; more are answered 503.
    #[arg(long, default_value_t = DEFAULT_MAX_CONCURRENT_REQUESTS, value_parser = parse_positive_usize)]
    pub max_concurrent_requests: usize,
    /// Seconds a request may take, its body included, before it is answered 503.
    #[arg(long, default_value_t = DEFAULT_REQUEST_TIMEOUT_S, value_parser = clap::value_parser!(u64).range(LIMIT_MIN..))]
    pub request_timeout_s: u64,
    /// Connections open at once; more wait in the listen queue.
    #[arg(long, default_value_t = DEFAULT_MAX_CONNECTIONS, value_parser = parse_positive_usize)]
    pub max_connections: usize,
    /// Seconds a connection may take to send a request's head (also the idle time of a kept-alive
    /// connection) before it is closed.
    #[arg(long, default_value_t = DEFAULT_HEADER_TIMEOUT_S, value_parser = clap::value_parser!(u64).range(LIMIT_MIN..))]
    pub header_timeout_s: u64,
    /// Seconds a connection may stay unable to write (its client reads no answers) before it is
    /// closed.
    #[arg(long, default_value_t = DEFAULT_WRITE_TIMEOUT_S, value_parser = clap::value_parser!(u64).range(LIMIT_MIN..))]
    pub write_timeout_s: u64,
    /// Seconds a connection may stay open; then it finishes its request and closes.
    #[arg(long, default_value_t = DEFAULT_CONNECTION_LIFETIME_S, value_parser = clap::value_parser!(u64).range(LIMIT_MIN..))]
    pub connection_lifetime_s: u64,
}

impl ServeArgs {
    pub fn limits(&self) -> Limits {
        Limits {
            account_quota_bytes: self.account_quota_bytes,
            max_ops_per_day: self.max_ops_per_day,
            max_devices: self.max_devices,
            max_snapshot_bytes: self.max_snapshot_bytes,
        }
    }
}

#[derive(Debug, Clone, Args)]
pub struct InviteArgs {
    #[command(flatten)]
    pub data: DataDir,
    /// Days the new code stays valid.
    #[arg(
        long,
        default_value_t = INVITE_TTL_DAYS,
        value_parser = clap::value_parser!(u64).range(INVITE_TTL_MIN_DAYS..=INVITE_TTL_MAX_DAYS),
        conflicts_with_all = ["list", "revoke"],
    )]
    pub days: u64,
    /// Lists the invites (never their codes) and the first-account slot.
    #[arg(long, conflicts_with = "revoke")]
    pub list: bool,
    /// Revokes an unused or used invite by its code.
    #[arg(long, value_name = "CODE")]
    pub revoke: Option<String>,
}

#[derive(Debug, Clone, Args)]
pub struct BackupArgs {
    #[command(flatten)]
    pub data: DataDir,
    /// Where the backups go (created 0700 if missing).
    pub dir: PathBuf,
    /// How many backups to keep there, newest first.
    #[arg(
        long,
        default_value_t = DEFAULT_BACKUP_KEEP,
        value_parser = clap::value_parser!(u32).range(i64::from(BACKUP_KEEP_MIN)..=i64::from(BACKUP_KEEP_MAX)),
    )]
    pub keep: u32,
}

#[derive(Debug, Clone, Args)]
pub struct RestoreArgs {
    #[command(flatten)]
    pub data: DataDir,
    /// The backup file to restore.
    pub file: PathBuf,
}

#[derive(Debug, Clone, Args)]
pub struct CheckArgs {
    #[command(flatten)]
    pub data: DataDir,
    /// A backup file to check instead of the database.
    #[arg(long)]
    pub file: Option<PathBuf>,
}

#[derive(Debug, Clone, Args)]
pub struct AccountArgs {
    #[command(flatten)]
    pub data: DataDir,
    /// Deletes this account at once: its devices are signed out, its data is gone, its name is
    /// free. Without it, the accounts are listed.
    #[arg(long, value_name = "ACCOUNT_ID")]
    pub delete: Option<uuid::Uuid>,
}

/// Reads `--registration`; the error names every value it takes.
pub fn parse_registration(text: &str) -> Result<RegistrationMode, String> {
    RegistrationMode::parse(text).map_err(|error| error.to_string())
}

fn parse_positive_usize(text: &str) -> Result<usize, String> {
    match text.parse::<usize>() {
        Ok(value) if value > 0 => Ok(value),
        _ => Err("expected a whole number of at least 1".to_string()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use clap::CommandFactory;

    #[test]
    fn the_command_line_is_consistent() {
        Cli::command().debug_assert();
    }

    #[test]
    fn serve_defaults_are_the_named_constants() {
        let Command::Serve(args) = Cli::parse_from(["akon-sync", "serve"]).command else {
            panic!("serve");
        };
        assert_eq!(args.data.data_dir, PathBuf::from(DEFAULT_DATA_DIR));
        assert_eq!(args.listen.to_string(), DEFAULT_LISTEN);
        assert!(args.listen.is_loopback());
        assert_eq!(args.port, DEFAULT_PORT);
        assert_eq!(args.registration, RegistrationMode::Invite);
        assert_eq!(args.limits(), Limits::default());
        assert_eq!(args.max_concurrent_requests, DEFAULT_MAX_CONCURRENT_REQUESTS);
        assert_eq!(args.request_timeout_s, DEFAULT_REQUEST_TIMEOUT_S);
        assert_eq!(args.max_connections, DEFAULT_MAX_CONNECTIONS);
        assert_eq!(args.header_timeout_s, DEFAULT_HEADER_TIMEOUT_S);
        assert_eq!(args.write_timeout_s, DEFAULT_WRITE_TIMEOUT_S);
        assert_eq!(args.connection_lifetime_s, DEFAULT_CONNECTION_LIFETIME_S);
    }

    #[test]
    fn every_registration_mode_parses_and_an_unknown_one_names_the_choices() {
        for mode in RegistrationMode::ALL {
            let Command::Serve(args) = Cli::parse_from(["akon-sync", "serve", "--registration", mode.as_str()]).command
            else {
                panic!("serve");
            };
            assert_eq!(args.registration, mode);
        }
        let error = Cli::try_parse_from(["akon-sync", "serve", "--registration", "open"]).unwrap_err().to_string();
        assert!(error.contains("expected one of: invite, first-account, closed"), "{error}");
    }

    #[test]
    fn limits_and_invite_days_refuse_values_outside_their_bounds() {
        assert!(Cli::try_parse_from(["akon-sync", "serve", "--max-devices", "0"]).is_err());
        assert!(Cli::try_parse_from(["akon-sync", "serve", "--max-concurrent-requests", "0"]).is_err());
        assert!(Cli::try_parse_from(["akon-sync", "serve", "--max-connections", "0"]).is_err());
        assert!(Cli::try_parse_from(["akon-sync", "serve", "--header-timeout-s", "0"]).is_err());
        assert!(Cli::try_parse_from(["akon-sync", "serve", "--write-timeout-s", "0"]).is_err());
        assert!(Cli::try_parse_from(["akon-sync", "serve", "--connection-lifetime-s", "0"]).is_err());
        assert!(Cli::try_parse_from(["akon-sync", "invite", "--days", "0"]).is_err());
        let too_long = (INVITE_TTL_MAX_DAYS + 1).to_string();
        assert!(Cli::try_parse_from(["akon-sync", "invite", "--days", too_long.as_str()]).is_err());
        assert!(Cli::try_parse_from(["akon-sync", "backup", "/tmp/x", "--keep", "0"]).is_err());
        let Command::Invite(args) = Cli::parse_from(["akon-sync", "invite"]).command else {
            panic!("invite");
        };
        assert_eq!(args.days, INVITE_TTL_DAYS);
    }
}
