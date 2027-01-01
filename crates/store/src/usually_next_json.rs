//! The value of `akon-money:usually-next-dismissals:v1` (decision 57): which "Usually next"
//! predictions were dismissed, one record per predicted member (its note words, or its tag set for
//! a generic note), whatever expense predicted it. A compact JSON list, the latest first:
//! `[{"member":"<16 hex>","date":"YYYY-MM-DD","streak":1}]`. `date` is the last day the member
//! was dismissed (it is hidden that day), `streak` its dismissals in a row (one per day, at most
//! [`STOP_AFTER`]: then it is never predicted again). The key syncs as its exact string like every
//! setting (`docs/sync-app-state.md`). Anything that is not exactly this shape, or longer than
//! [`MAX_BYTES`], reads as no dismissals.

use std::collections::HashSet;

use chrono::NaiveDate;
use serde::{Deserialize, Serialize};

/// The synced `app_state` key.
pub const KEY: &str = "akon-money:usually-next-dismissals:v1";
/// This many dismissals in a row stop a member (decision 57).
pub const STOP_AFTER: u32 = 3;
/// Records kept at most; a new one forgets the oldest stopped member first.
pub const MAX_RECORDS: usize = 32;
/// The longest value read; a full list stays well under it and under the sync op limit.
pub const MAX_BYTES: usize = 8_192;
const ID_DIGITS: usize = 16;
const HEX_RADIX: u32 = 16;
const DATE_FORMAT: &str = "%Y-%m-%d";

/// One predicted member's dismissals.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Dismissal {
    pub member: u64,
    /// The last day it was dismissed: it is hidden that day.
    pub date: NaiveDate,
    /// Dismissals in a row, 1 to [`STOP_AFTER`].
    pub streak: u32,
}

impl Dismissal {
    /// Three in a row: the member is never predicted again.
    pub fn stopped(&self) -> bool {
        self.streak >= STOP_AFTER
    }
}

/// Every dismissed member's record, the latest first.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Dismissals {
    pub members: Vec<Dismissal>,
}

impl Dismissals {
    pub fn of(&self, member: u64) -> Option<&Dismissal> {
        self.members.iter().find(|kept| kept.member == member)
    }

    /// True when `member` was dismissed on `date` or is stopped.
    pub fn hides(&self, member: u64, date: NaiveDate) -> bool {
        self.of(member).is_some_and(|kept| kept.date == date || kept.stopped())
    }

    /// Puts a member's new record first; with more than [`MAX_RECORDS`], forgets the oldest
    /// stopped member, then the oldest by date, never the record just written.
    pub fn record(&mut self, dismissal: Dismissal) {
        self.members.retain(|kept| kept.member != dismissal.member);
        self.members.insert(0, dismissal);
        while self.members.len() > MAX_RECORDS {
            let oldest = self
                .members
                .iter()
                .enumerate()
                .skip(1)
                .min_by_key(|(_, kept)| (!kept.stopped(), kept.date, kept.member))
                .map(|(position, _)| position);
            match oldest {
                Some(position) => {
                    self.members.remove(position);
                }
                None => break,
            }
        }
    }
}

#[derive(Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
struct Stored {
    member: String,
    date: String,
    streak: u32,
}

/// A 64-bit id as 16 lowercase hex digits.
pub fn id_text(id: u64) -> String {
    format!("{id:016x}")
}

/// 16 lowercase hex digits as an id; anything else is `None`.
pub fn id_of(text: &str) -> Option<u64> {
    let exact = text.len() == ID_DIGITS && text.chars().all(|ch| ch.is_ascii_digit() || ch.is_ascii_lowercase());
    exact.then(|| u64::from_str_radix(text, HEX_RADIX).ok()).flatten()
}

fn typed(stored: Stored) -> Option<Dismissal> {
    let date = NaiveDate::parse_from_str(&stored.date, DATE_FORMAT).ok()?;
    let canonical = date.format(DATE_FORMAT).to_string() == stored.date;
    let valid = canonical && (1..=STOP_AFTER).contains(&stored.streak);
    valid.then_some(Dismissal { member: id_of(&stored.member)?, date, streak: stored.streak })
}

/// The dismissals a stored value holds; a value that is not exactly the format is none.
pub fn decode(raw: &str) -> Dismissals {
    if raw.len() > MAX_BYTES {
        return Dismissals::default();
    }
    let Ok(stored) = serde_json::from_str::<Vec<Stored>>(raw) else { return Dismissals::default() };
    let Some(members) = stored.into_iter().map(typed).collect::<Option<Vec<Dismissal>>>() else {
        return Dismissals::default();
    };
    let unique = members.iter().map(|kept| kept.member).collect::<HashSet<_>>().len() == members.len();
    if !unique || members.len() > MAX_RECORDS {
        return Dismissals::default();
    }
    Dismissals { members }
}

/// The value to store, compact.
pub fn encode(value: &Dismissals) -> String {
    let stored: Vec<Stored> = value
        .members
        .iter()
        .map(|kept| Stored {
            member: id_text(kept.member),
            date: kept.date.format(DATE_FORMAT).to_string(),
            streak: kept.streak,
        })
        .collect();
    serde_json::to_string(&stored).unwrap_or_default()
}
