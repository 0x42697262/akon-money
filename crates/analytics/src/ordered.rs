use std::collections::hash_map::Entry;
use std::collections::HashMap;
use std::hash::Hash;

pub struct OrderedMap<K, V> {
    order: Vec<K>,
    values: HashMap<K, V>,
}

impl<K: Eq + Hash + Clone, V> OrderedMap<K, V> {
    pub fn new() -> Self {
        Self { order: Vec::new(), values: HashMap::new() }
    }

    pub fn entry_or_insert_with(&mut self, key: K, make: impl FnOnce() -> V) -> &mut V {
        match self.values.entry(key) {
            Entry::Occupied(entry) => entry.into_mut(),
            Entry::Vacant(entry) => {
                self.order.push(entry.key().clone());
                entry.insert(make())
            }
        }
    }

    pub fn len(&self) -> usize {
        self.order.len()
    }

    pub fn is_empty(&self) -> bool {
        self.order.is_empty()
    }

    pub fn into_entries(self) -> Vec<(K, V)> {
        let Self { order, mut values } = self;
        order.into_iter().filter_map(|key| values.remove(&key).map(|value| (key, value))).collect()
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
