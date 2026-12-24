//! Default tags a report picks by name on its first run, before the owner saves tag ids.

use crate::input::TagRef;

/// The tags Impulse counts as impulse-prone until the owner chooses their own.
pub const IMPULSE_PRONE_TAG_NAMES: [&str; 7] = ["Coffee", "Snacks", "Eating Out", "Fun", "Gadgets", "Clothes", "Gifts"];

fn same_name(left: &str, right: &str) -> bool {
    left.trim().to_lowercase() == right.trim().to_lowercase()
}

/// The ids of the spending tags whose name is one of `names`, compared trimmed and ignoring case;
/// sorted and distinct. Transfer tags never match.
pub fn tag_ids_named(tags: &[TagRef], names: &[&str]) -> Vec<i64> {
    let mut ids: Vec<i64> = tags
        .iter()
        .filter(|tag| !tag.is_transfer && names.iter().any(|name| same_name(&tag.name, name)))
        .map(|tag| tag.id)
        .collect();
    ids.sort_unstable();
    ids.dedup();
    ids
}

#[cfg(test)]
mod tests {
    use crate::input::TagRef;
    use crate::tag_defaults::{tag_ids_named, IMPULSE_PRONE_TAG_NAMES};

    fn tag(id: i64, name: &str, is_transfer: bool) -> TagRef {
        TagRef { id, name: name.into(), color: "#000000".into(), category: "Test".into(), is_transfer }
    }

    #[test]
    fn names_match_trimmed_and_ignoring_case_sorted_and_distinct() {
        let tags = vec![
            tag(9, "  eating out ", false),
            tag(4, "COFFEE", false),
            tag(2, "Coffee Beans", false),
            tag(7, "Rent", false),
            tag(4, "Coffee", false),
            tag(1, "Gifts", false),
        ];
        assert_eq!(tag_ids_named(&tags, &IMPULSE_PRONE_TAG_NAMES), [1, 4, 9]);
    }

    #[test]
    fn transfer_tags_never_match_and_no_names_match_nothing() {
        let tags = vec![tag(3, "Fun", true), tag(5, "Snacks", false)];
        assert_eq!(tag_ids_named(&tags, &IMPULSE_PRONE_TAG_NAMES), [5]);
        assert!(tag_ids_named(&tags, &[]).is_empty());
        assert!(tag_ids_named(&[], &IMPULSE_PRONE_TAG_NAMES).is_empty());
    }
}
