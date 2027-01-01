//! "Usually next" (decisions 57, 58, 62): expenses usually saved together, and the ones still
//! missing today.
//!
//! **Members.** An expense is a member by its note words (`receipt::text`, the tag suggestions'
//! tokenizer, whole note, quantity parts left out): "Fee · Pag-IBIG MP2" and "fee pag-ibig mp2"
//! are one member. A note of only generic words ("Transfer", "Fee", [`GENERIC_WORDS`]) or none
//! also keys on its tag set, so "Transfer" to Savings and "Transfer" to MP2 are two members; an
//! expense with neither words nor tags is no member.
//!
//! **Sessions.** Expenses with a time, oldest first: an expense joins the current session when it
//! is within [`SESSION_WINDOW_MINUTES`] of the previous one (both ends in) and within
//! [`MAX_SESSION_SPAN_MINUTES`] of the session's first, so a busy day never chains into one
//! session; otherwise it starts a new one. A bare date has no time and joins no session.
//!
//! **Groups.** A member's usual companions are the members that shared at least
//! [`MIN_TOGETHER`] of its past sessions, and more than half of them ("usually"), the most shared
//! first, at most [`MAX_GROUP_MEMBERS`] with it. The member and its companions are its group; the
//! group's id is the member's own id, so a stop stays when its companions change.
//!
//! **Predictions.** When a member was saved today (device zone), its companions not saved today
//! are predicted: the latest note, the most common amount of the last [`AMOUNT_WINDOW`] saves (the
//! latest on a tie, in its own currency), the usual tag set in the payee tag mode (decision 58,
//! the tag suggestions' learner), and the count of sessions shared. Past sessions are the ones
//! before today's first expense. A member two triggers predict keeps the larger count.
//!
//! **Dismissals** (`akon-money:usually-next-dismissals:v1`, [`crate::usually_next_json`]): a
//! dismissed member is hidden for the day; three dismissals in a row stop its group.
//!
//! The index is derived from the expenses alone; [`Cache`] keeps it until an expense or tag write
//! (the tag suggestions' stamp).

use std::cmp::Reverse;
use std::collections::{HashMap, HashSet};

use chrono::{DateTime, Duration, NaiveDate};
use receipt::text::{key, parts};
use rusqlite::Connection;
use zone::DeviceZone;

use crate::error::StoreError;
use crate::models::{PayeeTagMode, UsualNext};
use crate::read::tag_suggestions::{is_generic, recency, stamp, usual_set, Stamp, USUAL_WINDOW};
use crate::usually_next_json::{self, id_text, Dismissals, MAX_HIDDEN};

pub use crate::read::tag_suggestions::GENERIC_WORDS;

/// Expenses saved within this many minutes of a session's first one share it (decision 57).
pub const SESSION_WINDOW_MINUTES: i64 = 30;
/// A session spans at most this many minutes from its first expense.
pub const MAX_SESSION_SPAN_MINUTES: i64 = 120;
/// A companion shared at least this many past sessions (decision 57).
pub const MIN_TOGETHER: u32 = 3;
/// …and more than `1 / USUAL_SHARE` of them.
const USUAL_SHARE: u32 = 2;
/// A group holds at most this many members, the one saved today included.
pub const MAX_GROUP_MEMBERS: usize = MAX_HIDDEN + 1;
/// At most this many predictions a day.
pub const MAX_PREDICTIONS: usize = MAX_HIDDEN;
/// The usual amount comes from a member's last this many saves (the payee tag window).
pub const AMOUNT_WINDOW: usize = USUAL_WINDOW;
const SECONDS_PER_MINUTE: i64 = 60;
/// Today's expenses are looked for back to this many days before today (zones and bare dates).
const TODAY_LOOKBACK_DAYS: i64 = 2;
const TAG_KEY_MARK: char = '#';
const TAG_KEY_SEPARATOR: &str = ",";
const FNV_OFFSET: u64 = 0xcbf2_9ce4_8422_2325;
const FNV_PRIME: u64 = 0x0000_0100_0000_01b3;

/// A 64-bit FNV-1a hash: the ids of members and groups (not a secret; stable on every device).
fn fnv(text: &str) -> u64 {
    text.bytes().fold(FNV_OFFSET, |hash, byte| (hash ^ u64::from(byte)).wrapping_mul(FNV_PRIME))
}

