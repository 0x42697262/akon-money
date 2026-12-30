//! Receipt import against the expense history (ADR 0032): tag suggestions and the duplicate check.
//!
//! Notes are compared as tokens ([`receipt::text`]): a note splits into parts at " · ", quantity
//! parts ("2 × ₱195") are left out, and each part becomes lowercase letter-and-digit tokens without
//! numbers, one-letter tokens or unit words.
//!
//! Tag suggestion, per row (one pass over the tagged expenses, then hash lookups):
//! 1. **Same:** a part of a past note has exactly the row's tokens, in order.
//! 2. **Similar:** a part of a past note shares at least half of the tokens (Jaccard ≥ ½); only
//!    expenses sharing a token are looked at (an inverted index).
//! 3. **Store:** a part of a past note is the receipt's store name (the "note for every row").
//!
//! The first rule that finds something wins, and among its matches the latest expense (by
//! `spent_at`, then id) gives its tag set. Untagged expenses never count.
//!
//! Duplicate check, per row: an expense in the row's currency with the same amount and a local
//! date within one day of the row's (device zone). The words of the "note for every row" (the
//! store) are left out on both sides, so two items from one store never agree by the store alone.
//! - **Likely:** the item words agree (Jaccard ≥ ½).
//!   A row without item words but with a store (a card slip) is likely too when at least half of
//!   the store's words are in the expense's note ("Mercury Drug · vitamins").
//! - **Possible:** the row or the expense has no item words (a row without a note, `12.5`), or a
//!   slip's store is not in the expense's note: the amount and the date are all there is to
//!   compare (decision 22: every row can be flagged). A slip against another store's expense stays
//!   possible on purpose: a quick manual entry often names no store ("groceries"), and a missed
//!   duplicate counts the money twice while a possible flag costs one tap ("Keep both").
//! - Different item words: not a duplicate.
//!
//! A likely match wins over a possible one, then the closest date, then the latest id.

use std::collections::{HashMap, HashSet};

use chrono::{DateTime, NaiveDate};
use receipt::text::{as_set, key, parts, shared as shared_count, similar, token_set};
use rusqlite::Connection;
use zone::DeviceZone;

use crate::error::{ErrorCode, StoreError};
use crate::models::{Duplicate, DuplicateMatch, DuplicateQuery, TagMatch, TagSuggestion};
use crate::read;

/// A duplicate's date may be this many days before or after the row's.
const DUPLICATE_WINDOW_DAYS: i64 = 1;
const UTC_OFFSET_MINUTES: i32 = 0;

struct Part {
    key: String,
    tokens: Vec<String>,
}

struct Past {
    id: i64,
    recency: (i64, i64),
    parts: Vec<Part>,
    tag_ids: Vec<i64>,
}

/// When an expense happened, for "latest": its instant, or midnight UTC of its bare date.
fn recency(spent_at: &str, id: i64) -> (i64, i64) {
    let instant = DateTime::parse_from_rfc3339(spent_at.trim()).ok().map(|moment| moment.timestamp());
    let dated = || {
        let utc = DeviceZone::from_offset_minutes(UTC_OFFSET_MINUTES)?;
        Some(utc.local_date(spent_at)?.and_hms_opt(0, 0, 0)?.and_utc().timestamp())
    };
    (instant.or_else(dated).unwrap_or(i64::MIN), id)
}

fn note_parts(note: &str) -> Vec<Part> {
    parts(note).into_iter().map(|tokens| Part { key: key(&tokens), tokens: as_set(&tokens) }).collect()
}

/// Every tagged expense with a note, its parts and its tags in link order.
fn history(conn: &Connection) -> Result<Vec<Past>, StoreError> {
    let mut stmt = conn.prepare(
        "SELECT e.id, e.notes, e.spent_at, et.tag_id
         FROM expenses e JOIN expense_tags et ON et.expense_id = e.id
         WHERE trim(e.notes) != ''
         ORDER BY e.id, et.rowid",
    )?;
    let mut rows = stmt.query([])?;
    let mut out: Vec<Past> = Vec::new();
    while let Some(row) = rows.next()? {
        let id: i64 = row.get(0)?;
        let tag_id: i64 = row.get(3)?;
        if let Some(last) = out.last_mut().filter(|last| last.id == id) {
            last.tag_ids.push(tag_id);
            continue;
        }
        let notes: String = row.get(1)?;
        let spent_at: String = row.get(2)?;
        out.push(Past { id, recency: recency(&spent_at, id), parts: note_parts(&notes), tag_ids: vec![tag_id] });
    }
    out.retain(|past| !past.parts.is_empty());
    Ok(out)
}

fn latest<'p>(candidates: impl Iterator<Item = &'p Past>) -> Option<&'p Past> {
    candidates.max_by_key(|past| past.recency)
}

fn suggestion(past: &Past, matched: TagMatch) -> TagSuggestion {
    TagSuggestion { tag_ids: past.tag_ids.clone(), matched, expense_id: past.id }
}

