//! The value of `akon-money:usually-next-dismissals:v1` (decision 57): which "Usually next"
//! predictions were dismissed. A compact JSON list, the latest first:
//! `[{"group":"<16 hex>","date":"YYYY-MM-DD","streak":1,"hidden":["<16 hex>"]}]`. `date` is the
//! last day the group was dismissed, `streak` its dismissals in a row (one per day, at most
//! [`STOP_AFTER`]), `hidden` the members dismissed on that day. The key syncs as its exact string
//! like every setting (`docs/sync-app-state.md`). Anything that is not exactly this shape, or longer
//! than [`MAX_BYTES`], reads as no dismissals.

use std::collections::HashSet;

use chrono::NaiveDate;
use serde::{Deserialize, Serialize};

/// The synced `app_state` key.
pub const KEY: &str = "akon-money:usually-next-dismissals:v1";
/// This many dismissals in a row stop a group (decision 57).
pub const STOP_AFTER: u32 = 3;
/// Groups kept at most; a new one forgets the oldest group still predicting first.
pub const MAX_GROUPS: usize = 32;
/// Members one day's dismissal hides at most (a group predicts at most this many).
pub const MAX_HIDDEN: usize = 5;
/// The longest value read; a full list stays well under it and under the sync op limit.
pub const MAX_BYTES: usize = 8_192;
const ID_DIGITS: usize = 16;
const HEX_RADIX: u32 = 16;
const DATE_FORMAT: &str = "%Y-%m-%d";

/// One group's dismissals.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Dismissal {
    pub group: u64,
    /// The last day it was dismissed.
    pub date: NaiveDate,
    /// Dismissals in a row, 1 to [`STOP_AFTER`].
    pub streak: u32,
    /// The members dismissed on `date`.
    pub hidden: Vec<u64>,
}

impl Dismissal {
    /// Three in a row: the group predicts nothing any more.
    pub fn stopped(&self) -> bool {
        self.streak >= STOP_AFTER
    }
}

/// Every group's dismissals, the latest first.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Dismissals {
    pub groups: Vec<Dismissal>,
}

impl Dismissals {
    pub fn of(&self, group: u64) -> Option<&Dismissal> {
        self.groups.iter().find(|kept| kept.group == group)
    }

    /// True when a group dismissed `member` on `date`.
    pub fn hides(&self, member: u64, date: NaiveDate) -> bool {
        self.groups.iter().any(|kept| kept.date == date && kept.hidden.contains(&member))
    }

    /// Puts a group's new record first; with more than [`MAX_GROUPS`], forgets the oldest stopped
    /// group, then the oldest by date, never the record just written.
    pub fn record(&mut self, dismissal: Dismissal) {
        self.groups.retain(|kept| kept.group != dismissal.group);
        self.groups.insert(0, dismissal);
        while self.groups.len() > MAX_GROUPS {
            let oldest = self
                .groups
                .iter()
                .enumerate()
                .skip(1)
                .min_by_key(|(_, kept)| (!kept.stopped(), kept.date, kept.group))
                .map(|(position, _)| position);
            match oldest {
                Some(position) => {
                    self.groups.remove(position);
                }
                None => break,
            }
        }
    }
}

#[derive(Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
struct Stored {
    group: String,
    date: String,
    streak: u32,
    hidden: Vec<String>,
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
    let hidden = stored.hidden.iter().map(|member| id_of(member)).collect::<Option<Vec<u64>>>()?;
    let unique = hidden.iter().collect::<HashSet<_>>().len() == hidden.len();
    let valid = canonical && unique && (1..=STOP_AFTER).contains(&stored.streak) && hidden.len() <= MAX_HIDDEN;
    valid.then_some(Dismissal { group: id_of(&stored.group)?, date, streak: stored.streak, hidden })
}

/// The dismissals a stored value holds; a value that is not exactly the format is none.
pub fn decode(raw: &str) -> Dismissals {
    if raw.len() > MAX_BYTES {
        return Dismissals::default();
    }
    let Ok(stored) = serde_json::from_str::<Vec<Stored>>(raw) else { return Dismissals::default() };
    let Some(groups) = stored.into_iter().map(typed).collect::<Option<Vec<Dismissal>>>() else {
        return Dismissals::default();
    };
    let unique = groups.iter().map(|kept| kept.group).collect::<HashSet<_>>().len() == groups.len();
    if !unique || groups.len() > MAX_GROUPS {
        return Dismissals::default();
    }
    Dismissals { groups }
}

/// The value to store, compact.
pub fn encode(value: &Dismissals) -> String {
    let stored: Vec<Stored> = value
        .groups
        .iter()
        .map(|kept| Stored {
            group: id_text(kept.group),
            date: kept.date.format(DATE_FORMAT).to_string(),
            streak: kept.streak,
            hidden: kept.hidden.iter().map(|member| id_text(*member)).collect(),
        })
        .collect();
    serde_json::to_string(&stored).unwrap_or_default()
}
