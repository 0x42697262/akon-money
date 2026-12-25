//! The hybrid logical clock (`docs/sync-protocol.md` §3). The wall clock is always passed in as
//! Unix milliseconds; nothing here reads the system clock.

use uuid::Uuid;

use crate::constants::{
    HEX_RADIX, HLC_COUNTER_HEX_DIGITS, HLC_COUNTER_MAX, HLC_DEVICE_HEX_DIGITS, HLC_MS_FIELD_END, HLC_MS_HEX_DIGITS,
    HLC_MS_LOCAL_LIMIT, HLC_SEPARATOR, HLC_TEXT_LENGTH, MAX_CLOCK_DRIFT_MS,
};
use crate::error::SyncError;

/// One HLC value `(ms, counter, device_id)`. The derived order is the tuple order, which is also
/// the byte order of [`Hlc::text`].
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct Hlc {
    ms: u64,
    counter: u16,
    device: [u8; 16],
}

/// The result of stamping a local event: the device's new stored value and the op's HLC.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Stamp {
    pub last: Hlc,
    pub op: Hlc,
}

impl Hlc {
    /// `None` when `ms` does not fit the 48-bit field.
    pub fn new(ms: u64, counter: u16, device: Uuid) -> Option<Self> {
        (ms < HLC_MS_FIELD_END).then_some(Self { ms, counter, device: *device.as_bytes() })
    }

    /// The starting value of a device that has stamped nothing yet.
    pub fn zero(device: Uuid) -> Self {
        Self { ms: 0, counter: 0, device: *device.as_bytes() }
    }

    pub fn ms(&self) -> u64 {
        self.ms
    }

    pub fn counter(&self) -> u16 {
        self.counter
    }

    pub fn device(&self) -> Uuid {
        Uuid::from_bytes(self.device)
    }

    /// The same `(ms, counter)` authored by `device`.
    pub fn with_device(self, device: Uuid) -> Self {
        Self { device: *device.as_bytes(), ..self }
    }

    /// The 50-character text form `{ms:012x}-{counter:04x}-{device as 32 hex}`.
    pub fn text(&self) -> String {
        format!(
            "{:0ms$x}{HLC_SEPARATOR}{:0counter$x}{HLC_SEPARATOR}{}",
            self.ms,
            self.counter,
            self.device().simple(),
            ms = HLC_MS_HEX_DIGITS,
            counter = HLC_COUNTER_HEX_DIGITS,
        )
    }

    /// Parses the exact text form (lowercase hex, fixed widths); anything else is `None`.
    pub fn parse(text: &str) -> Option<Self> {
        if text.len() != HLC_TEXT_LENGTH {
            return None;
        }
        let mut parts = text.split(HLC_SEPARATOR);
        let ms = lower_hex(parts.next()?, HLC_MS_HEX_DIGITS)?;
        let counter = lower_hex(parts.next()?, HLC_COUNTER_HEX_DIGITS)?;
        let device = parts.next().filter(|part| is_lower_hex(part, HLC_DEVICE_HEX_DIGITS))?;
        if parts.next().is_some() {
            return None;
        }
        let device = Uuid::try_parse(device).ok()?;
        Self::new(u64::from_str_radix(ms, HEX_RADIX).ok()?, u16::from_str_radix(counter, HEX_RADIX).ok()?, device)
    }
}

/// `(m, c)`, or `(m + 1, 0)` when `c` passes [`HLC_COUNTER_MAX`]; `None` past the 48-bit field.
pub fn tick(ms: u64, counter: u32) -> Option<(u64, u16)> {
    let (ms, counter) = match u16::try_from(counter) {
        Ok(counter) if u32::from(counter) <= HLC_COUNTER_MAX => (ms, counter),
        _ => (ms.checked_add(1)?, 0),
    };
    (ms < HLC_MS_FIELD_END).then_some((ms, counter))
}

fn next_counter(counter: u16) -> u32 {
    u32::from(counter).saturating_add(1)
}

fn ticked(ms: u64, counter: u32, device: Uuid) -> Option<Hlc> {
    let (ms, counter) = tick(ms, counter)?;
    Hlc::new(ms, counter, device)
}

fn lower_hex(part: &str, digits: usize) -> Option<&str> {
    is_lower_hex(part, digits).then_some(part)
}

fn is_lower_hex(part: &str, digits: usize) -> bool {
    part.len() == digits && part.bytes().all(|byte| byte.is_ascii_digit() || (b'a'..=b'f').contains(&byte))
}

