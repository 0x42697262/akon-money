//! The registration role (ADR 0031, `docs/sync-protocol.md` §15 "Registration"): who may create a
//! new account. The mode is deployment configuration ([`RegistrationMode`]), parsed once where the
//! host reads its configuration:
//!
//! - `invite` (the default): a sign-up needs a one-time invite code the server's owner minted with
//!   the host's admin tool; the server keeps only the code's hash ([`sync::invite`]);
//! - `first-account`: the first sign-up takes the server's single slot, every later one is refused
//!   while that account lives;
//! - `closed`: no sign-up at all.
//!
//! Invites and the first-account slot live in one object ([`INVITE_OBJECT`]), a single writer, so
//! redeeming one checks and marks it in one transaction. A slot is redeemed for an account id just
//! before that account is created and handed back when the creation fails, with the name claim's
//! rule for a crash in between: a slot whose account does not exist `REAUTH_TTL` after it was
//! redeemed may be taken again.

use serde::{Deserialize, Serialize};
use sync::wire::{Bytes, WireError};
use uuid::Uuid;

use crate::constants::REAUTH_TTL_MS;
use crate::model::InviteRow;
use crate::storage::{InviteStore, Stored};

/// The one object of the registration role.
pub const INVITE_OBJECT: &str = "invites";
/// The key of the first-account slot; an invite's key is a 32-byte hash, so the two never meet.
pub const FIRST_ACCOUNT_KEY: &[u8] = b"first-account";
/// The size of an invite's key (SHA-256).
pub const INVITE_HASH_BYTES: usize = 32;

/// Who may create a new account. There is deliberately no mode that lets anyone register: the
/// in-process test host alone may skip the check (the `open-registration-for-tests` feature, never
/// enabled in a host build).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "kebab-case")]
pub enum RegistrationMode {
    Invite,
    FirstAccount,
    Closed,
}

impl RegistrationMode {
    /// Every mode, in the order the configuration documents them.
    pub const ALL: [Self; 3] = [Self::Invite, Self::FirstAccount, Self::Closed];
    /// The mode of a host that sets none.
    pub const DEFAULT: Self = Self::Invite;

    /// The configuration value of the mode.
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Invite => "invite",
            Self::FirstAccount => "first-account",
            Self::Closed => "closed",
        }
    }

    /// Reads a configuration value; anything else is [`UnknownRegistrationMode`].
    pub fn parse(text: &str) -> Result<Self, UnknownRegistrationMode> {
        Self::ALL.into_iter().find(|mode| mode.as_str() == text).ok_or(UnknownRegistrationMode)
    }
}

impl Default for RegistrationMode {
    fn default() -> Self {
        Self::DEFAULT
    }
}

impl std::fmt::Display for RegistrationMode {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter.write_str(self.as_str())
    }
}

/// A registration mode that is not one of [`RegistrationMode::ALL`].
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct UnknownRegistrationMode;

impl std::fmt::Display for UnknownRegistrationMode {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        let names: Vec<&str> = RegistrationMode::ALL.iter().map(|mode| mode.as_str()).collect();
        write!(formatter, "unknown registration mode; expected one of: {}", names.join(", "))
    }
}

impl std::error::Error for UnknownRegistrationMode {}

/// What a host checks a sign-up against: its configured mode, or nothing at all in the in-process
/// test host.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Registration {
    Mode(RegistrationMode),
    /// TEST ONLY: the §19.3 suite signs up hundreds of accounts in process.
    #[cfg(feature = "open-registration-for-tests")]
    Unchecked,
}

impl Registration {
    /// What a host that configures nothing gets: the default mode, or, in the test build only,
    /// no check (the in-process hosts of the §19.3 suite).
    pub fn unconfigured() -> Self {
        #[cfg(feature = "open-registration-for-tests")]
        {
            Self::Unchecked
        }
        #[cfg(not(feature = "open-registration-for-tests"))]
        {
            Self::Mode(RegistrationMode::DEFAULT)
        }
    }
}

impl Registration {
    /// What a host reads from a setting that may be unset: `unset` when there is none; an unknown
    /// value refuses every sign-up (fail closed) and comes back so the host can log it.
    pub fn from_setting(value: Option<&str>, unset: RegistrationMode) -> (Self, Option<UnknownRegistrationMode>) {
        match value.map(RegistrationMode::parse) {
            None => (Self::Mode(unset), None),
            Some(Ok(mode)) => (Self::Mode(mode), None),
            Some(Err(unknown)) => (Self::Mode(RegistrationMode::Closed), Some(unknown)),
        }
    }
}

