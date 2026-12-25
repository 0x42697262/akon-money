//! One account name (phase 4): which account holds it, and the per-account `LOGIN_RATE` and
//! `RECOVERY_RATE` buckets. They live with the name, not the account, so an unknown name is limited
//! exactly like a known one and the limits reveal nothing about which names exist.

use serde::{Deserialize, Serialize};
use sync::wire::WireError;
use uuid::Uuid;

use crate::constants::{HOURLY_WINDOW_MS, LOGIN_RATE, LOGIN_RATE_WINDOW_MS, MS_PER_DAY, RECOVERY_RATE};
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

/// One call into a name.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "call", rename_all = "snake_case")]
pub enum DirectoryCall {
    /// The account that holds the name.
    Lookup,
    /// Claims the name for `account_id`; `replacing` names the claim the caller found stale (its
    /// account no longer exists), which is replaced only if it is still the claim.
    Claim { account_name: String, account_id: Uuid, replacing: Option<Uuid> },
    /// One hit on a bucket of this name.
    Hit { limit: Limit },
}

/// What a name answers.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "answer", rename_all = "snake_case")]
pub enum DirectoryAnswer {
    Holder { account_id: Option<Uuid> },
    Claimed,
    Taken { account_id: Uuid },
    Counted,
}

pub fn handle(
    store: &mut impl DirectoryStore,
    now: u64,
    call: DirectoryCall,
) -> Stored<Result<DirectoryAnswer, WireError>> {
    store.delete_buckets_before(now.saturating_sub(MS_PER_DAY))?;
    match call {
        DirectoryCall::Lookup => {
            Ok(Ok(DirectoryAnswer::Holder { account_id: store.claim()?.map(|claim| claim.account_id) }))
        }
        DirectoryCall::Claim { account_name, account_id, replacing } => {
            match store.claim()? {
                Some(claim) if claim.account_id == account_id => return Ok(Ok(DirectoryAnswer::Claimed)),
                Some(claim) if Some(claim.account_id) != replacing => {
                    return Ok(Ok(DirectoryAnswer::Taken { account_id: claim.account_id }))
                }
                _ => {}
            }
            store.put_claim(&NameClaim { account_name, account_id, claimed_at: now })?;
            Ok(Ok(DirectoryAnswer::Claimed))
        }
        DirectoryCall::Hit { limit } => {
            Ok(rate::hit(store, limit.key(), limit.rate(), now)?.map(|()| DirectoryAnswer::Counted))
        }
    }
}
