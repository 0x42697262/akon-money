//! The rollback high-water marks (`docs/sync-protocol.md` §10 `Rollback`, §14.5, §14.7): per
//! account, the highest key epoch seen, the highest `(key_epoch, W_p version)` pair, the highest
//! passphrase generation, and for the marked epoch the highest `head_seq` and snapshot
//! `base_seq`. Marks only go up. They live outside the database (next to the identity file) and
//! survive sign-out, re-join and any restore; checks use the larger of the file and the database.

use crate::error::{SyncError, TamperCheck};

/// The marks of one account. `Default` is a fresh install: no marks, so the first sign-in is
/// trusted.
#[derive(Debug, Default, Clone, Copy, PartialEq, Eq)]
pub struct Marks {
    pub key_epoch: u32,
    /// The highest `(key_epoch, W_p version)` pair whose wrap opened, compared in that order.
    pub wrap_p: (u32, u32),
    pub passphrase_generation: u32,
    /// The highest `head_seq` seen at `key_epoch`.
    pub head_seq: u64,
    /// The highest snapshot `base_seq` seen at `key_epoch`.
    pub snapshot_base_seq: u64,
}

fn rollback() -> SyncError {
    SyncError::TamperSuspected { check: TamperCheck::Rollback }
}

impl Marks {
    /// An epoch below the epoch mark is a rollback; a newer one is not (a rotation or a reset).
    pub fn check_epoch(&self, key_epoch: u32) -> Result<(), SyncError> {
        if key_epoch < self.key_epoch {
            return Err(rollback());
        }
        Ok(())
    }

    /// A `(key_epoch, W_p version)` pair below the mark pair is a rollback, checked before the
    /// wrap is used. A newer epoch starts a new comparison, so a reset's higher epoch passes even
    /// with a lower version (§14.5, G4-M1).
    pub fn check_wrap_p(&self, key_epoch: u32, version: u32) -> Result<(), SyncError> {
        self.check_epoch(key_epoch)?;
        if (key_epoch, version) < self.wrap_p {
            return Err(rollback());
        }
        Ok(())
    }

    /// A head below the head mark within the marked epoch, or any older epoch, is a rollback.
    pub fn check_head(&self, key_epoch: u32, head_seq: u64) -> Result<(), SyncError> {
        self.check_epoch(key_epoch)?;
        if key_epoch == self.key_epoch && head_seq < self.head_seq {
            return Err(rollback());
        }
        Ok(())
    }

    /// A snapshot `base_seq` below the snapshot mark within the marked epoch, or any older
    /// epoch, is a rollback (an old snapshot served again).
    pub fn check_snapshot(&self, key_epoch: u32, base_seq: u64) -> Result<(), SyncError> {
        self.check_epoch(key_epoch)?;
        if key_epoch == self.key_epoch && base_seq < self.snapshot_base_seq {
            return Err(rollback());
        }
        Ok(())
    }

    /// The check on every `GET /head` answer (§10 order): a newer epoch than the device holds is
    /// `KeyEpochChanged` (re-join, nothing else read); an older one, or a head below the mark within
    /// the marked epoch, is `Rollback`.
    pub fn check_head_answer(&self, device_epoch: u32, answer_epoch: u32, head_seq: u64) -> Result<(), SyncError> {
        if answer_epoch > device_epoch {
            return Err(SyncError::KeyEpochChanged);
        }
        if answer_epoch < device_epoch {
            return Err(rollback());
        }
        self.check_epoch(device_epoch)?;
        self.check_head(answer_epoch, head_seq)
    }

    /// Raises the epoch mark; a newer epoch starts its head and snapshot marks at zero.
    pub fn raise_epoch(&mut self, key_epoch: u32) {
        if key_epoch > self.key_epoch {
            self.key_epoch = key_epoch;
            self.head_seq = 0;
            self.snapshot_base_seq = 0;
        }
    }

    /// Raises the wrap pair and the generation after a wrap with these fields opened.
    pub fn raise_wrap_p(&mut self, key_epoch: u32, version: u32, passphrase_generation: u32) {
        self.raise_epoch(key_epoch);
        self.wrap_p = self.wrap_p.max((key_epoch, version));
        self.passphrase_generation = self.passphrase_generation.max(passphrase_generation);
    }

    /// Raises the head mark for `key_epoch` (after a committed page).
    pub fn raise_head(&mut self, key_epoch: u32, head_seq: u64) {
        self.raise_epoch(key_epoch);
        if key_epoch == self.key_epoch {
            self.head_seq = self.head_seq.max(head_seq);
        }
    }

    /// Raises the snapshot mark for `key_epoch` (after a loaded or committed snapshot).
    pub fn raise_snapshot(&mut self, key_epoch: u32, base_seq: u64) {
        self.raise_epoch(key_epoch);
        if key_epoch == self.key_epoch {
            self.snapshot_base_seq = self.snapshot_base_seq.max(base_seq);
        }
    }

