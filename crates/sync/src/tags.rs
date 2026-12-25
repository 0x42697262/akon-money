//! The cross-entity tag rules of `docs/sync-protocol.md` §7.4, as pure functions of the live tag
//! register: the same name means the same tag (aliases), and tag numbers are unique (renumbers).

use std::collections::{BTreeMap, BTreeSet};

use uuid::Uuid;

/// One live tag of the register.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TagEntry {
    pub id: Uuid,
    pub number: i64,
    pub name: String,
    pub created_at: String,
}

impl TagEntry {
    /// The order key `(created_at, id)`, both compared byte by byte.
    pub fn order_key(&self) -> (String, String) {
        (self.created_at.clone(), self.id.hyphenated().to_string())
    }
}

/// How the live tags materialize.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct TagResolution {
    /// Every live tag mapped to its canonical tag (a canonical tag maps to itself).
    pub canonical: BTreeMap<Uuid, Uuid>,
    /// The materialized number of every canonical tag that is materialized.
    pub numbers: BTreeMap<Uuid, i64>,
    /// Canonical tags that lost a number collision, with the provisional number each gets, in
    /// order-key order: the renumber ops a device writes after pulling to the head.
    pub renumbers: Vec<(Uuid, i64)>,
}

impl TagResolution {
    /// The live aliases of `canonical`, in order-key order of the input.
    pub fn aliases_of(&self, canonical: Uuid) -> Vec<Uuid> {
        self.canonical
            .iter()
            .filter(|(alias, target)| **target == canonical && **alias != canonical)
            .map(|(alias, _)| *alias)
            .collect()
    }

    pub fn is_canonical(&self, id: Uuid) -> bool {
        self.canonical.get(&id) == Some(&id)
    }
}

/// Resolves the live tags: among tags with the same name the smallest order key is canonical;
/// among canonical tags with the same number the smallest order key keeps it, and every other one
/// gets one more than the largest number of any live tag, in order-key order.
pub fn resolve(live: &[TagEntry]) -> TagResolution {
    let mut ordered: Vec<&TagEntry> = live.iter().collect();
    ordered.sort_by_key(|tag| tag.order_key());
    let mut resolution = TagResolution::default();
    let mut canonical_by_name: BTreeMap<&str, Uuid> = BTreeMap::new();
    let mut canonicals = Vec::new();
    for tag in &ordered {
        let canonical = *canonical_by_name.entry(tag.name.as_str()).or_insert(tag.id);
        resolution.canonical.insert(tag.id, canonical);
        if canonical == tag.id {
            canonicals.push(*tag);
        }
    }
    let mut largest = live.iter().map(|tag| tag.number).max().unwrap_or_default();
    let mut taken = BTreeSet::new();
    let mut losers = Vec::new();
    for tag in canonicals {
        if taken.insert(tag.number) {
            resolution.numbers.insert(tag.id, tag.number);
        } else {
            losers.push(tag.id);
        }
    }
    for loser in losers {
        let Some(next) = largest.checked_add(1) else {
            continue;
        };
        largest = next;
        resolution.numbers.insert(loser, next);
        resolution.renumbers.push((loser, next));
    }
    resolution
}

#[cfg(test)]
mod tests {
    use super::*;

    fn tag(id: u128, number: i64, name: &str, created_at: &str) -> TagEntry {
        TagEntry { id: Uuid::from_u128(id), number, name: name.into(), created_at: created_at.into() }
    }

    const EARLY: &str = "2026-01-01T00:00:00+00:00";
    const LATE: &str = "2026-02-01T00:00:00+00:00";

    #[test]
    fn distinct_tags_keep_their_numbers() {
        let resolution = resolve(&[tag(1, 0, "Food", EARLY), tag(2, 4, "Cats", EARLY)]);
        assert_eq!(resolution.numbers, BTreeMap::from([(Uuid::from_u128(1), 0), (Uuid::from_u128(2), 4)]));
        assert!(resolution.renumbers.is_empty());
        assert!(resolution.is_canonical(Uuid::from_u128(1)));
    }

