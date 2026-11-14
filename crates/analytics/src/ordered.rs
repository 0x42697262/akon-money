use std::collections::HashMap;
use std::hash::Hash;

pub struct OrderedMap<K, V> {
    entries: Vec<(K, V)>,
    slots: HashMap<K, usize>,
}

impl<K: Eq + Hash + Clone, V> OrderedMap<K, V> {
    pub fn new() -> Self {
        Self { entries: Vec::new(), slots: HashMap::new() }
    }

    pub fn entry_or_insert_with(&mut self, key: K, make: impl FnOnce() -> V) -> &mut V {
        let slot = match self.slots.get(&key) {
            Some(slot) => *slot,
            None => {
                self.slots.insert(key.clone(), self.entries.len());
                self.entries.push((key, make()));
                self.entries.len() - 1
            }
        };
        &mut self.entries[slot].1
    }

    pub fn len(&self) -> usize {
        self.entries.len()
    }

    pub fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }

    pub fn into_entries(self) -> Vec<(K, V)> {
        self.entries
    }

    pub fn entries(&self) -> &[(K, V)] {
        &self.entries
    }
}

impl<K: Eq + Hash + Clone, V> Default for OrderedMap<K, V> {
    fn default() -> Self {
        Self::new()
    }
}

#[cfg(test)]
mod tests {
    use crate::ordered::OrderedMap;

    #[test]
    fn keeps_first_insertion_order_and_accumulates() {
        let mut totals: OrderedMap<&str, i32> = OrderedMap::new();
        *totals.entry_or_insert_with("b", || 0) += 1;
        *totals.entry_or_insert_with("a", || 0) += 2;
        *totals.entry_or_insert_with("b", || 0) += 3;
        assert_eq!(totals.into_entries(), [("b", 4), ("a", 2)]);
    }
}
