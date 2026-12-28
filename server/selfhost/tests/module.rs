//! The NixOS module (`module.nix`) and the binary take the same settings: the registration modes
//! of `RegistrationMode::ALL` in a `types.enum`, and the same defaults (the named constants).
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing, clippy::panic)]

use akon_sync::constants::{DEFAULT_BACKUP_KEEP, DEFAULT_DATA_DIR, DEFAULT_PORT};
use sync_server::constants::INVITE_TTL_DAYS;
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
