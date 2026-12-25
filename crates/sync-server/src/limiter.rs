//! The address role (phase 4): the per-IP buckets of `LOGIN_RATE`, `RECOVERY_RATE` and
//! `REGISTER_RATE` (§17), spread over `ROLE_SHARDS` objects ([`address_object`]) so a new client
//! address never gets an object of its own (gate A M1).

use sync::wire::WireError;

use crate::constants::MS_PER_DAY;
use crate::directory::{shard_object, Limit};
use crate::rate;
use crate::storage::{LimiterStore, Stored};

/// The object of the address role that holds `address`.
pub fn address_object(address: &str) -> String {
    shard_object("addresses", address)
}

/// One hit on `address`'s bucket for `limit`.
pub fn handle(store: &mut impl LimiterStore, now: u64, address: &str, limit: Limit) -> Stored<Result<(), WireError>> {
    let stale = now.saturating_sub(MS_PER_DAY);
    if store.has_buckets_before(stale)? {
        store.delete_buckets_before(stale)?;
    }
    rate::hit(store, &format!("{}:{address}", limit.key()), limit.rate(), now)
}