/// An expense's member key: its note words, with its sorted tag ids when the note has no word of
/// its own; `None` when it has neither.
fn member_key(notes: &str, tag_ids: &[i64]) -> Option<String> {
    let words: Vec<String> = parts(notes).into_iter().flatten().collect();
    if words.iter().any(|word| !is_generic(word)) {
        return Some(key(&words));
    }
    if tag_ids.is_empty() {
        return None;
    }
    let mut tags = tag_ids.to_vec();
    tags.sort_unstable();
    tags.dedup();
    let listed: Vec<String> = tags.iter().map(i64::to_string).collect();
    Some(format!("{}{TAG_KEY_MARK}{}", key(&words), listed.join(TAG_KEY_SEPARATOR)))
}

struct Saved {
    member: usize,
    /// Seconds since the epoch, for an expense with a time.
    instant: Option<i64>,
    spent_at: String,
    notes: String,
    amount_minor: i64,
    currency_code: String,
    currency_exponent: u32,
    tag_ids: Vec<i64>,
}

struct Member {
    key: String,
    id: u64,
    /// Positions in [`NextIndex::saves`], oldest first.
    saves: Vec<usize>,
    /// Sessions holding it, oldest first.
    sessions: Vec<usize>,
}

struct Session {
    /// The position of its last expense.
    last: usize,
    /// Each member once, with the seconds from the session's start to its first save there.
    members: Vec<(usize, i64)>,
}

/// One pass over the expenses: members, sessions.
pub struct NextIndex {
    /// Oldest first (by instant or bare date, then id).
    saves: Vec<Saved>,
    members: Vec<Member>,
    sessions: Vec<Session>,
}

struct Raw {
    id: i64,
    notes: String,
    spent_at: String,
    amount_minor: i64,
    currency_code: String,
    currency_exponent: u32,
    tag_ids: Vec<i64>,
}

fn rows(conn: &Connection) -> Result<Vec<Raw>, StoreError> {
    let mut stmt = conn.prepare(
        "SELECT e.id, e.notes, e.spent_at, e.amount_minor, e.currency_code, e.currency_exponent, et.tag_id
         FROM expenses e LEFT JOIN expense_tags et ON et.expense_id = e.id
         ORDER BY e.id, et.rowid",
    )?;
    let mut found = stmt.query([])?;
    let mut out: Vec<Raw> = Vec::new();
    while let Some(row) = found.next()? {
        let id: i64 = row.get(0)?;
        let tag_id: Option<i64> = row.get(6)?;
        if let Some(last) = out.last_mut().filter(|last| last.id == id) {
            last.tag_ids.extend(tag_id);
            continue;
        }
        out.push(Raw {
            id,
            notes: row.get(1)?,
            spent_at: row.get(2)?,
            amount_minor: row.get(3)?,
            currency_code: row.get(4)?,
            currency_exponent: row.get(5)?,
            tag_ids: tag_id.into_iter().collect(),
        });
    }
    Ok(out)
}

/// A member saved today and its group.
struct Trigger {
    member: usize,
    group: u64,
    /// Companions with the sessions shared and the seconds from it in the latest one.
    companions: Vec<(usize, u32, i64)>,
}

/// Today's expenses and the groups they start.
struct Today {
    /// Positions of today's expenses, oldest first.
    saves: Vec<usize>,
    saved: HashSet<usize>,
    triggers: Vec<Trigger>,
}

struct Candidate {
    member: usize,
    count: u32,
    offset: i64,
    trigger: usize,
    group: u64,
}

impl NextIndex {
    /// Builds the index from every expense.
    pub fn build(conn: &Connection) -> Result<Self, StoreError> {
        let mut raw = rows(conn)?;
        raw.sort_by_key(|row| (recency(&row.spent_at), row.id));
        let mut index = Self { saves: Vec::with_capacity(raw.len()), members: Vec::new(), sessions: Vec::new() };
        let mut by_key: HashMap<String, usize> = HashMap::new();
        for row in raw {
            let Some(member_key) = member_key(&row.notes, &row.tag_ids) else { continue };
            let member = *by_key.entry(member_key.clone()).or_insert_with(|| {
                index.members.push(Member {
                    id: fnv(&member_key),
                    key: member_key,
                    saves: Vec::new(),
                    sessions: Vec::new(),
                });
                index.members.len().saturating_sub(1)
            });
            let position = index.saves.len();
            if let Some(found) = index.members.get_mut(member) {
                found.saves.push(position);
            }
            index.saves.push(Saved {
                member,
                instant: DateTime::parse_from_rfc3339(row.spent_at.trim()).ok().map(|moment| moment.timestamp()),
                spent_at: row.spent_at,
                notes: row.notes,
                amount_minor: row.amount_minor,
                currency_code: row.currency_code,
                currency_exponent: row.currency_exponent,
                tag_ids: row.tag_ids,
            });
        }
        index.sessions = index.sessions_of();
        for (session_index, session) in index.sessions.iter().enumerate() {
            for (member, _) in &session.members {
                if let Some(found) = index.members.get_mut(*member) {
                    found.sessions.push(session_index);
                }
            }
        }
        Ok(index)
    }

