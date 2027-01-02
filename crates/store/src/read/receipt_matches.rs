//! Receipt import against the expense history (ADR 0032): the duplicate check. Tag suggestions
//! moved to the one core every entry path uses (`read::tag_suggestions`, decision 48).
//!
//! Notes are compared as tokens ([`receipt::text`]): a note splits into parts at " · ", quantity
//! parts ("2 × ₱195") are left out, and each part becomes lowercase letter-and-digit tokens without
//! numbers, one-letter tokens or unit words.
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

use std::collections::HashMap;

use chrono::NaiveDate;
use receipt::note::SEPARATOR;
use receipt::text::{shared as shared_count, similar, token_set};
use rusqlite::Connection;
use zone::DeviceZone;

use crate::error::{ErrorCode, StoreError};
use crate::models::{BatchDuplicate, Duplicate, DuplicateMatch, DuplicateQuery};
use crate::read;

/// A duplicate's date may be this many days before or after the row's.
const DUPLICATE_WINDOW_DAYS: i64 = 1;

struct Candidate {
    id: i64,
    tokens: Vec<String>,
    date: Option<NaiveDate>,
}

/// The words of a note that are not the store's ("note for every row").
fn item_words(tokens: &[String], shared: &[String]) -> Vec<String> {
    tokens.iter().filter(|token| !shared.contains(token)).cloned().collect()
}

/// How a row's item words (`tokens`, without its store's words `shared`) match a candidate's
/// note tokens, or `None` when the item words differ.
fn match_of(tokens: &[String], shared: &[String], candidate: &[String]) -> Option<DuplicateMatch> {
    let theirs = item_words(candidate, shared);
    let same_store = !shared.is_empty() && shared_count(shared, candidate).saturating_mul(2) >= shared.len();
    if tokens.is_empty() && same_store {
        Some(DuplicateMatch::Likely)
    } else if tokens.is_empty() || theirs.is_empty() {
        Some(DuplicateMatch::Possible)
    } else if similar(tokens, &theirs) {
        Some(DuplicateMatch::Likely)
    } else {
        None
    }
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
                let matched = match_of(&tokens, &shared, &candidate.tokens)?;
                Some((matched != DuplicateMatch::Likely, gap, std::cmp::Reverse(candidate.id), matched))
            })
            .min_by_key(|(possible, gap, newest, _)| (*possible, *gap, *newest));
        if let Some((_, _, std::cmp::Reverse(id), matched)) = best {
            out.push(Duplicate { row_index, matched, expense: read::expenses::get(conn, id)? });
        }
    }
    Ok(out)
}

/// The rows of a batch of photos that look like a row of an EARLIER photo of the same batch
/// (`photos[i]` is row i's photo; the same rule as [`duplicates`], the earlier row taking the place
/// of a saved expense), each with that earlier row, in row order. Only an earlier row that will be
/// saved (`candidates[i]`, checked and not skipped) is matched, so a flag never points at a copy
/// that is not kept. `main` is the main currency.
pub fn within_batch(
    rows: &[DuplicateQuery],
    photos: &[u32],
    candidates: &[bool],
    main: &str,
    zone: &DeviceZone,
) -> Result<Vec<BatchDuplicate>, StoreError> {
    struct Seen {
        photo: u32,
        code: String,
        amount: u64,
        date: NaiveDate,
        tokens: Vec<String>,
    }
    let mut seen = Vec::new();
    for (row, photo) in rows.iter().zip(photos) {
        let date = zone.local_date(&row.spent_at).ok_or(StoreError::Validation(ErrorCode::DateInvalid))?;
        let saved_as = match row.shared_note.as_deref().map(str::trim).filter(|shared| !shared.is_empty()) {
            Some(shared) => format!("{shared}{SEPARATOR}{}", row.note),
            None => row.note.clone(),
        };
        seen.push(Seen {
            photo: *photo,
            code: row.currency_code.as_deref().unwrap_or(main).to_string(),
            amount: row.amount_minor,
            date,
            tokens: token_set(&saved_as),
        });
    }
    let mut out = Vec::new();
    for (row_index, (row, mine)) in rows.iter().zip(&seen).enumerate() {
        let shared = row.shared_note.as_deref().map(token_set).unwrap_or_default();
        let tokens = item_words(&token_set(&row.note), &shared);
        let best = seen
            .iter()
            .enumerate()
            .filter(|(index, other)| {
                candidates.get(*index).copied().unwrap_or(false)
                    && other.photo < mine.photo
                    && other.code == mine.code
                    && other.amount == mine.amount
            })
            .filter_map(|(index, other)| {
                let gap = other.date.signed_duration_since(mine.date).num_days().checked_abs()?;
                if gap > DUPLICATE_WINDOW_DAYS {
                    return None;
                }
                let matched = match_of(&tokens, &shared, &other.tokens)?;
                Some((matched != DuplicateMatch::Likely, gap, std::cmp::Reverse(index), matched))
            })
            .min_by_key(|(possible, gap, latest, _)| (*possible, *gap, *latest));
        if let Some((_, _, std::cmp::Reverse(earlier_row), matched)) = best {
            out.push(BatchDuplicate { row_index, matched, earlier_row });
        }
    }
    Ok(out)
}
