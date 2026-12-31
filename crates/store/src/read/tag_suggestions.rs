//! The one tag-suggestion core (decisions 39 to 49): every entry path (the Scan review, the
//! manual editor) asks this function, with a row's note words, a scan's payee words and the row
//! kind, and gets ranked tags, each with a reason code.
//!
//! **Memory (decision 49):** derived from the tagged expense history, nothing else: no table, no
//! `app_state` key, no op. Notes carry the payee ("Payment · Meralco", "Fee · Meralco"), so sync
//! carries the memory with the expenses. [`TagIndex`] is built once in one pass; [`Cache`] keeps
//! it and rebuilds it when the connection has written anything since (its change counter or the
//! database's data version moved). Untagged expenses never count.
//!
//! **Words.** A note splits into its parts at " · " ([`receipt::text`]); each part's tokens leave
//! out the [`GENERIC_WORDS`] (Transfer, Payment, Fee, Tax, Service charge…), so a generic word
//! never matches a past note (decision 40). A note with a fee, tax or service word, and every
//! fee, tax or service row, is a **charge**: charges and items keep separate memories, so a fee
//! learns per payee ("MP2 fee → Bank Fees", decision 45) and never tags the amount row.
//!
//! **Rules,** each adding its tags after the ones before (a tag keeps its first reason):
//! 1. **Learned payee:** the scan's payee is a part of past notes of the same class: their tags,
//!    most used first, the latest first on a tie, with the count.
//! 2. **Same item:** a part of the note is a part of a past note: the latest such expense's tags.
//! 3. **Tag name:** for an item, every word of a tag's name is a word of the payee or the note
//!    (whole words, any case, a plural "s", "es" or "ies" either way); for a charge, the tag's name
//!    has a fee word (a tax word for a tax), the plainest name first.
//! 4. **Similar:** a part of a past note of the same class shares at least half of a part's words
//!    (Jaccard ≥ ½): the latest such expense's tags.
//! 5. **Store:** the receipt's store name is a part of a past note: the latest one's tags.

use std::cmp::Reverse;
use std::collections::{BinaryHeap, HashMap, HashSet};

use chrono::DateTime;
use receipt::note::{collapse, SEPARATOR};
use receipt::text::{as_set, key, parts, similar, tokens};
use rusqlite::Connection;
use zone::DeviceZone;

use crate::error::StoreError;
use crate::models::{SuggestKind, SuggestQuery, SuggestReason, SuggestedTag};

/// Words that say what kind of money moved, not to whom or for what: never matched against past
/// notes (decision 40).
pub const GENERIC_WORDS: &[&str] = &[
    "transfer",
    "transfers",
    "transferred",
    "payment",
    "payments",
    "fee",
    "fees",
    "tax",
    "taxes",
    "vat",
    "service",
    "charge",
    "charges",
];
/// Words of a fee or service charge: such a note is a charge, and a fee's tag name has one.
const FEE_WORDS: &[&str] = &["fee", "fees", "service", "charge", "charges"];
/// Words of a tax.
const TAX_WORDS: &[&str] = &["tax", "taxes", "vat"];
const PLURAL_S: &str = "s";
const PLURAL_ES: &str = "es";
const PLURAL_IES: &str = "ies";
const SINGULAR_Y: &str = "y";
const UTC_OFFSET_MINUTES: i32 = 0;

fn is_generic(token: &str) -> bool {
    GENERIC_WORDS.contains(&token)
}

fn is_charge_word(token: &str) -> bool {
    FEE_WORDS.contains(&token) || TAX_WORDS.contains(&token)
}

struct Part {
    key: String,
    tokens: Vec<String>,
    text: String,
}

/// The parts of a note without generic words, and whether it is a charge.
fn split(note: &str) -> (Vec<Part>, bool) {
    let mut charge = false;
    let mut out = Vec::new();
    for raw in note.split(SEPARATOR) {
        let Some(found) = parts(raw).into_iter().next() else { continue };
        charge |= found.iter().any(|token| is_charge_word(token));
        let subject: Vec<String> = found.into_iter().filter(|token| !is_generic(token)).collect();
        if !subject.is_empty() {
            out.push(Part { key: key(&subject), tokens: as_set(&subject), text: collapse(raw) });
        }
    }
    (out, charge)
}

/// The exact-match key of a name (a payee or a store) without generic words.
fn name_key(name: &str) -> String {
    let words: Vec<String> = tokens(name).into_iter().filter(|token| !is_generic(token)).collect();
    key(&words)
}

struct Entry {
    id: i64,
    spent_at: String,
    tag_ids: Vec<i64>,
    parts: Vec<Part>,
}

/// One part key's memory: the latest expense and how often each tag was used.
#[derive(Default)]
struct Memory {
    latest: usize,
    /// Tag, count and the latest entry that used it.
    counts: Vec<(i64, u32, usize)>,
}

