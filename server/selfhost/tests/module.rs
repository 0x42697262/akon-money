//! The NixOS module (`module.nix`) and the binary take the same settings: the registration modes
//! of `RegistrationMode::ALL` in a `types.enum`, and the same defaults (the named constants).
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing, clippy::panic)]

use akon_sync::config::Cli;
use akon_sync::constants::{
    BACKUP_KEEP_MAX, BACKUP_KEEP_MIN, DEFAULT_BACKUP_KEEP, DEFAULT_DATA_DIR, DEFAULT_LISTEN, DEFAULT_MAX_CONNECTIONS,
    DEFAULT_PORT,
};
use clap::CommandFactory;
use sync_server::constants::{INVITE_TTL_DAYS, INVITE_TTL_MAX_DAYS, INVITE_TTL_MIN_DAYS};
use sync_server::invite::RegistrationMode;

const MODULE: &str = include_str!("../module.nix");

/// The text of option `name`'s `mkOption { ... }` block.
fn option(name: &str) -> &'static str {
    let start = MODULE.find(&format!("{name} = lib.mkOption")).unwrap_or_else(|| panic!("no option {name}"));
    let rest = &MODULE[start..];
    &rest[..rest.find("};").unwrap()]
}

fn quoted(text: &str) -> Vec<String> {
    text.split('"').skip(1).step_by(2).map(str::to_string).collect()
}

#[test]
fn the_module_offers_exactly_the_registration_modes_of_the_binary_with_the_same_default() {
    let block = option("registration");
    let list = &block[block.find("types.enum [").unwrap()..];
    let list = &list[..list.find(']').unwrap()];
    let expected: Vec<String> = RegistrationMode::ALL.iter().map(|mode| mode.as_str().to_string()).collect();
    assert_eq!(quoted(list), expected);
    assert!(block.contains(&format!("default = \"{}\";", RegistrationMode::DEFAULT.as_str())), "{block}");
}

#[test]
fn the_module_defaults_are_the_binary_defaults() {
    assert!(option("port").contains(&format!("default = {DEFAULT_PORT};")), "{}", option("port"));
    assert!(option("dataDir").contains(&format!("default = \"{DEFAULT_DATA_DIR}\";")), "{}", option("dataDir"));
    assert!(option("backupKeep").contains(&format!("default = {DEFAULT_BACKUP_KEEP};")), "{}", option("backupKeep"));
    assert!(option("inviteDays").contains(&format!("default = {INVITE_TTL_DAYS};")), "{}", option("inviteDays"));
}

#[test]
fn the_module_listens_where_the_binary_does_and_takes_only_an_address() {
    let block = option("listenAddress");
    assert!(block.contains(&format!("default = \"{DEFAULT_LISTEN}\";")), "{block}");
    assert!(block.contains("types.strMatching"), "the binary takes an IP literal only: {block}");
    let block = option("maxConnections");
    assert!(block.contains(&format!("default = {DEFAULT_MAX_CONNECTIONS};")), "{block}");
}

#[test]
fn the_module_bounds_are_the_binary_bounds() {
    let days = format!("types.ints.between {INVITE_TTL_MIN_DAYS} {INVITE_TTL_MAX_DAYS}");
    assert!(option("inviteDays").contains(&days), "{}", option("inviteDays"));
    let keep = format!("types.ints.between {BACKUP_KEEP_MIN} {BACKUP_KEEP_MAX}");
    assert!(option("backupKeep").contains(&keep), "{}", option("backupKeep"));
}

#[test]
fn every_flag_the_module_passes_is_one_the_binary_takes() {
    let known: Vec<String> = Cli::command()
        .get_subcommands()
        .flat_map(|command| command.get_arguments().filter_map(|argument| argument.get_long()).map(str::to_string))
        .collect();
    let passed: Vec<&str> =
        MODULE.split('"').filter(|text| text.starts_with("--") && text.len() > 2 && !text.contains(' ')).collect();
    assert!(passed.len() >= 12, "{passed:?}");
    for flag in passed {
        assert!(known.iter().any(|long| long == &flag[2..]), "the binary has no {flag}");
    }
    for flag in ["--max-connections", "--header-timeout-s", "--max-concurrent-requests", "--request-timeout-s"] {
        assert!(MODULE.contains(&format!("\"{flag}\"")), "the module never passes {flag}");
    }
}

#[test]
fn the_module_creates_the_data_directory_and_backs_up_outside_any_shared_tree_by_default() {
    assert!(MODULE.contains("[ \"d ${cfg.dataDir} 0700 akon-sync akon-sync -\" ]"), "no unconditional tmpfiles rule");
    assert!(option("backupDir").contains("default = \"/var/backup/akon-sync\";"), "{}", option("backupDir"));
    assert!(!MODULE.contains("/srv/"), "a backup path under /srv is shared by the file servers there");
}

#[test]
fn the_invite_command_runs_as_the_service_user() {
    let start = MODULE.find("inviteCommand = ").unwrap();
    let script = &MODULE[start..start + MODULE[start..].find("\'\';\n").unwrap()];
    assert!(script.contains("runuser -u akon-sync --"), "{script}");
    assert!(script.contains("exit 1"), "{script}");
}

#[test]
fn the_server_may_open_more_files_than_connections() {
    assert!(MODULE.contains("LimitNOFILE = cfg.maxConnections + extraOpenFiles;"));
}

#[test]
fn every_admin_command_on_the_path_runs_as_the_service_user() {
    assert!(
        MODULE.contains("environment.systemPackages = [ adminCommand inviteCommand ];"),
        "the raw binary is on the PATH"
    );
    let start = MODULE.find("adminCommand = pkgs.writeShellScriptBin \"akon-sync\"").expect("no akon-sync wrapper");
    let script = &MODULE[start..start + MODULE[start..].find("'';\n").unwrap()];
    assert!(
        script.contains("root) exec ${pkgs.util-linux}/bin/runuser -u akon-sync -- ${lib.getExe cfg.package} \"$@\""),
        "{script}"
    );
    assert!(script.contains("exit 1"), "{script}");
}

#[test]
fn the_lock_files_are_the_services_from_the_first_boot() {
    for lock in ["akon-sync.lock", "akon-sync-tools.lock"] {
        let rule = format!("\"f ${{cfg.dataDir}}/{lock} 0600 akon-sync akon-sync -\"");
        assert!(MODULE.contains(&rule), "no tmpfiles rule {rule}");
    }
}

#[test]
fn the_backup_runs_only_once_the_server_has_a_database() {
    let start = MODULE.find("systemd.services.akon-sync-backup").unwrap();
    let unit = &MODULE[start..start + MODULE[start..].find("systemd.timers").unwrap()];
    assert!(
        unit.contains("unitConfig.ConditionPathExists = \"${cfg.dataDir}/sync.db\";"),
        "a timer run before setup must skip, not fail: {unit}"
    );
}
