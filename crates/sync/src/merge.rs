//! Last writer wins per entity (`docs/sync-protocol.md` §7.2), plus an in-memory register used as
//! the reference model in tests.

use std::collections::BTreeMap;

use uuid::Uuid;

use crate::hlc::Hlc;
use crate::kind::EntityKind;
use crate::payload::Payload;

/// What applying a valid op does to the register.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Decision {
    Insert,
    Replace,
    Keep,
}

/// §7.2: insert when the entity is new, replace when the op's HLC is higher, else keep.
pub fn decide(incoming: &Hlc, current: Option<&Hlc>) -> Decision {
    match current {
        None => Decision::Insert,
        Some(current) if incoming > current => Decision::Replace,
        Some(_) => Decision::Keep,
    }
}

/// One register: `(kind, id) → payload`, tombstones included.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Register {
    rows: BTreeMap<(EntityKind, Uuid), Payload>,
}

impl Register {
    /// Applies a valid op by §7.2 and returns what it did.
    pub fn apply(&mut self, payload: Payload) -> Decision {
        let key = (payload.kind, payload.id);
        let decision = decide(&payload.hlc, self.rows.get(&key).map(|row| &row.hlc));
        if decision != Decision::Keep {
            self.rows.insert(key, payload);
        }
        decision
    }

    pub fn get(&self, kind: EntityKind, id: Uuid) -> Option<&Payload> {
        self.rows.get(&(kind, id))
    }

    pub fn rows(&self) -> impl Iterator<Item = &Payload> {
        self.rows.values()
    }

    pub fn len(&self) -> usize {
        self.rows.len()
    }

    pub fn is_empty(&self) -> bool {
        self.rows.is_empty()
    }
}

#[cfg(test)]
mod tests {
    use proptest::prelude::*;
    use serde_json::{Map, Value};

    use super::*;

    const DEVICES: [Uuid; 3] = [Uuid::from_u128(1), Uuid::from_u128(2), Uuid::from_u128(3)];
    const IDS: [Uuid; 3] = [Uuid::from_u128(10), Uuid::from_u128(11), Uuid::from_u128(12)];

    fn hlc(ms: u64, counter: u16, device: Uuid) -> Hlc {
        Hlc::new(ms, counter, device).unwrap()
    }

    fn upsert(id: Uuid, hlc: Hlc, note: &str) -> Payload {
        let mut state = Map::new();
        state.insert("notes".into(), Value::from(note));
        Payload::upsert(EntityKind::Expense, id, hlc, state)
    }

    #[test]
    fn a_higher_hlc_replaces_and_a_lower_or_equal_one_changes_nothing() {
        let low = hlc(10, 0, DEVICES[0]);
        let high = hlc(10, 0, DEVICES[1]);
        assert_eq!(decide(&low, None), Decision::Insert);
        assert_eq!(decide(&high, Some(&low)), Decision::Replace);
        assert_eq!(decide(&low, Some(&high)), Decision::Keep);
        assert_eq!(decide(&low, Some(&low)), Decision::Keep);
    }

    #[test]
    fn a_tombstone_is_an_ordinary_state_and_a_later_upsert_brings_it_back() {
        let mut register = Register::default();
        register.apply(upsert(IDS[0], hlc(1, 0, DEVICES[0]), "a"));
        register.apply(Payload::tombstone(EntityKind::Expense, IDS[0], hlc(2, 0, DEVICES[1])));
        assert!(register.get(EntityKind::Expense, IDS[0]).unwrap().is_tombstone());
        assert_eq!(register.apply(upsert(IDS[0], hlc(1, 5, DEVICES[2]), "old")), Decision::Keep);
        assert_eq!(register.apply(upsert(IDS[0], hlc(3, 0, DEVICES[2]), "back")), Decision::Replace);
        assert_eq!(register.get(EntityKind::Expense, IDS[0]).unwrap().text("notes"), Some("back"));
    }

    fn any_op() -> impl Strategy<Value = Payload> {
        (0..3usize, 0..4u64, 0..3u16, 0..3usize).prop_map(|(id, ms, counter, device)| {
            let stamp = hlc(ms, counter, DEVICES[device]);
            if (ms + u64::from(counter) + device as u64).is_multiple_of(3) {
                Payload::tombstone(EntityKind::Expense, IDS[id], stamp)
            } else {
                upsert(IDS[id], stamp, &format!("{ms}-{counter}-{device}"))
            }
        })
    }

    proptest! {
        #[test]
        fn any_order_with_duplicates_gives_the_same_register(
            ops in proptest::collection::vec(any_op(), 0..24),
            order in Just(()).prop_perturb(|_, mut rng| rng.random::<u64>()),
        ) {
            let mut forward = Register::default();
            for op in &ops {
                forward.apply(op.clone());
            }
            let mut shuffled: Vec<Payload> = ops.iter().chain(ops.iter()).cloned().collect();
            let mut seed = order;
            for index in (1..shuffled.len()).rev() {
                seed = seed.wrapping_mul(6_364_136_223_846_793_005).wrapping_add(1);
                shuffled.swap(index, (seed >> 33) as usize % (index + 1));
            }
            let mut replayed = Register::default();
            for op in shuffled {
                replayed.apply(op);
            }
            prop_assert_eq!(&forward, &replayed);
            let distinct: std::collections::BTreeSet<Uuid> = ops.iter().map(|op| op.id).collect();
            prop_assert_eq!(forward.len(), distinct.len());
            for row in forward.rows() {
                let best = ops.iter().filter(|op| op.id == row.id).map(|op| op.hlc).max();
                prop_assert_eq!(Some(row.hlc), best);
            }
        }
    }
}