    /// The larger of two sets of marks, field by field in the order the checks use (the file and
    /// the database copy).
    pub fn merged(&self, other: &Self) -> Self {
        let mut merged = *self;
        merged.raise_epoch(other.key_epoch);
        merged.raise_head(other.key_epoch, other.head_seq);
        merged.raise_snapshot(other.key_epoch, other.snapshot_base_seq);
        merged.wrap_p = merged.wrap_p.max(other.wrap_p);
        merged.passphrase_generation = merged.passphrase_generation.max(other.passphrase_generation);
        merged
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn marks() -> Marks {
        Marks { key_epoch: 3, wrap_p: (3, 4), passphrase_generation: 2, head_seq: 100, snapshot_base_seq: 60 }
    }

    #[test]
    fn a_fresh_install_has_no_marks_and_trusts_its_first_sign_in() {
        let fresh = Marks::default();
        assert_eq!(fresh.check_epoch(1), Ok(()));
        assert_eq!(fresh.check_wrap_p(1, 1), Ok(()));
        assert_eq!(fresh.check_head(1, 0), Ok(()));
        assert_eq!(fresh.check_snapshot(1, 0), Ok(()));
    }

    #[test]
    fn an_older_epoch_is_a_rollback_and_a_newer_one_is_not() {
        assert_eq!(marks().check_epoch(2), Err(rollback()));
        assert_eq!(marks().check_epoch(3), Ok(()));
        assert_eq!(marks().check_epoch(4), Ok(()));
    }

    #[test]
    fn a_lower_wrap_pair_is_a_rollback_and_a_newer_epoch_starts_a_new_comparison() {
        assert_eq!(marks().check_wrap_p(3, 3), Err(rollback()), "same epoch, older W_p version");
        assert_eq!(marks().check_wrap_p(2, 9), Err(rollback()), "older epoch, any version");
        assert_eq!(marks().check_wrap_p(3, 4), Ok(()));
        assert_eq!(marks().check_wrap_p(3, 5), Ok(()));
        assert_eq!(marks().check_wrap_p(4, 2), Ok(()), "a reset's newer epoch with a lower version (G4-M1)");
    }

    #[test]
    fn a_lower_head_or_snapshot_within_the_epoch_is_a_rollback() {
        assert_eq!(marks().check_head(3, 99), Err(rollback()));
        assert_eq!(marks().check_head(3, 100), Ok(()));
        assert_eq!(marks().check_head(2, 500), Err(rollback()));
        assert_eq!(marks().check_head(4, 0), Ok(()));
        assert_eq!(marks().check_snapshot(3, 59), Err(rollback()));
        assert_eq!(marks().check_snapshot(3, 60), Ok(()));
        assert_eq!(marks().check_snapshot(2, 900), Err(rollback()));
        assert_eq!(marks().check_snapshot(4, 0), Ok(()));
    }

    #[test]
    fn marks_only_go_up_and_a_newer_epoch_restarts_the_head_and_snapshot_marks() {
        let mut raised = marks();
        raised.raise_head(3, 90);
        raised.raise_snapshot(3, 10);
        raised.raise_epoch(2);
        raised.raise_wrap_p(3, 1, 1);
        assert_eq!(raised, marks(), "nothing lower moves a mark");
        raised.raise_head(3, 120);
        raised.raise_snapshot(3, 80);
        assert_eq!((raised.head_seq, raised.snapshot_base_seq), (120, 80));
        raised.raise_head(2, 900);
        assert_eq!(raised.head_seq, 120, "an older epoch's head never counts");
        raised.raise_epoch(4);
        assert_eq!((raised.key_epoch, raised.head_seq, raised.snapshot_base_seq), (4, 0, 0));
        raised.raise_wrap_p(4, 2, 3);
        assert_eq!((raised.wrap_p, raised.passphrase_generation), ((4, 2), 3));
        raised.raise_head(5, 7);
        assert_eq!((raised.key_epoch, raised.head_seq), (5, 7), "a head at a newer epoch raises the epoch too");
    }

    #[test]
    fn a_head_answer_checks_the_epoch_first_then_the_head_mark() {
        assert_eq!(marks().check_head_answer(3, 4, 0), Err(SyncError::KeyEpochChanged));
        assert_eq!(marks().check_head_answer(3, 2, 900), Err(rollback()));
        assert_eq!(marks().check_head_answer(3, 3, 99), Err(rollback()));
        assert_eq!(marks().check_head_answer(3, 3, 100), Ok(()));
        assert_eq!(Marks::default().check_head_answer(1, 1, 0), Ok(()));
        assert_eq!(marks().check_head_answer(2, 2, 900), Err(rollback()), "a device behind its own epoch mark");
    }

    #[test]
    fn a_head_answer_from_an_older_epoch_than_the_device_holds_is_a_rollback_even_with_lagging_marks() {
        assert_eq!(Marks::default().check_head_answer(3, 2, 0), Err(rollback()));
        let lagging = Marks { key_epoch: 3, head_seq: 100, ..Marks::default() };
        assert_eq!(lagging.check_head_answer(4, 3, 200), Err(rollback()));
        assert_eq!(lagging.check_head_answer(4, 4, 0), Ok(()));
    }

    #[test]
    fn merging_takes_the_larger_marks_field_by_field() {
        let file = marks();
        let database =
            Marks { key_epoch: 3, wrap_p: (0, 0), passphrase_generation: 0, head_seq: 140, snapshot_base_seq: 50 };
        let merged = file.merged(&database);
        assert_eq!(merged, Marks { head_seq: 140, ..marks() });
        let newer = Marks { key_epoch: 4, head_seq: 5, snapshot_base_seq: 1, ..Marks::default() };
        let merged = file.merged(&newer);
        assert_eq!((merged.key_epoch, merged.head_seq, merged.snapshot_base_seq), (4, 5, 1));
        assert_eq!((merged.wrap_p, merged.passphrase_generation), ((3, 4), 2));
        assert_eq!(newer.merged(&file), merged, "merging is symmetric");
    }
}
