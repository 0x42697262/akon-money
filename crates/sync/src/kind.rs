//! The synced entity kinds of v1 (`docs/sync-protocol.md` §1).

/// One synced entity kind.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub enum EntityKind {
    Expense,
    Tag,
    Setting,
    Rate,
}

impl EntityKind {
    pub const ALL: [EntityKind; 4] = [EntityKind::Expense, EntityKind::Tag, EntityKind::Setting, EntityKind::Rate];

    /// The `kind` text of a payload and of `sync_entity.kind`.
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Expense => "expense",
            Self::Tag => "tag",
            Self::Setting => "setting",
            Self::Rate => "rate",
        }
    }

    pub fn parse(text: &str) -> Option<Self> {
        Self::ALL.into_iter().find(|kind| kind.as_str() == text)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_kind_round_trips_through_its_text() {
        for kind in EntityKind::ALL {
            assert_eq!(EntityKind::parse(kind.as_str()), Some(kind));
        }
        assert_eq!(EntityKind::parse("Expense"), None);
        assert_eq!(EntityKind::parse("budget"), None);
    }
}