    #[test]
    fn the_same_name_makes_the_later_tag_an_alias() {
        let resolution = resolve(&[tag(2, 50, "Coffee", LATE), tag(1, 40, "Coffee", EARLY)]);
        assert_eq!(resolution.canonical.get(&Uuid::from_u128(2)), Some(&Uuid::from_u128(1)));
        assert_eq!(resolution.numbers, BTreeMap::from([(Uuid::from_u128(1), 40)]));
        assert_eq!(resolution.aliases_of(Uuid::from_u128(1)), vec![Uuid::from_u128(2)]);
    }

    #[test]
    fn created_at_orders_before_the_uuid_even_when_the_uuids_disagree() {
        let resolution = resolve(&[tag(1, 50, "Coffee", LATE), tag(9, 40, "Coffee", EARLY)]);
        assert_eq!(resolution.canonical.get(&Uuid::from_u128(1)), Some(&Uuid::from_u128(9)));
        let collision = resolve(&[tag(1, 5, "Food", LATE), tag(9, 5, "Fuel", EARLY)]);
        assert_eq!(collision.renumbers, vec![(Uuid::from_u128(1), 6)]);
    }

    #[test]
    fn equal_created_at_falls_back_to_the_uuid_text() {
        let resolution = resolve(&[tag(9, 1, "Coffee", EARLY), tag(3, 2, "Coffee", EARLY)]);
        assert_eq!(resolution.canonical.get(&Uuid::from_u128(9)), Some(&Uuid::from_u128(3)));
    }

    #[test]
    fn names_compare_byte_for_byte() {
        let resolution = resolve(&[tag(1, 1, "Coffee", EARLY), tag(2, 2, "coffee", LATE)]);
        assert_eq!(resolution.numbers.len(), 2);
    }

    #[test]
    fn a_number_collision_moves_the_later_tags_above_the_largest_number_in_order() {
        let resolution = resolve(&[
            tag(1, 5, "Food", EARLY),
            tag(2, 5, "Fuel", LATE),
            tag(3, 5, "Fun", "2026-03-01T00:00:00+00:00"),
            tag(4, 9, "Gym", EARLY),
            tag(5, 12, "Gym", LATE),
        ]);
        assert_eq!(resolution.renumbers, vec![(Uuid::from_u128(2), 13), (Uuid::from_u128(3), 14)]);
        assert_eq!(resolution.numbers.get(&Uuid::from_u128(2)), Some(&13));
        assert_eq!(resolution.numbers.get(&Uuid::from_u128(1)), Some(&5));
        assert_eq!(resolution.numbers.get(&Uuid::from_u128(4)), Some(&9));
    }

    #[test]
    fn an_alias_does_not_collide_on_its_number() {
        let resolution = resolve(&[tag(1, 5, "Food", EARLY), tag(2, 7, "Food", LATE), tag(3, 7, "Fuel", EARLY)]);
        assert!(resolution.renumbers.is_empty());
        assert_eq!(resolution.numbers.get(&Uuid::from_u128(3)), Some(&7));
    }

    #[test]
    fn once_the_renumber_op_lands_the_numbers_stop_changing() {
        let before = resolve(&[tag(1, 5, "Food", EARLY), tag(2, 5, "Fuel", LATE)]);
        assert_eq!(before.renumbers, vec![(Uuid::from_u128(2), 6)]);
        let after = resolve(&[tag(1, 5, "Food", EARLY), tag(2, 6, "Fuel", LATE)]);
        assert!(after.renumbers.is_empty());
        assert_eq!(after.numbers, before.numbers);
    }

    #[test]
    fn when_the_canonical_tag_goes_the_next_alias_takes_over() {
        let resolution = resolve(&[tag(2, 50, "Coffee", LATE), tag(3, 60, "Coffee", "2026-03-01T00:00:00+00:00")]);
        assert!(resolution.is_canonical(Uuid::from_u128(2)));
        assert_eq!(resolution.numbers, BTreeMap::from([(Uuid::from_u128(2), 50)]));
    }

    #[test]
    fn a_provisional_number_that_would_overflow_is_left_unmaterialized() {
        let resolution = resolve(&[tag(1, i64::MAX, "Food", EARLY), tag(2, i64::MAX, "Fuel", LATE)]);
        assert_eq!(resolution.numbers, BTreeMap::from([(Uuid::from_u128(1), i64::MAX)]));
        assert!(resolution.renumbers.is_empty());
    }
}
