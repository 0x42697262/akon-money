//! The name role (phase 4): which account holds a name, and the per-account `LOGIN_RATE` and
//! `RECOVERY_RATE` buckets. They live with the name, not the account, so an unknown name is limited
//! exactly like a known one and the limits reveal nothing about which names exist. The names are
//! spread over [`ROLE_SHARDS`] objects ([`name_object`]), so a request that names a new name never
//! gets an object of its own (gate A M1).

use serde::{Deserialize, Serialize};
use sync::wire::WireError;
use uuid::Uuid;

use sha2::{Digest, Sha256};

use crate::constants::{
    HOURLY_WINDOW_MS, LOGIN_RATE, LOGIN_RATE_WINDOW_MS, MS_PER_DAY, REAUTH_TTL_MS, RECOVERY_RATE, ROLE_SHARDS,
};
use crate::model::NameClaim;
use crate::rate::{self, Rate};
use crate::storage::{DirectoryStore, Stored};

/// The buckets of a name and of a client address.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Limit {
    Login,
    Recovery,
    RegisterStart,
    RegisterFinish,
}

impl Limit {
    pub fn rate(self) -> Rate {
        match self {
            Self::Login => Rate { limit: LOGIN_RATE, window_ms: LOGIN_RATE_WINDOW_MS },
            Self::Recovery => Rate { limit: RECOVERY_RATE, window_ms: HOURLY_WINDOW_MS },
            Self::RegisterStart | Self::RegisterFinish => {
                Rate { limit: crate::constants::REGISTER_RATE, window_ms: HOURLY_WINDOW_MS }
            }
        }
    }

    pub fn key(self) -> &'static str {
        match self {
            Self::Login => "login",
            Self::Recovery => "recovery",
            Self::RegisterStart => "register-start",
            Self::RegisterFinish => "register-finish",
        }
    }
}

/// The object of a fixed set of `ROLE_SHARDS` that holds `key` (a name or a client address):
/// `<prefix>-<index>`, the index from SHA-256 of the key.
pub fn shard_object(prefix: &str, key: &str) -> String {
    let digest = Sha256::digest(key.as_bytes());
    let first = digest.first().copied().map_or(0, usize::from);
    format!("{prefix}-{}", first.checked_rem(ROLE_SHARDS).unwrap_or(0))
}

/// The object of the name role that holds `account_name`.
pub fn name_object(account_name: &str) -> String {
    shard_object("names", account_name)
}

/// One call into the name role.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "call", rename_all = "snake_case")]
pub enum DirectoryCall {
    /// The account that holds the name.
    Lookup { account_name: String },
    /// Claims the name for `account_id`; `replacing` names the claim the caller found stale, which
    /// is replaced only if it is still the claim, and, when its account does not exist at all
    /// (`holder_deleted` false), only once it is `REAUTH_TTL` old: a younger one may be a
    /// registration whose account is not created yet (gate A L2). A deleted account's claim goes
    /// at once.
    Claim { account_name: String, account_id: Uuid, replacing: Option<Uuid>, holder_deleted: bool },
    /// One hit on a bucket of the name.
    Hit { account_name: String, limit: Limit },
    /// Hands the name from `from` to `to` (or frees it), only if `from` still holds it: a
    /// registration gives back a name its account could not take (gate A round 2, L3; gate B
    /// round 2, L1).
    Hand { account_name: String, from: Uuid, to: Option<Uuid> },
}

/// What a name answers.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "answer", rename_all = "snake_case")]
pub enum DirectoryAnswer {
    Holder {
        account_id: Option<Uuid>,
    },
    /// The claim is the caller's, made (or renewed) at `claimed_at`.
    Claimed {
        claimed_at: u64,
    },
    Taken {
        account_id: Uuid,
    },
    Counted,
    /// Whether `Hand` moved the claim.
    Handed {
        moved: bool,
    },
}

pub fn handle(
    store: &mut impl DirectoryStore,
    now: u64,
    call: DirectoryCall,
) -> Stored<Result<DirectoryAnswer, WireError>> {
    let stale = now.saturating_sub(MS_PER_DAY);
    if store.has_buckets_before(stale)? {
        store.delete_buckets_before(stale)?;
    }
    match call {
        DirectoryCall::Lookup { account_name } => {
            Ok(Ok(DirectoryAnswer::Holder { account_id: store.claim(&account_name)?.map(|claim| claim.account_id) }))
        }
        DirectoryCall::Claim { account_name, account_id, replacing, holder_deleted } => {
            match store.claim(&account_name)? {
                Some(claim) if claim.account_id == account_id => {
                    store.put_claim(&NameClaim { claimed_at: now, ..claim })?;
                    return Ok(Ok(DirectoryAnswer::Claimed { claimed_at: now }));
                }
                Some(claim)
                    if Some(claim.account_id) != replacing
                        || (!holder_deleted && now < claim.claimed_at.saturating_add(REAUTH_TTL_MS)) =>
                {
                    return Ok(Ok(DirectoryAnswer::Taken { account_id: claim.account_id }))
                }
                _ => {}
            }
            store.put_claim(&NameClaim { account_name, account_id, claimed_at: now })?;
            Ok(Ok(DirectoryAnswer::Claimed { claimed_at: now }))
        }
        DirectoryCall::Hand { account_name, from, to } => {
            let Some(claim) = store.claim(&account_name)?.filter(|claim| claim.account_id == from) else {
                return Ok(Ok(DirectoryAnswer::Handed { moved: false }));
            };
            match to {
                Some(account_id) => store.put_claim(&NameClaim { account_id, claimed_at: now, ..claim })?,
                None => store.delete_claim(&account_name)?,
            }
            Ok(Ok(DirectoryAnswer::Handed { moved: true }))
        }
        DirectoryCall::Hit { account_name, limit } => {
            let key = format!("{}:{account_name}", limit.key());
            Ok(rate::hit(store, &key, limit.rate(), now)?.map(|()| DirectoryAnswer::Counted))
        }
    }
}
