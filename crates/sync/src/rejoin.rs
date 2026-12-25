//! The re-push rule of a re-join (`docs/sync-protocol.md` §14.3 step 3): which HLC a live state `P`
//! is re-pushed with, given the staged winner `R` of the same entity.

use uuid::Uuid;

use crate::constants::{HLC_MS_LOCAL_LIMIT, MAX_CLOCK_DRIFT_MS};
use crate::error::SyncError;
use crate::hlc::{bump_above, Hlc};

/// What happens to one live state at a re-join.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Repush {
    /// Written again as a local op with this HLC.
    Push(Hlc),
    /// Not above the staged state: already on the server or lost to a newer edit.
    Dropped,
    /// A far-future state another device wrote, which a rotation clamped and must stay clamped.
    ForeignFuture,
}

/// §14.3 step 3 for one live state `live` (authored by this device's current or a former id when
/// `live_is_own`), the staged state `staged`, and this device's new id.
pub fn repush(
    live: &Hlc,
    staged: Option<&Hlc>,
    new_device: Uuid,
    live_is_own: bool,
    now_ms: u64,
) -> Result<Repush, SyncError> {
    if staged.is_some_and(|staged| live <= staged) {
        return Ok(Repush::Dropped);
    }
    let far_future = live.ms() > now_ms.saturating_add(MAX_CLOCK_DRIFT_MS);
    if far_future && !live_is_own {
        return Ok(Repush::ForeignFuture);
    }
    let original = live.with_device(new_device);
    let stamp = match staged {
        Some(staged) if original <= *staged || far_future => bump_above(staged, new_device)?,
        _ => original,
    };
    if stamp.ms() >= HLC_MS_LOCAL_LIMIT {
        return Err(SyncError::ClockPoisoned);
    }
    Ok(Repush::Push(stamp))
}

/// [`repush`] for a live state that is still in this device's outbox (`unpushed`): if a snapshot
/// this device wrote already carries it, the staged state equals it, but devices past that
/// snapshot's `base_seq` never load it, so it is pushed again just above the staged value.
pub fn repush_unpushed(
    live: &Hlc,
    staged: Option<&Hlc>,
    new_device: Uuid,
    live_is_own: bool,
    unpushed: bool,
    now_ms: u64,
) -> Result<Repush, SyncError> {
    match staged {
        Some(staged) if unpushed && staged == live => {
            let stamp = bump_above(staged, new_device)?;
            if stamp.ms() >= HLC_MS_LOCAL_LIMIT {
                return Err(SyncError::ClockPoisoned);
            }
            Ok(Repush::Push(stamp))
        }
        _ => repush(live, staged, new_device, live_is_own, now_ms),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const OLD: Uuid = Uuid::from_u128(0x0f);
    const NEW: Uuid = Uuid::from_u128(0x01);
    const OTHER: Uuid = Uuid::from_u128(0xff);
    const NOW: u64 = 1_765_000_000_000;

    fn hlc(ms: u64, counter: u16, device: Uuid) -> Hlc {
        Hlc::new(ms, counter, device).unwrap()
    }

    #[test]
    fn a_state_the_server_lacks_keeps_its_original_ms_and_counter_with_the_new_id() {
        assert_eq!(repush(&hlc(NOW - 5, 3, OLD), None, NEW, true, NOW), Ok(Repush::Push(hlc(NOW - 5, 3, NEW))));
        assert_eq!(
            repush(&hlc(NOW - 5, 3, OLD), Some(&hlc(NOW - 9, 0, OTHER)), NEW, true, NOW),
            Ok(Repush::Push(hlc(NOW - 5, 3, NEW)))
        );
    }

    #[test]
    fn a_state_at_or_below_the_staged_one_is_dropped() {
        let staged = hlc(NOW - 5, 3, OTHER);
        assert_eq!(repush(&hlc(NOW - 6, 0, OLD), Some(&staged), NEW, true, NOW), Ok(Repush::Dropped));
        assert_eq!(repush(&staged, Some(&staged), NEW, false, NOW), Ok(Repush::Dropped));
    }

    #[test]
    fn a_state_that_won_only_on_the_device_tiebreak_goes_just_above_the_staged_one() {
        let staged = hlc(NOW - 5, 3, Uuid::from_u128(0x0a));
        assert_eq!(
            repush(&hlc(NOW - 5, 3, OLD), Some(&staged), NEW, true, NOW),
            Ok(Repush::Push(hlc(NOW - 5, 4, NEW)))
        );
    }

    #[test]
    fn far_future_states_stay_clamped_unless_this_device_wrote_them() {
        let far = hlc(NOW + MAX_CLOCK_DRIFT_MS + 1, 0, OTHER);
        let clamped = hlc(NOW, 0, Uuid::from_u128(0x0c));
        assert_eq!(repush(&far, Some(&clamped), NEW, false, NOW), Ok(Repush::ForeignFuture));
        let own_far = hlc(NOW + MAX_CLOCK_DRIFT_MS + 1, 0, OLD);
        assert_eq!(repush(&own_far, Some(&clamped), NEW, true, NOW), Ok(Repush::Push(hlc(NOW, 1, NEW))));
        let at_drift = hlc(NOW + MAX_CLOCK_DRIFT_MS, 0, OTHER);
        assert_eq!(repush(&at_drift, Some(&clamped), NEW, false, NOW), Ok(Repush::Push(at_drift.with_device(NEW))));
    }

    #[test]
    fn an_unpushed_state_equal_to_the_staged_one_goes_just_above_it() {
        let staged = hlc(NOW - 5, 3, OLD);
        assert_eq!(
            repush_unpushed(&staged, Some(&staged), NEW, true, true, NOW),
            Ok(Repush::Push(hlc(NOW - 5, 4, NEW)))
        );
        assert_eq!(repush_unpushed(&staged, Some(&staged), NEW, true, false, NOW), Ok(Repush::Dropped));
    }

    #[test]
    fn a_re_push_at_the_local_limit_is_refused() {
        let poisoned = hlc(HLC_MS_LOCAL_LIMIT, 0, OLD);
        assert_eq!(repush(&poisoned, None, NEW, true, HLC_MS_LOCAL_LIMIT), Err(SyncError::ClockPoisoned));
    }
}
