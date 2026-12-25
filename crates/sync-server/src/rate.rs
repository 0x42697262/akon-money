//! Fixed-window rate buckets (§17), kept exactly in the role's own storage (the platform's rate
//! limiter is approximate and per location).

use sync::wire::WireError;

use crate::constants::MS_PER_SECOND;
use crate::model::Bucket;
use crate::storage::{BucketStore, Stored};

/// A limit of `limit` hits per `window_ms`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Rate {
    pub limit: u32,
    pub window_ms: u64,
}

/// Counts one hit on `key`, or answers `RateLimited` with the seconds until the window ends.
pub fn hit(store: &mut impl BucketStore, key: &str, rate: Rate, now: u64) -> Stored<Result<(), WireError>> {
    let mut bucket = match store.bucket(key)? {
        Some(bucket) if now < bucket.window_start.saturating_add(rate.window_ms) => bucket,
        _ => Bucket { key: key.to_string(), window_start: now, count: 0 },
    };
    if bucket.count >= rate.limit {
        let ends = bucket.window_start.saturating_add(rate.window_ms);
        return Ok(Err(WireError::RateLimited { retry_after_s: seconds_until(now, ends) }));
    }
    bucket.count = bucket.count.saturating_add(1);
    store.put_bucket(&bucket)?;
    Ok(Ok(()))
}

/// Whole seconds from `now` until `then`, at least 1.
pub fn seconds_until(now: u64, then: u64) -> u64 {
    then.saturating_sub(now).div_ceil(MS_PER_SECOND).max(1)
}