struct TagWords {
    id: i64,
    name: String,
    words: Vec<String>,
    uses: u32,
}

/// The suggestion index: one pass over the tagged expenses and the tags.
pub struct TagIndex {
    /// Latest first (by `spent_at`, then id).
    entries: Vec<Entry>,
    /// (charge, part key) → memory.
    memories: HashMap<(bool, String), Memory>,
    /// Part key → the latest entry of any class (the store rule).
    latest_by_key: HashMap<String, usize>,
    /// (charge, token) → entries with a part holding it, latest first.
    postings: HashMap<(bool, String), Vec<usize>>,
    tags: Vec<TagWords>,
}

/// When an expense happened, for "latest": its instant, or midnight UTC of its bare date.
fn recency(spent_at: &str) -> i64 {
    let instant = DateTime::parse_from_rfc3339(spent_at.trim()).ok().map(|moment| moment.timestamp());
    let dated = || {
        let utc = DeviceZone::from_offset_minutes(UTC_OFFSET_MINUTES)?;
        Some(utc.local_date(spent_at)?.and_hms_opt(0, 0, 0)?.and_utc().timestamp())
    };
    instant.or_else(dated).unwrap_or(i64::MIN)
}

struct Raw {
    id: i64,
    notes: String,
    spent_at: String,
    tag_ids: Vec<i64>,
}

fn tagged(conn: &Connection) -> Result<Vec<Raw>, StoreError> {
    let mut stmt = conn.prepare(
        "SELECT e.id, e.notes, e.spent_at, et.tag_id
         FROM expenses e JOIN expense_tags et ON et.expense_id = e.id
         WHERE trim(e.notes) != ''
         ORDER BY e.id, et.rowid",
    )?;
    let mut rows = stmt.query([])?;
    let mut out: Vec<Raw> = Vec::new();
    while let Some(row) = rows.next()? {
        let id: i64 = row.get(0)?;
        let tag_id: i64 = row.get(3)?;
        if let Some(last) = out.last_mut().filter(|last| last.id == id) {
            last.tag_ids.push(tag_id);
            continue;
        }
        out.push(Raw { id, notes: row.get(1)?, spent_at: row.get(2)?, tag_ids: vec![tag_id] });
    }
    Ok(out)
}

fn tag_words(conn: &Connection) -> Result<Vec<TagWords>, StoreError> {
    let mut stmt = conn.prepare(
        "SELECT t.id, t.name, COUNT(et.expense_id) FROM tags t LEFT JOIN expense_tags et ON et.tag_id = t.id
         GROUP BY t.id ORDER BY t.id",
    )?;
    let rows = stmt.query_map([], |row| {
        let name: String = row.get(1)?;
        let uses: i64 = row.get(2)?;
        Ok(TagWords {
            id: row.get(0)?,
            words: as_set(&name_words(&name)),
            name,
            uses: u32::try_from(uses).unwrap_or(u32::MAX),
        })
    })?;
    Ok(rows.collect::<rusqlite::Result<Vec<_>>>()?)
}

/// The words of a tag name or a note for name matching: lowercase letters and digits, two
/// characters at least, no number alone.
fn name_words(text: &str) -> Vec<String> {
    tokens(text)
}

/// A word names a key word: the same, or one is the other's plural ("snack"/"snacks",
/// "box"/"boxes", "grocery"/"groceries").
fn names(word: &str, key: &str) -> bool {
    let plural = |single: &str, many: &str| {
        many.strip_suffix(PLURAL_S) == Some(single)
            || many.strip_suffix(PLURAL_ES) == Some(single)
            || many
                .strip_suffix(PLURAL_IES)
                .zip(single.strip_suffix(SINGULAR_Y))
                .is_some_and(|(stem, root)| stem == root)
    };
    word == key || plural(word, key) || plural(key, word)
}

fn bump(memory: &mut Memory, tag_id: i64, index: usize) {
    match memory.counts.iter_mut().find(|(tag, _, _)| *tag == tag_id) {
        Some((_, count, _)) => *count = count.saturating_add(1),
        None => memory.counts.push((tag_id, 1, index)),
    }
}