    fn sessions_of(&self) -> Vec<Session> {
        let window = SESSION_WINDOW_MINUTES.saturating_mul(SECONDS_PER_MINUTE);
        let span = MAX_SESSION_SPAN_MINUTES.saturating_mul(SECONDS_PER_MINUTE);
        let mut sessions: Vec<Session> = Vec::new();
        let mut start: Option<i64> = None;
        let mut previous = i64::MIN;
        let mut current = Session { last: 0, members: Vec::new() };
        for (position, saved) in self.saves.iter().enumerate() {
            let Some(instant) = saved.instant else { continue };
            let joins = instant.saturating_sub(previous) <= window;
            previous = instant;
            let offset = start.map(|first| instant.saturating_sub(first));
            let offset = match offset {
                Some(within) if joins && within <= span => within,
                _ => {
                    if start.is_some() {
                        sessions.push(std::mem::replace(&mut current, Session { last: 0, members: Vec::new() }));
                    }
                    start = Some(instant);
                    0
                }
            };
            if !current.members.iter().any(|(member, _)| *member == saved.member) {
                current.members.push((saved.member, offset));
            }
            current.last = position;
        }
        if start.is_some() {
            sessions.push(current);
        }
        sessions
    }

    /// Today's expenses (device zone), newest scanned first until well before today.
    fn today_saves(&self, today: NaiveDate, zone: &DeviceZone) -> Vec<usize> {
        let stop = today.checked_sub_signed(Duration::days(TODAY_LOOKBACK_DAYS)).unwrap_or(NaiveDate::MIN);
        let mut found = Vec::new();
        for (position, saved) in self.saves.iter().enumerate().rev() {
            let Some(date) = zone.local_date(&saved.spent_at) else { continue };
            if date < stop {
                break;
            }
            if date == today {
                found.push(position);
            }
        }
        found.reverse();
        found
    }

    fn today(&self, today: NaiveDate, zone: &DeviceZone) -> Option<Today> {
        let saves = self.today_saves(today, zone);
        let first_today = *saves.first()?;
        let saved: HashSet<usize> =
            saves.iter().filter_map(|position| self.saves.get(*position)).map(|saved| saved.member).collect();
        let mut seen = HashSet::new();
        let triggers = saves
            .iter()
            .filter_map(|position| self.saves.get(*position))
            .filter(|saved| seen.insert(saved.member))
            .filter_map(|saved| self.trigger(saved.member, first_today))
            .collect();
        Some(Today { saves, saved, triggers })
    }

    /// A member's group from its sessions before `first_today`.
    fn trigger(&self, member: usize, first_today: usize) -> Option<Trigger> {
        let found = self.members.get(member)?;
        let mut sessions = 0_u32;
        let mut shared: HashMap<usize, (u32, i64)> = HashMap::new();
        for session in found.sessions.iter().filter_map(|index| self.sessions.get(*index)) {
            if session.last >= first_today {
                continue;
            }
            sessions = sessions.saturating_add(1);
            let Some(own) = session.members.iter().find(|(one, _)| *one == member).map(|(_, offset)| *offset) else {
                continue;
            };
            for (other, offset) in session.members.iter().filter(|(other, _)| *other != member) {
                let entry = shared.entry(*other).or_insert((0, 0));
                entry.0 = entry.0.saturating_add(1);
                entry.1 = offset.saturating_sub(own);
            }
        }
        let mut companions: Vec<(usize, u32, i64)> = shared
            .into_iter()
            .filter(|(_, (count, _))| *count >= MIN_TOGETHER && count.saturating_mul(USUAL_SHARE) > sessions)
            .map(|(other, (count, offset))| (other, count, offset))
            .collect();
        companions.sort_by(|left, right| right.1.cmp(&left.1).then_with(|| self.key(left.0).cmp(self.key(right.0))));
        companions.truncate(MAX_GROUP_MEMBERS.saturating_sub(1));
        if companions.is_empty() {
            return None;
        }
        Some(Trigger { member, group: found.id, companions })
    }

    fn key(&self, member: usize) -> &str {
        self.members.get(member).map_or("", |found| found.key.as_str())
    }