/// The unset mode of a host that cannot mint invites (the Worker: Cloudflare has no admin tool for
/// its objects yet), so a default deploy never asks for a code nobody can make.
pub const UNSET_WITHOUT_MINTING: RegistrationMode = RegistrationMode::Closed;

/// The slot a sign-up redeems.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "slot", rename_all = "snake_case")]
pub enum Slot {
    /// An invite, by the hash of its code.
    Invite {
        code_hash: Bytes,
    },
    FirstAccount,
}

impl Slot {
    fn key(&self) -> Vec<u8> {
        match self {
            Self::Invite { code_hash } => code_hash.0.clone(),
            Self::FirstAccount => FIRST_ACCOUNT_KEY.to_vec(),
        }
    }

    /// The refusal a sign-up gets for this slot.
    pub fn refusal(&self) -> WireError {
        match self {
            Self::Invite { .. } => WireError::InviteInvalid,
            Self::FirstAccount => WireError::RegistrationClosed,
        }
    }
}

/// One call into the registration role.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "call", rename_all = "snake_case")]
pub enum InviteCall {
    /// A new invite (the host's admin tool only; never reachable over HTTP).
    Mint { code_hash: Bytes, expires_at: u64 },
    /// Where a slot stands.
    Look { slot: Slot },
    /// Takes the slot for `account_id`. `replacing` names the holder the caller found gone, which
    /// is replaced only if it still holds the slot and, unless `holder_deleted`, only once its
    /// redemption is `REAUTH_TTL` old (a younger one may be a sign-up whose account is not created
    /// yet).
    Redeem { slot: Slot, account_id: Uuid, replacing: Option<Uuid>, holder_deleted: bool },
    /// Hands the slot back if `account_id` holds it (a sign-up whose account was not created).
    Release { slot: Slot, account_id: Uuid },
    /// Every invite and the slot (the admin tool's list).
    List,
    /// Deletes an invite (the admin tool).
    Revoke { code_hash: Bytes },
}

/// Where a slot stands.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "state", rename_all = "snake_case")]
pub enum SlotState {
    /// Free to redeem.
    Free,
    /// No such invite (never minted, revoked or run out).
    Missing,
    Held {
        account_id: Uuid,
        redeemed_at: u64,
    },
}

/// What the registration role answers.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "answer", rename_all = "snake_case")]
pub enum InviteAnswer {
    Minted,
    State { state: SlotState },
    Redeemed,
    Taken { account_id: Uuid },
    Released { moved: bool },
    Listed { invites: Vec<InviteRow> },
    Revoked { found: bool },
}

fn state(row: Option<&InviteRow>, slot: &Slot) -> SlotState {
    match (row, slot) {
        (None, Slot::FirstAccount) => SlotState::Free,
        (None, Slot::Invite { .. }) => SlotState::Missing,
        (Some(row), _) => match (row.redeemed_by, row.redeemed_at) {
            (Some(account_id), Some(redeemed_at)) => SlotState::Held { account_id, redeemed_at },
            _ => SlotState::Free,
        },
    }
}