impl TagIndex {
    /// Builds the index from the tagged expenses and the tags.
    pub fn build(conn: &Connection) -> Result<Self, StoreError> {
        let mut raw = tagged(conn)?;
        raw.sort_by_key(|entry| Reverse((recency(&entry.spent_at), entry.id)));
        let mut index = Self {
            entries: Vec::with_capacity(raw.len()),
            memories: HashMap::new(),
            latest_by_key: HashMap::new(),
            postings: HashMap::new(),
            tags: tag_words(conn)?,
        };
        for entry in raw {
            let (found, charge) = split(&entry.notes);
            if found.is_empty() {
                continue;
            }
            let position = index.entries.len();
            let mut seen: HashSet<String> = HashSet::new();
            let mut keys: HashSet<&str> = HashSet::new();
            for part in &found {
                if keys.insert(part.key.as_str()) {
                    let memory = index
                        .memories
                        .entry((charge, part.key.clone()))
                        .or_insert_with(|| Memory { latest: position, counts: Vec::new() });
                    for tag_id in &entry.tag_ids {
                        bump(memory, *tag_id, position);
                    }
                    index.latest_by_key.entry(part.key.clone()).or_insert(position);
                }
                for token in &part.tokens {
                    if seen.insert(token.clone()) {
                        index.postings.entry((charge, token.clone())).or_default().push(position);
                    }
                }
            }
            index.entries.push(Entry { id: entry.id, spent_at: entry.spent_at, tag_ids: entry.tag_ids, parts: found });
        }
        for memory in index.memories.values_mut() {
            memory.counts.sort_by_key(|(tag, count, latest)| (Reverse(*count), *latest, *tag));
        }
        Ok(index)
    }

    /// The ranked tags for one query; `store` is the receipt's store name, `zone` dates the
    /// same-item reason.
    pub fn suggest(&self, query: &SuggestQuery, store: Option<&str>, zone: &DeviceZone) -> Vec<SuggestedTag> {
        let (note_parts, note_charge) = split(&query.note);
        let charge = query.kind != SuggestKind::Item || note_charge;
        let payee = query.payee.as_deref().map(collapse).filter(|payee| !payee.is_empty());
        let payee_key = payee.as_deref().map(name_key).filter(|found| !found.is_empty());
        let mut out = Ranked::default();
        if let (Some(payee), Some(payee_key)) = (&payee, &payee_key) {
            self.learned(&mut out, charge, payee, payee_key);
        }
        for part in note_parts.iter().filter(|part| Some(&part.key) != payee_key.as_ref()) {
            self.same_item(&mut out, charge, part, zone);
        }
        self.tag_names(&mut out, query, charge, &note_parts, payee.as_deref());
        self.similar(&mut out, charge, &note_parts);
        if let Some(store) = store {
            self.store(&mut out, store);
        }
        out.tags
    }

    fn learned(&self, out: &mut Ranked, charge: bool, payee: &str, payee_key: &str) {
        let Some(memory) = self.memories.get(&(charge, payee_key.to_string())) else { return };
        for (tag_id, count, _) in &memory.counts {
            let payee = payee.to_string();
            let count = *count;
            let reason = if charge {
                SuggestReason::LearnedPayeeFee { payee, count }
            } else {
                SuggestReason::LearnedPayee { payee, count }
            };
            out.push(*tag_id, reason, None);
        }
    }

    fn same_item(&self, out: &mut Ranked, charge: bool, part: &Part, zone: &DeviceZone) {
        let Some(memory) = self.memories.get(&(charge, part.key.clone())) else { return };
        let Some(entry) = self.entries.get(memory.latest) else { return };
        let Some(date) = zone.local_date(&entry.spent_at) else { return };
        for tag_id in &entry.tag_ids {
            out.push(*tag_id, SuggestReason::SameItem { date }, Some(entry.id));
        }
    }

    fn tag_names(&self, out: &mut Ranked, query: &SuggestQuery, charge: bool, note: &[Part], payee: Option<&str>) {
        let mut found: Vec<(&TagWords, (usize, Reverse<u32>))> = if charge {
            let taxed = query.kind == SuggestKind::Tax
                || note.iter().flat_map(|part| part.tokens.iter()).any(|token| TAX_WORDS.contains(&token.as_str()))
                || name_words(&query.note).iter().any(|token| TAX_WORDS.contains(&token.as_str()));
            let wanted = if taxed { TAX_WORDS } else { FEE_WORDS };
            self.tags
                .iter()
                .filter(|tag| tag.words.iter().any(|word| wanted.iter().any(|key| names(word, key))))
                .map(|tag| (tag, (tag.words.len(), Reverse(tag.uses))))
                .collect()
        } else {
            let mut words: Vec<String> = note.iter().flat_map(|part| part.tokens.iter().cloned()).collect();
            words.extend(payee.map(name_words).unwrap_or_default().into_iter().filter(|word| !is_generic(word)));
            self.tags
                .iter()
                .filter(|tag| !tag.words.is_empty())
                .filter(|tag| tag.words.iter().all(|word| words.iter().any(|mine| names(mine, word))))
                .map(|tag| (tag, (usize::MAX.saturating_sub(tag.words.len()), Reverse(tag.uses))))
                .collect()
        };
        found.sort_by(|(left, left_rank), (right, right_rank)| {
            left_rank.cmp(right_rank).then_with(|| left.name.cmp(&right.name)).then_with(|| left.id.cmp(&right.id))
        });
        for (tag, _) in found {
            out.push(tag.id, SuggestReason::TagName, None);
        }
    }