    /// The predictions for `today` with the stored dismissals.
    pub fn predict(
        &self,
        conn: &Connection,
        today: NaiveDate,
        zone: &DeviceZone,
        mode: PayeeTagMode,
    ) -> Result<Vec<UsualNext>, StoreError> {
        let dismissals = stored_dismissals(conn)?;
        Ok(self.predict_with(&dismissals, today, zone, mode))
    }

    /// The predictions for `today` with these dismissals.
    pub fn predict_with(
        &self,
        dismissals: &Dismissals,
        today: NaiveDate,
        zone: &DeviceZone,
        mode: PayeeTagMode,
    ) -> Vec<UsualNext> {
        let Some(day) = self.today(today, zone) else { return Vec::new() };
        let mut best: Vec<Candidate> = Vec::new();
        for trigger in &day.triggers {
            if dismissals.of(trigger.group).is_some_and(usually_next_json::Dismissal::stopped) {
                continue;
            }
            for (member, count, offset) in &trigger.companions {
                let hidden = self.members.get(*member).is_some_and(|found| dismissals.hides(found.id, today));
                if day.saved.contains(member) || hidden {
                    continue;
                }
                let candidate = Candidate {
                    member: *member,
                    count: *count,
                    offset: *offset,
                    trigger: trigger.member,
                    group: trigger.group,
                };
                match best.iter_mut().find(|kept| kept.member == *member) {
                    Some(kept) if kept.count < *count => *kept = candidate,
                    Some(_) => {}
                    None => best.push(candidate),
                }
            }
        }
        best.sort_by(|left, right| {
            right
                .count
                .cmp(&left.count)
                .then_with(|| left.offset.cmp(&right.offset))
                .then_with(|| self.key(left.member).cmp(self.key(right.member)))
        });
        best.truncate(MAX_PREDICTIONS);
        let first_today = day.saves.first().copied().unwrap_or(0);
        best.iter().filter_map(|candidate| self.prediction(candidate, &day, first_today, mode)).collect()
    }

    fn prediction(
        &self,
        candidate: &Candidate,
        day: &Today,
        first_today: usize,
        mode: PayeeTagMode,
    ) -> Option<UsualNext> {
        let member = self.members.get(candidate.member)?;
        let past: Vec<&Saved> = member
            .saves
            .iter()
            .rev()
            .filter(|position| **position < first_today)
            .filter_map(|position| self.saves.get(*position))
            .collect();
        let latest = past.first()?;
        let (amount_minor, currency_code, currency_exponent) = usual_amount(&past)?;
        let tagged: Vec<(usize, &[i64])> = past
            .iter()
            .filter(|saved| !saved.tag_ids.is_empty())
            .enumerate()
            .map(|(rank, saved)| (rank, saved.tag_ids.as_slice()))
            .collect();
        let with = day
            .saves
            .iter()
            .rev()
            .filter_map(|position| self.saves.get(*position))
            .find(|saved| saved.member == candidate.trigger)?;
        Some(UsualNext {
            group: id_text(candidate.group),
            member: id_text(member.id),
            note: latest.notes.clone(),
            amount_minor,
            currency_code,
            currency_exponent,
            tag_ids: usual_set(&tagged, mode),
            count: candidate.count,
            with_note: with.notes.clone(),
        })
    }

    /// The group `group` a member saved today starts, when `member` is one of its members not saved
    /// today: the group's members (for the dismissal's "in a row").
    pub(crate) fn dismissable(&self, group: u64, member: u64, today: NaiveDate, zone: &DeviceZone) -> Option<Group> {
        let day = self.today(today, zone)?;
        let trigger = day.triggers.iter().find(|trigger| trigger.group == group)?;
        let predicted = trigger.companions.iter().any(|(other, _, _)| {
            !day.saved.contains(other) && self.members.get(*other).is_some_and(|found| found.id == member)
        });
        let mut members: Vec<usize> = trigger.companions.iter().map(|(other, _, _)| *other).collect();
        members.push(trigger.member);
        predicted.then_some(Group { members, first_today: day.saves.first().copied().unwrap_or(0) })
    }

    /// The latest day before today any of the group's members was saved.
    pub(crate) fn last_day_before(&self, group: &Group, zone: &DeviceZone) -> Option<NaiveDate> {
        group
            .members
            .iter()
            .filter_map(|member| self.members.get(*member))
            .filter_map(|member| member.saves.iter().rev().find(|position| **position < group.first_today))
            .filter_map(|position| self.saves.get(*position))
            .filter_map(|saved| zone.local_date(&saved.spent_at))
            .max()
    }
}