/// The device step of §3 rule 1, for this device (`last`'s device part).
pub fn device_step(last: &Hlc, now_ms: u64) -> Result<Hlc, SyncError> {
    let next = if now_ms > last.ms {
        ticked(now_ms, 0, last.device())
    } else {
        ticked(last.ms, next_counter(last.counter), last.device())
    };
    next.filter(|stamp| stamp.ms < HLC_MS_LOCAL_LIMIT).ok_or(SyncError::DeviceClockWrong)
}

/// The smallest value above `winner` authored by `device`: `tick(winner.ms, winner.counter + 1)`.
pub fn bump_above(winner: &Hlc, device: Uuid) -> Result<Hlc, SyncError> {
    ticked(winner.ms, next_counter(winner.counter), device)
        .filter(|stamp| stamp.ms < HLC_MS_LOCAL_LIMIT)
        .ok_or(SyncError::ClockPoisoned)
}

/// Stamps a local event for an entity whose current register winner is `winner` (§3 rule 1): the
/// device step, then the per-entity bump when the winner is at or above it. The bump never moves
/// the device clock.
pub fn stamp_local(last: &Hlc, now_ms: u64, winner: Option<&Hlc>) -> Result<Stamp, SyncError> {
    let step = device_step(last, now_ms)?;
    let op = match winner {
        Some(winner) if *winner >= step => bump_above(winner, last.device())?,
        _ => step,
    };
    Ok(Stamp { last: step, op })
}

/// The device's new stored value after receiving `remote` (§3 rule 2). Never fails: a remote
/// value beyond the drift is ignored, and a value that would reach `HLC_MS_LOCAL_LIMIT` keeps
/// `last`, so a wrong clock never locks out local writes once it is fixed.
pub fn receive(last: &Hlc, remote: &Hlc, now_ms: u64) -> Hlc {
    if remote.ms > now_ms.saturating_add(MAX_CLOCK_DRIFT_MS) {
        return device_step(last, now_ms).unwrap_or(*last);
    }
    let ms = last.ms.max(remote.ms).max(now_ms);
    let counter = if ms == last.ms && ms == remote.ms {
        next_counter(last.counter.max(remote.counter))
    } else if ms == last.ms {
        next_counter(last.counter)
    } else if ms == remote.ms {
        next_counter(remote.counter)
    } else {
        0
    };
    ticked(ms, counter, last.device()).filter(|next| next.ms < HLC_MS_LOCAL_LIMIT).unwrap_or(*last)
}

#[cfg(test)]
mod tests {
    use proptest::prelude::*;

    use super::*;
    use crate::constants::HLC_MS_REJECT_AT;