pub fn handle(store: &mut impl InviteStore, now: u64, call: InviteCall) -> Stored<Result<InviteAnswer, WireError>> {
    if store.has_invites_expired(now)? {
        store.delete_invites_expired(now)?;
    }
    match call {
        InviteCall::Mint { code_hash, expires_at } => {
            if code_hash.0.len() != INVITE_HASH_BYTES || expires_at <= now {
                return Ok(Err(WireError::malformed("code_hash")));
            }
            let row = InviteRow { key: code_hash.0, created_at: now, expires_at, redeemed_by: None, redeemed_at: None };
            store.put_invite(&row)?;
            Ok(Ok(InviteAnswer::Minted))
        }
        InviteCall::Look { slot } => {
            let row = store.invite(&slot.key())?;
            Ok(Ok(InviteAnswer::State { state: state(row.as_ref(), &slot) }))
        }
        InviteCall::Redeem { slot, account_id, replacing, holder_deleted } => {
            let key = slot.key();
            let row = match (store.invite(&key)?, &slot) {
                (Some(row), _) => row,
                (None, Slot::FirstAccount) => {
                    InviteRow { key, created_at: now, expires_at: u64::MAX, redeemed_by: None, redeemed_at: None }
                }
                (None, Slot::Invite { .. }) => return Ok(Err(slot.refusal())),
            };
            if let SlotState::Held { account_id: holder, redeemed_at } = state(Some(&row), &slot) {
                let young = now < redeemed_at.saturating_add(REAUTH_TTL_MS);
                if holder != account_id && (Some(holder) != replacing || (!holder_deleted && young)) {
                    return Ok(Ok(InviteAnswer::Taken { account_id: holder }));
                }
            }
            store.put_invite(&InviteRow { redeemed_by: Some(account_id), redeemed_at: Some(now), ..row })?;
            Ok(Ok(InviteAnswer::Redeemed))
        }
        InviteCall::Release { slot, account_id } => {
            let key = slot.key();
            let Some(row) = store.invite(&key)?.filter(|row| row.redeemed_by == Some(account_id)) else {
                return Ok(Ok(InviteAnswer::Released { moved: false }));
            };
            match slot {
                Slot::FirstAccount => store.delete_invite(&key)?,
                Slot::Invite { .. } => store.put_invite(&InviteRow { redeemed_by: None, redeemed_at: None, ..row })?,
            }
            Ok(Ok(InviteAnswer::Released { moved: true }))
        }
        InviteCall::List => Ok(Ok(InviteAnswer::Listed { invites: store.invites()? })),
        InviteCall::Revoke { code_hash } => {
            let found = store.invite(&code_hash.0)?.is_some() && code_hash.0.len() == INVITE_HASH_BYTES;
            if found {
                store.delete_invite(&code_hash.0)?;
            }
            Ok(Ok(InviteAnswer::Revoked { found }))
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::memory::MemoryInvites;

    const NOW: u64 = 1_000_000_000;
    const DAY: u64 = crate::constants::MS_PER_DAY;
    const ALICE: Uuid = Uuid::from_u128(0xa);
    const BOB: Uuid = Uuid::from_u128(0xb);

    #[test]
    fn a_setting_is_read_as_its_mode_an_unset_one_as_the_hosts_and_an_unknown_one_refuses_all() {
        for mode in RegistrationMode::ALL {
            assert_eq!(
                Registration::from_setting(Some(mode.as_str()), RegistrationMode::Invite),
                (Registration::Mode(mode), None)
            );
        }
        assert_eq!(
            Registration::from_setting(None, UNSET_WITHOUT_MINTING),
            (Registration::Mode(RegistrationMode::Closed), None)
        );
        assert_eq!(
            Registration::from_setting(None, RegistrationMode::Invite).0,
            Registration::Mode(RegistrationMode::Invite)
        );
        assert_eq!(
            Registration::from_setting(Some("open"), RegistrationMode::FirstAccount),
            (Registration::Mode(RegistrationMode::Closed), Some(UnknownRegistrationMode))
        );
        assert_eq!(UNSET_WITHOUT_MINTING, RegistrationMode::Closed);
    }

    fn code(byte: u8) -> Slot {
        Slot::Invite { code_hash: Bytes(vec![byte; INVITE_HASH_BYTES]) }
    }

    fn call(store: &mut MemoryInvites, now: u64, call: InviteCall) -> Result<InviteAnswer, WireError> {
        handle(store, now, call).unwrap()
    }

    fn mint(store: &mut MemoryInvites, byte: u8) {
        let minted = call(store, NOW, InviteCall::Mint { code_hash: Bytes(vec![byte; 32]), expires_at: NOW + DAY });
        assert_eq!(minted, Ok(InviteAnswer::Minted));
    }

    fn redeem(store: &mut MemoryInvites, now: u64, slot: Slot, account_id: Uuid) -> Result<InviteAnswer, WireError> {
        call(store, now, InviteCall::Redeem { slot, account_id, replacing: None, holder_deleted: false })
    }

    #[test]
    fn the_modes_read_their_configuration_values_and_nothing_else() {
        for mode in RegistrationMode::ALL {
            assert_eq!(RegistrationMode::parse(mode.as_str()), Ok(mode));
        }
        assert_eq!(RegistrationMode::parse("open"), Err(UnknownRegistrationMode));
        assert_eq!(RegistrationMode::parse("Invite"), Err(UnknownRegistrationMode));
        assert_eq!(RegistrationMode::default(), RegistrationMode::Invite);
        let message = UnknownRegistrationMode.to_string();
        assert!(message.contains("invite, first-account, closed"), "{message}");
    }

    #[test]
    fn an_invite_is_redeemed_once_and_a_second_account_is_refused() {
        let mut store = MemoryInvites::default();
        assert_eq!(redeem(&mut store, NOW, code(1), ALICE), Err(WireError::InviteInvalid));
        mint(&mut store, 1);
        assert_eq!(
            call(&mut store, NOW, InviteCall::Look { slot: code(1) }),
            Ok(InviteAnswer::State { state: SlotState::Free })
        );
        assert_eq!(redeem(&mut store, NOW, code(1), ALICE), Ok(InviteAnswer::Redeemed));
        assert_eq!(redeem(&mut store, NOW + 1, code(1), ALICE), Ok(InviteAnswer::Redeemed), "a retry keeps it");
        assert_eq!(redeem(&mut store, NOW + 1, code(1), BOB), Ok(InviteAnswer::Taken { account_id: ALICE }));
    }

    #[test]
    fn an_invite_runs_out_at_its_expiry_and_is_then_gone() {
        let mut store = MemoryInvites::default();
        mint(&mut store, 2);
        assert_eq!(redeem(&mut store, NOW + DAY, code(2), ALICE), Err(WireError::InviteInvalid));
        assert!(store.0.is_empty(), "the run-out row is deleted");
        assert!(call(&mut store, NOW, InviteCall::Mint { code_hash: Bytes(vec![3; 32]), expires_at: NOW }).is_err());
        assert!(call(&mut store, NOW, InviteCall::Mint { code_hash: Bytes(vec![3; 8]), expires_at: NOW + 1 }).is_err());
    }

    #[test]
    fn a_holder_is_replaced_only_when_the_caller_names_it_and_its_redemption_is_old_or_its_account_deleted() {
        let mut store = MemoryInvites::default();
        mint(&mut store, 4);
        redeem(&mut store, NOW, code(4), ALICE).unwrap();
        let replace = |deleted| InviteCall::Redeem {
            slot: code(4),
            account_id: BOB,
            replacing: Some(ALICE),
            holder_deleted: deleted,
        };
        assert_eq!(call(&mut store, NOW + 1, replace(false)), Ok(InviteAnswer::Taken { account_id: ALICE }));
        assert_eq!(call(&mut store, NOW + REAUTH_TTL_MS, replace(false)), Ok(InviteAnswer::Redeemed));
        let mut store = MemoryInvites::default();
        mint(&mut store, 4);
        redeem(&mut store, NOW, code(4), ALICE).unwrap();
        assert_eq!(call(&mut store, NOW + 1, replace(true)), Ok(InviteAnswer::Redeemed));
    }

    #[test]
    fn a_release_hands_the_slot_back_only_from_its_holder() {
        let mut store = MemoryInvites::default();
        mint(&mut store, 5);
        redeem(&mut store, NOW, code(5), ALICE).unwrap();
        let release = |account_id| InviteCall::Release { slot: code(5), account_id };
        assert_eq!(call(&mut store, NOW, release(BOB)), Ok(InviteAnswer::Released { moved: false }));
        assert_eq!(call(&mut store, NOW, release(ALICE)), Ok(InviteAnswer::Released { moved: true }));
        assert_eq!(redeem(&mut store, NOW, code(5), BOB), Ok(InviteAnswer::Redeemed));
    }

    #[test]
    fn the_first_account_slot_needs_no_mint_never_runs_out_and_is_freed_by_a_release() {
        let mut store = MemoryInvites::default();
        let look = || InviteCall::Look { slot: Slot::FirstAccount };
        assert_eq!(call(&mut store, NOW, look()), Ok(InviteAnswer::State { state: SlotState::Free }));
        assert_eq!(redeem(&mut store, NOW, Slot::FirstAccount, ALICE), Ok(InviteAnswer::Redeemed));
        let far = NOW + 3_650 * DAY;
        assert_eq!(redeem(&mut store, far, Slot::FirstAccount, BOB), Ok(InviteAnswer::Taken { account_id: ALICE }));
        let release = InviteCall::Release { slot: Slot::FirstAccount, account_id: ALICE };
        assert_eq!(call(&mut store, far, release), Ok(InviteAnswer::Released { moved: true }));
        assert_eq!(call(&mut store, far, look()), Ok(InviteAnswer::State { state: SlotState::Free }));
    }

    #[test]
    fn a_revoked_invite_is_gone_and_the_list_holds_no_code() {
        let mut store = MemoryInvites::default();
        mint(&mut store, 6);
        let Ok(InviteAnswer::Listed { invites }) = call(&mut store, NOW, InviteCall::List) else {
            panic!("a list");
        };
        assert_eq!(invites.len(), 1);
        let revoke = InviteCall::Revoke { code_hash: Bytes(vec![6; 32]) };
        assert_eq!(call(&mut store, NOW, revoke.clone()), Ok(InviteAnswer::Revoked { found: true }));
        assert_eq!(call(&mut store, NOW, revoke), Ok(InviteAnswer::Revoked { found: false }));
        assert_eq!(redeem(&mut store, NOW, code(6), ALICE), Err(WireError::InviteInvalid));
    }
}