    /// The latest entry of the class with a part similar to one of the note's parts.
    fn similar(&self, out: &mut Ranked, charge: bool, note: &[Part]) {
        for part in note {
            let lists: Vec<&Vec<usize>> =
                part.tokens.iter().filter_map(|token| self.postings.get(&(charge, token.clone()))).collect();
            let mut heap: BinaryHeap<Reverse<(usize, usize, usize)>> = lists
                .iter()
                .enumerate()
                .filter_map(|(list, entries)| entries.first().map(|first| Reverse((*first, list, 0))))
                .collect();
            let mut last = None;
            while let Some(Reverse((position, list, at))) = heap.pop() {
                let next = at.saturating_add(1);
                if let Some(following) = lists.get(list).and_then(|entries| entries.get(next)) {
                    heap.push(Reverse((*following, list, next)));
                }
                if last == Some(position) {
                    continue;
                }
                last = Some(position);
                let Some(entry) = self.entries.get(position) else { continue };
                if let Some(close) = entry.parts.iter().find(|past| similar(&part.tokens, &past.tokens)) {
                    for tag_id in &entry.tag_ids {
                        out.push(*tag_id, SuggestReason::Similar { note: close.text.clone() }, Some(entry.id));
                    }
                    return;
                }
            }
        }
    }

    fn store(&self, out: &mut Ranked, store: &str) {
        let store_key = name_key(store);
        if store_key.is_empty() {
            return;
        }
        let Some(entry) = self.latest_by_key.get(&store_key).and_then(|position| self.entries.get(*position)) else {
            return;
        };
        for tag_id in &entry.tag_ids {
            out.push(*tag_id, SuggestReason::Store, Some(entry.id));
        }
    }
}

/// Suggested tags in rank order, each tag once with its first reason.
#[derive(Default)]
struct Ranked {
    tags: Vec<SuggestedTag>,
    seen: HashSet<i64>,
}

impl Ranked {
    fn push(&mut self, tag_id: i64, reason: SuggestReason, expense_id: Option<i64>) {
        if self.seen.insert(tag_id) {
            self.tags.push(SuggestedTag { tag_id, reason, expense_id });
        }
    }
}

/// What the connection has written: the index is current while it stays the same.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
struct Stamp {
    changes: u64,
    data_version: i64,
}

fn stamp(conn: &Connection) -> Result<Stamp, StoreError> {
    let data_version: i64 = conn.query_row("PRAGMA data_version", [], |row| row.get(0))?;
    Ok(Stamp { changes: conn.total_changes(), data_version })
}

/// The index kept between suggestions (one per connection): rebuilt only after a write.
#[derive(Default)]
pub struct Cache {
    built: Option<(Stamp, TagIndex)>,
}

impl Cache {
    /// The ranked tags for each query, from the kept index or a fresh one after a write.
    pub fn suggest(
        &mut self,
        conn: &Connection,
        queries: &[SuggestQuery],
        store: Option<&str>,
        zone: &DeviceZone,
    ) -> Result<Vec<Vec<SuggestedTag>>, StoreError> {
        let now = stamp(conn)?;
        let index = match self.built.take() {
            Some((then, index)) if then == now => index,
            _ => TagIndex::build(conn)?,
        };
        let out = queries.iter().map(|query| index.suggest(query, store, zone)).collect();
        self.built = Some((now, index));
        Ok(out)
    }

    /// Forgets the index (after the database file is replaced under the connection).
    pub fn clear(&mut self) {
        self.built = None;
    }
}

/// The ranked tags for each query from a freshly built index.
pub fn suggest(
    conn: &Connection,
    queries: &[SuggestQuery],
    store: Option<&str>,
    zone: &DeviceZone,
) -> Result<Vec<Vec<SuggestedTag>>, StoreError> {
    let index = TagIndex::build(conn)?;
    Ok(queries.iter().map(|query| index.suggest(query, store, zone)).collect())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn plurals_name_either_way() {
        assert!(names("snack", "snacks") && names("snacks", "snack"));
        assert!(names("grocery", "groceries") && names("boxes", "box"));
        assert!(!names("mp", "mp2") && !names("fee", "free"));
    }

    #[test]
    fn generic_words_leave_the_note_and_mark_charges() {
        let (found, charge) = split("Fee · Pag-IBIG MP2");
        assert!(charge);
        assert_eq!(found.iter().map(|part| part.key.as_str()).collect::<Vec<_>>(), ["pag ibig mp2"]);
        let (found, charge) = split("Transfer");
        assert!(found.is_empty() && !charge);
    }
}
