//! One client address (phase 4): the per-IP buckets of `LOGIN_RATE`, `RECOVERY_RATE` and
//! `REGISTER_RATE` (§17).

use sync::wire::WireError;

use crate::constants::MS_PER_DAY;
use crate::directory::Limit;
use crate::rate;
use crate::storage::{LimiterStore, Stored};

/// One hit on the address's bucket for `limit`.
pub fn handle(store: &mut impl LimiterStore, now: u64, limit: Limit) -> Stored<Result<(), WireError>> {
    store.delete_buckets_before(now.saturating_sub(MS_PER_DAY))?;
    rate::hit(store, limit.key(), limit.rate(), now)
}