    const DEVICE_A: Uuid = Uuid::from_u128(0x6b1f0c9e_2d4a_4f7e_8a1b_2c3d4e5f6071);
    const DEVICE_B: Uuid = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0000_0001);
    const NOW: u64 = 1_765_000_000_000;

    fn hlc(ms: u64, counter: u16, device: Uuid) -> Hlc {
        Hlc::new(ms, counter, device).unwrap()
    }

    #[test]
    fn the_text_form_is_fixed_width_lowercase_hex_and_round_trips() {
        let value = hlc(0x0193_f1e2_a3b4, 0, DEVICE_A);
        assert_eq!(value.text(), "0193f1e2a3b4-0000-6b1f0c9e2d4a4f7e8a1b2c3d4e5f6071");
        assert_eq!(value.text().len(), HLC_TEXT_LENGTH);
        assert_eq!(Hlc::parse(&value.text()), Some(value));
    }

    #[test]
    fn parse_refuses_every_other_spelling() {
        for text in [
            "0193F1E2A3B4-0000-6b1f0c9e2d4a4f7e8a1b2c3d4e5f6071",
            "0193f1e2a3b4-0000-6B1F0C9E2D4A4F7E8A1B2C3D4E5F6071",
            "193f1e2a3b4-0000-6b1f0c9e2d4a4f7e8a1b2c3d4e5f6071",
            "0193f1e2a3b4-000-06b1f0c9e2d4a4f7e8a1b2c3d4e5f6071",
            "0193f1e2a3b4-0000-6b1f0c9e-2d4a-4f7e-8a1b-2c3d4e5f6071",
            "0193f1e2a3b4_0000_6b1f0c9e2d4a4f7e8a1b2c3d4e5f6071",
            "+193f1e2a3b4-0000-6b1f0c9e2d4a4f7e8a1b2c3d4e5f6071",
            "0193f1e2a3b4-+000-6b1f0c9e2d4a4f7e8a1b2c3d4e5f6071",
            "",
        ] {
            assert_eq!(Hlc::parse(text), None, "{text}");
        }
    }

    #[test]
    fn new_refuses_a_millisecond_beyond_the_48_bit_field() {
        assert!(Hlc::new(HLC_MS_FIELD_END - 1, 0, DEVICE_A).is_some());
        assert!(Hlc::new(HLC_MS_FIELD_END, 0, DEVICE_A).is_none());
    }

    fn any_hlc() -> impl Strategy<Value = Hlc> {
        let ms = prop_oneof![Just(0u64), Just(HLC_MS_REJECT_AT - 1), 0..HLC_MS_REJECT_AT];
        let counter = prop_oneof![Just(0u16), Just(u16::MAX), any::<u16>()];
        let device = prop_oneof![Just(DEVICE_A), Just(DEVICE_B), any::<u128>().prop_map(Uuid::from_u128)];
        (ms, counter, device).prop_map(|(ms, counter, device)| hlc(ms, counter, device))
    }

    proptest! {
        #[test]
        fn text_order_equals_tuple_order(left in any_hlc(), right in any_hlc()) {
            let tuple = (left.ms(), left.counter(), left.device().as_bytes().to_vec())
                .cmp(&(right.ms(), right.counter(), right.device().as_bytes().to_vec()));
            prop_assert_eq!(left.text().cmp(&right.text()), tuple);
            prop_assert_eq!(left.cmp(&right), tuple);
            prop_assert_eq!(Hlc::parse(&left.text()), Some(left));
        }

        #[test]
        fn the_device_step_never_goes_back(start in any_hlc(), clocks in proptest::collection::vec(0..HLC_MS_LOCAL_LIMIT, 1..20)) {
            let mut last = start.with_device(DEVICE_A);
            for now in clocks {
                if let Ok(next) = device_step(&last, now) {
                    prop_assert!(next > last);
                    last = next;
                }
            }
        }
    }

    #[test]
    fn tick_rolls_the_counter_into_the_next_millisecond() {
        assert_eq!(tick(10, 5), Some((10, 5)));
        assert_eq!(tick(10, HLC_COUNTER_MAX), Some((10, 0xFFFF)));
        assert_eq!(tick(10, HLC_COUNTER_MAX + 1), Some((11, 0)));
        assert_eq!(tick(HLC_MS_FIELD_END - 1, HLC_COUNTER_MAX + 1), None);
    }

    #[test]
    fn the_device_step_follows_the_wall_clock_or_counts_up() {
        let last = hlc(NOW, 7, DEVICE_A);
        assert_eq!(device_step(&last, NOW + 1), Ok(hlc(NOW + 1, 0, DEVICE_A)));
        assert_eq!(device_step(&last, NOW), Ok(hlc(NOW, 8, DEVICE_A)));
        assert_eq!(device_step(&last, NOW - 60_000), Ok(hlc(NOW, 8, DEVICE_A)));
        assert_eq!(device_step(&hlc(NOW, u16::MAX, DEVICE_A), NOW), Ok(hlc(NOW + 1, 0, DEVICE_A)));
    }

    #[test]
    fn receive_within_the_drift_follows_the_formula() {
        let last = hlc(NOW, 3, DEVICE_A);
        assert_eq!(receive(&last, &hlc(NOW, 9, DEVICE_B), NOW - 5), hlc(NOW, 10, DEVICE_A));
        assert_eq!(receive(&last, &hlc(NOW - 10, 9, DEVICE_B), NOW - 5), hlc(NOW, 4, DEVICE_A));
        assert_eq!(receive(&last, &hlc(NOW + 100, 9, DEVICE_B), NOW), hlc(NOW + 100, 10, DEVICE_A));
        assert_eq!(receive(&last, &hlc(NOW - 10, 9, DEVICE_B), NOW + 50), hlc(NOW + 50, 0, DEVICE_A));
        let drift_edge = hlc(NOW + MAX_CLOCK_DRIFT_MS, 0, DEVICE_B);
        assert_eq!(receive(&last, &drift_edge, NOW), hlc(NOW + MAX_CLOCK_DRIFT_MS, 1, DEVICE_A));
    }

    #[test]
    fn receive_beyond_the_drift_moves_only_by_a_device_step() {
        let last = hlc(NOW, 3, DEVICE_A);
        let far = hlc(NOW + MAX_CLOCK_DRIFT_MS + 1, 0, DEVICE_B);
        assert_eq!(receive(&last, &far, NOW), hlc(NOW, 4, DEVICE_A));
        let farther = hlc(NOW + 2 * MAX_CLOCK_DRIFT_MS, 0, DEVICE_B);
        assert_eq!(receive(&last, &farther, NOW + 1), hlc(NOW + 1, 0, DEVICE_A));
    }

    #[test]
    fn a_local_edit_after_a_far_ahead_op_still_wins_and_the_bump_never_moves_the_clock() {
        let last = hlc(NOW, 0, DEVICE_A);
        let winner = hlc(NOW + 10 * MAX_CLOCK_DRIFT_MS, 4, DEVICE_B);
        let last = receive(&last, &winner, NOW);
        let stamp = stamp_local(&last, NOW + 1, Some(&winner)).unwrap();
        assert!(stamp.op > winner);
        assert_eq!(stamp.op, hlc(winner.ms(), 5, DEVICE_A));
        assert_eq!(stamp.last, hlc(NOW + 1, 0, DEVICE_A));
    }

    #[test]
    fn a_local_edit_below_the_winner_uses_the_device_step() {
        let last = hlc(NOW, 0, DEVICE_A);
        let winner = hlc(NOW - 1, 9, DEVICE_B);
        let stamp = stamp_local(&last, NOW + 1, Some(&winner)).unwrap();
        assert_eq!(stamp.op, hlc(NOW + 1, 0, DEVICE_A));
        assert_eq!(stamp.last, stamp.op);
        let equal = stamp_local(&last, NOW + 1, Some(&hlc(NOW + 1, 0, DEVICE_A))).unwrap();
        assert_eq!(equal.op, hlc(NOW + 1, 1, DEVICE_A));
    }

    #[test]
    fn a_bump_that_would_reach_the_local_limit_is_refused() {
        let last = hlc(NOW, 0, DEVICE_A);
        let ceiling = hlc(HLC_MS_REJECT_AT - 1, u16::MAX, DEVICE_B);
        assert_eq!(stamp_local(&last, NOW, Some(&ceiling)), Err(SyncError::ClockPoisoned));
        let edge = hlc(HLC_MS_LOCAL_LIMIT - 1, u16::MAX, DEVICE_B);
        assert_eq!(stamp_local(&last, NOW, Some(&edge)), Err(SyncError::ClockPoisoned));
        let below = hlc(HLC_MS_LOCAL_LIMIT - 1, u16::MAX - 1, DEVICE_B);
        assert_eq!(stamp_local(&last, NOW, Some(&below)).unwrap().op, hlc(HLC_MS_LOCAL_LIMIT - 1, u16::MAX, DEVICE_A));
    }

    #[test]
    fn a_device_clock_at_the_local_limit_is_refused() {
        let last = hlc(NOW, 0, DEVICE_A);
        assert_eq!(device_step(&last, HLC_MS_LOCAL_LIMIT), Err(SyncError::DeviceClockWrong));
        assert_eq!(stamp_local(&last, HLC_MS_LOCAL_LIMIT, None), Err(SyncError::DeviceClockWrong));
        assert_eq!(device_step(&last, HLC_MS_LOCAL_LIMIT - 1), Ok(hlc(HLC_MS_LOCAL_LIMIT - 1, 0, DEVICE_A)));
        let stuck = hlc(HLC_MS_LOCAL_LIMIT - 1, u16::MAX, DEVICE_A);
        assert_eq!(device_step(&stuck, NOW), Err(SyncError::DeviceClockWrong));
    }

    #[test]
    fn receive_under_a_wrong_clock_never_moves_the_clock_to_the_local_limit() {
        let last = hlc(NOW, 0, DEVICE_A);
        let wrong_now = HLC_MS_LOCAL_LIMIT + 1_000;
        let remote = hlc(HLC_MS_LOCAL_LIMIT + 500, 0, DEVICE_B);
        assert_eq!(receive(&last, &remote, wrong_now), last);
        assert_eq!(device_step(&receive(&last, &remote, wrong_now), NOW + 1), Ok(hlc(NOW + 1, 0, DEVICE_A)));
    }

    #[test]
    fn receive_never_moves_the_clock_past_the_reject_ceiling() {
        let last = hlc(NOW, 0, DEVICE_A);
        let remote = hlc(NOW, 0, DEVICE_B);
        assert_eq!(receive(&last, &remote, u64::MAX), last);
    }
}