/// The tags to suggest for each row's item text (its printed name or its row note), and for
/// rows with no match the tags of the latest expense from the same store (`shared_note`).
pub fn tags(
    conn: &Connection,
    rows: &[String],
    shared_note: Option<&str>,
) -> Result<Vec<Option<TagSuggestion>>, StoreError> {
    let past = history(conn)?;
    let mut exact: HashMap<&str, &Past> = HashMap::new();
    let mut index: HashMap<&str, Vec<&Past>> = HashMap::new();
    for entry in &past {
        let mut seen: HashSet<&str> = HashSet::new();
        for part in &entry.parts {
            let best = exact.entry(part.key.as_str()).or_insert(entry);
            if entry.recency > best.recency {
                *best = entry;
            }
            for token in &part.tokens {
                if seen.insert(token.as_str()) {
                    index.entry(token.as_str()).or_default().push(entry);
                }
            }
        }
    }
    let store_key = shared_note.map(|note| key(&parts(note).concat())).filter(|store| !store.is_empty());
    let store = store_key.as_deref().and_then(|store| exact.get(store).copied());
    Ok(rows
        .iter()
        .map(|row| {
            let tokens = parts(row).concat();
            let found = (!tokens.is_empty()).then(|| {
                if let Some(same) = exact.get(key(&tokens).as_str()) {
                    return Some(suggestion(same, TagMatch::Same));
                }
                let wanted = as_set(&tokens);
                let candidates = wanted.iter().filter_map(|token| index.get(token.as_str())).flatten().copied();
                let close = candidates.filter(|entry| entry.parts.iter().any(|part| similar(&wanted, &part.tokens)));
                latest(close).map(|entry| suggestion(entry, TagMatch::Similar))
            });
            found.flatten().or_else(|| store.map(|entry| suggestion(entry, TagMatch::Store)))
        })
        .collect())
}

struct Candidate {
    id: i64,
    tokens: Vec<String>,
    date: Option<NaiveDate>,
}

/// The words of a note that are not the store's ("note for every row").
fn item_words(tokens: &[String], shared: &[String]) -> Vec<String> {
    tokens.iter().filter(|token| !shared.contains(token)).cloned().collect()
}

/// The rows that look already added, each with the expense it looks like, in row order.
pub fn duplicates(conn: &Connection, rows: &[DuplicateQuery], zone: &DeviceZone) -> Result<Vec<Duplicate>, StoreError> {
    let main = crate::write::currency::main_currency(conn)?.code;
    let mut stmt = conn.prepare("SELECT id, amount_minor, currency_code, notes, spent_at FROM expenses")?;
    let mut by_amount: HashMap<(String, i64), Vec<Candidate>> = HashMap::new();
    let mut found_rows = stmt.query([])?;
    while let Some(row) = found_rows.next()? {
        let notes: String = row.get(3)?;
        let spent_at: String = row.get(4)?;
        by_amount.entry((row.get(2)?, row.get(1)?)).or_default().push(Candidate {
            id: row.get(0)?,
            tokens: token_set(&notes),
            date: zone.local_date(&spent_at),
        });
    }
    let mut out = Vec::new();
    for (row_index, row) in rows.iter().enumerate() {
        let date = zone.local_date(&row.spent_at).ok_or(StoreError::Validation(ErrorCode::DateInvalid))?;
        let code = row.currency_code.as_deref().unwrap_or(main).to_string();
        let Ok(amount) = i64::try_from(row.amount_minor) else { continue };
        let shared = row.shared_note.as_deref().map(token_set).unwrap_or_default();
        let tokens = item_words(&token_set(&row.note), &shared);
        let best = by_amount
            .get(&(code, amount))
            .into_iter()
            .flatten()
            .filter_map(|candidate| {
                let gap = candidate.date?.signed_duration_since(date).num_days().checked_abs()?;
                if gap > DUPLICATE_WINDOW_DAYS {
                    return None;
                }
                let theirs = item_words(&candidate.tokens, &shared);
                let same_store =
                    !shared.is_empty() && shared_count(&shared, &candidate.tokens).saturating_mul(2) >= shared.len();
                let matched = if tokens.is_empty() && same_store {
                    DuplicateMatch::Likely
                } else if tokens.is_empty() || theirs.is_empty() {
                    DuplicateMatch::Possible
                } else if similar(&tokens, &theirs) {
                    DuplicateMatch::Likely
                } else {
                    return None;
                };
                Some((matched != DuplicateMatch::Likely, gap, std::cmp::Reverse(candidate.id), matched))
            })
            .min_by_key(|(possible, gap, newest, _)| (*possible, *gap, *newest));
        if let Some((_, _, std::cmp::Reverse(id), matched)) = best {
            out.push(Duplicate { row_index, matched, expense: read::expenses::get(conn, id)? });
        }
    }
    Ok(out)
}