/// A group being dismissed.
pub(crate) struct Group {
    members: Vec<usize>,
    first_today: usize,
}

/// The most common amount and currency of the last [`AMOUNT_WINDOW`] saves (latest first); the
/// latest on a tie.
fn usual_amount(past: &[&Saved]) -> Option<(i64, String, u32)> {
    let mut counts: Vec<((i64, &str, u32), u32, usize)> = Vec::new();
    for (rank, saved) in past.iter().take(AMOUNT_WINDOW).enumerate() {
        let amount = (saved.amount_minor, saved.currency_code.as_str(), saved.currency_exponent);
        match counts.iter_mut().find(|(known, _, _)| *known == amount) {
            Some((_, count, _)) => *count = count.saturating_add(1),
            None => counts.push((amount, 1, rank)),
        }
    }
    let ((amount, code, exponent), _, _) =
        counts.into_iter().min_by_key(|(_, count, rank)| (Reverse(*count), *rank))?;
    Some((amount, code.to_string(), exponent))
}

/// The stored dismissals; a missing or unreadable value is none.
pub fn stored_dismissals(conn: &Connection) -> Result<Dismissals, StoreError> {
    match crate::read::app_state::get(conn, usually_next_json::KEY) {
        Ok(entry) => Ok(usually_next_json::decode(&entry.value)),
        Err(StoreError::NotFound) => Ok(Dismissals::default()),
        Err(other) => Err(other),
    }
}

/// The index kept between predictions: rebuilt only after an expense or tag write.
#[derive(Default)]
pub struct Cache {
    built: Option<(Stamp, NextIndex)>,
    builds: u64,
}

impl Cache {
    fn index(&mut self, conn: &Connection) -> Result<&NextIndex, StoreError> {
        let now = stamp(conn)?;
        let index = match (self.built.take(), now) {
            (Some((then, index)), Some(now)) if then == now => index,
            _ => {
                self.builds = self.builds.saturating_add(1);
                NextIndex::build(conn)?
            }
        };
        let kept = match now {
            Some(now) => now,
            None => stamp(conn)?.ok_or(StoreError::Corrupt)?,
        };
        Ok(&self.built.insert((kept, index)).1)
    }

    /// The predictions for `today` from the kept index or a fresh one after a write.
    pub fn predict(
        &mut self,
        conn: &Connection,
        today: NaiveDate,
        zone: &DeviceZone,
        mode: PayeeTagMode,
    ) -> Result<Vec<UsualNext>, StoreError> {
        let dismissals = stored_dismissals(conn)?;
        Ok(self.index(conn)?.predict_with(&dismissals, today, zone, mode))
    }

    /// Dismisses one prediction ([`crate::write::usually_next::dismiss`]) with the kept index.
    pub fn dismiss(
        &mut self,
        conn: &mut Connection,
        group: &str,
        member: &str,
        today: NaiveDate,
        zone: &DeviceZone,
        now: chrono::DateTime<chrono::Utc>,
    ) -> Result<(), StoreError> {
        let index = self.index(conn)?;
        crate::write::usually_next::dismiss(conn, index, group, member, today, zone, now)
    }

    /// How many times the index was built (a test and benchmark probe).
    pub fn builds(&self) -> u64 {
        self.builds
    }

    /// Forgets the index (after the database file is replaced under the connection).
    pub fn clear(&mut self) {
        self.built = None;
    }
}

/// The predictions for `today` from a freshly built index.
pub fn predict(
    conn: &Connection,
    today: NaiveDate,
    zone: &DeviceZone,
    mode: PayeeTagMode,
) -> Result<Vec<UsualNext>, StoreError> {
    NextIndex::build(conn)?.predict(conn, today, zone, mode)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_member_keys_on_its_note_words_or_on_its_tags_when_it_has_no_word_of_its_own() {
        assert_eq!(member_key("Fee · Pag-IBIG MP2", &[3]).unwrap(), "fee pag ibig mp2");
        assert_eq!(member_key("Transfer", &[7, 2, 7]).unwrap(), "transfer#2,7");
        assert_eq!(member_key("", &[4]).unwrap(), "#4");
        assert_eq!(member_key("  ", &[]), None);
    }

    #[test]
    fn ids_are_fnv_1a() {
        assert_eq!(fnv(""), FNV_OFFSET);
        assert_eq!(fnv("a"), 0xaf63_dc4c_8601_ec8c);
    }
}
