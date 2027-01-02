//! The one tag-suggestion core (decisions 39 to 49): every entry path (the Scan review, the
//! manual editor) asks this function, with a row's note words, a scan's payee words and the row
//! kind, and gets ranked tags, each with a reason code.
//!
//! **Memory (decision 49):** derived from the tagged expense history, nothing else: no table, no
//! `app_state` key, no op. Notes carry the payee ("Payment · Meralco", "Fee · Meralco"), so sync
//! carries the memory with the expenses. [`TagIndex`] is built once in one pass; [`Cache`] keeps
//! it and rebuilds it only after a write to `expenses`, `expense_tags` or `tags` on this
//! connection (counted by TEMP triggers, which live in the connection only) or a commit from
//! another connection (`PRAGMA data_version`). Untagged expenses never count; the expense being
//! edited is left out.
//!
//! **Words.** A note splits into its parts at " · " ([`receipt::text`]); each part's tokens leave
//! out the [`GENERIC_WORDS`] (Transfer, Payment, Fee, Tax, Service charge…), so a generic word
//! never matches a past note (decision 40). A note with a fee or tax word or the phrase "service
//! charge", and every fee, tax or service row, is a **charge**: charges and items keep separate
//! memories, so a fee learns per payee ("MP2 fee → Bank Fees", decision 45) and never tags the
//! amount row. A charge gets exactly one tag.
//!
//! **Rules,** each adding its tags after the ones before (a tag keeps its first reason):
//! 1. **Learned payee:** the scan's payee is a part of past notes of the same class: their tags,
//!    most used first, the latest first on a tie, with the count.
//! 2. **Same item:** a part of the note is a part of a past note: the latest such expense's tags.
//! 3. **Tag name:** for an item, every word of a tag's name is a word of the payee or the note
//!    (whole words, any case, a plural "s", "es" or "ies" either way); for a charge, the one tag
//!    whose name says it: exactly "Fee"/"Fees", "Tax"/"VAT" or "Service Charge" first, then a name
//!    with that word (a service charge also takes a fee name), then the shortest, then the most
//!    used. `service` and `charge` alone never match.
//! 4. **Similar:** a part of a past note of the same class shares at least half of a part's words
//!    (Jaccard ≥ ½): the latest such expense's tags.
//! 5. **Store:** the receipt's store name is a part of a past note: the latest one's tags.
//!
//! **Merge (decision 67):** for an item, a tag named by the scan's **payee**, or in the editor by a
//! **whole note part** (the payee's stand-in: "zed", "Steam · Zed"), does not wait its turn: it
//! goes first, with its **companions** (the tags on more than half of the last [`USUAL_WINDOW`]
//! expenses carrying it, any note or none, once at least [`COMPANION_MIN_CARRIERS`] carry it) and
//! the payee's learned set (rule 1), at most [`MERGED_MAX`], each tag of the group with one
//! [`SuggestReason::Merged`] reason. A named tag with no companion and no learned tag to add keeps
//! rule 3 as it was. A receipt's item rows (no payee) and a word inside a longer part ("nova
//! snacks") never merge: their own history stays first. Charges never merge.

use std::cmp::Reverse;
use std::collections::{BinaryHeap, HashMap, HashSet};

use chrono::DateTime;
use receipt::note::{collapse, SEPARATOR};
use receipt::text::{as_set, key, parts, similar, tokens};
use rusqlite::Connection;
use zone::DeviceZone;

use crate::error::StoreError;
use crate::models::{PayeeTagMode, ReasonPart, SuggestKind, SuggestQuery, SuggestReason, SuggestSource, SuggestedTag};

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
/// Words of a fee: such a note is a charge, and a fee's tag name has one.
const FEE_WORDS: &[&str] = &["fee", "fees"];
/// Words of a tax.
const TAX_WORDS: &[&str] = &["tax", "taxes", "vat"];
/// `service` and `charge` count only together ("Service charge"), never alone ("Streaming Service").
const SERVICE_WORD: &str = "service";
const CHARGE_WORDS: &[&str] = &["charge", "charges"];
const PLURAL_S: &str = "s";
const PLURAL_ES: &str = "es";
const PLURAL_IES: &str = "ies";
const SINGULAR_Y: &str = "y";
const UTC_OFFSET_MINUTES: i32 = 0;

pub(crate) fn is_generic(token: &str) -> bool {
    GENERIC_WORDS.contains(&token)
}

/// Fee or tax words, or the phrase "service charge", in words in their printed order.
fn says_charge(ordered: &[String]) -> bool {
    ordered.iter().any(|token| FEE_WORDS.contains(&token.as_str()) || TAX_WORDS.contains(&token.as_str()))
        || says_service_charge(ordered)
}

fn says_service_charge(ordered: &[String]) -> bool {
    ordered.windows(2).any(|pair| match pair {
        [first, second] => first == SERVICE_WORD && CHARGE_WORDS.contains(&second.as_str()),
        _ => false,
    })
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
        charge |= says_charge(&found);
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

/// One part key's memory: the entries with a part of that key, latest first.
#[derive(Default)]
struct Memory {
    entries: Vec<usize>,
}

struct TagWords {
    id: i64,
    name: String,
    /// The name's words, sorted and without repeats.
    words: Vec<String>,
    /// The name's words in their printed order.
    ordered: Vec<String>,
    uses: u32,
}

/// What a fee, tax or service row looks for in tag names.
#[derive(Clone, Copy, PartialEq, Eq)]
enum ChargeKind {
    Fee,
    Tax,
    Service,
}

/// The suggestion index: one pass over the tagged expenses and the tags.
pub struct TagIndex {
    /// Latest first (by `spent_at`, then id).
    entries: Vec<Entry>,
    /// (charge, part key) → memory.
    memories: HashMap<(bool, String), Memory>,
    /// (charge, token) → entries with a part holding it, latest first.
    postings: HashMap<(bool, String), Vec<usize>>,
    tags: Vec<TagWords>,
    /// Tag id → the latest expenses carrying it (any note or none), at most one more than
    /// [`USUAL_WINDOW`] so one left out for an edit still leaves a full window: (expense id, its
    /// tags).
    carrying: HashMap<i64, Vec<(i64, Vec<i64>)>>,
}

/// When an expense happened, for "latest": its instant, or midnight UTC of its bare date.
pub(crate) fn recency(spent_at: &str) -> i64 {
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
        let ordered = name_words(&name);
        Ok(TagWords {
            id: row.get(0)?,
            words: as_set(&ordered),
            ordered,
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

fn bump(counts: &mut Vec<(i64, u32, usize)>, tag_id: i64, index: usize) {
    match counts.iter_mut().find(|(tag, _, _)| *tag == tag_id) {
        Some((_, count, _)) => *count = count.saturating_add(1),
        None => counts.push((tag_id, 1, index)),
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
            postings: HashMap::new(),
            tags: tag_words(conn)?,
            carrying: HashMap::new(),
        };
        for entry in raw {
            for tag_id in &entry.tag_ids {
                let window = index.carrying.entry(*tag_id).or_default();
                if window.len() <= USUAL_WINDOW {
                    window.push((entry.id, entry.tag_ids.clone()));
                }
            }
            let (found, charge) = split(&entry.notes);
            if found.is_empty() {
                continue;
            }
            let position = index.entries.len();
            let mut seen: HashSet<String> = HashSet::new();
            let mut keys: HashSet<&str> = HashSet::new();
            for part in &found {
                if keys.insert(part.key.as_str()) {
                    index.memories.entry((charge, part.key.clone())).or_default().entries.push(position);
                }
                for token in &part.tokens {
                    if seen.insert(token.clone()) {
                        index.postings.entry((charge, token.clone())).or_default().push(position);
                    }
                }
            }
            index.entries.push(Entry { id: entry.id, spent_at: entry.spent_at, tag_ids: entry.tag_ids, parts: found });
        }
        Ok(index)
    }

    /// The ranked tags for one query; `store` is the receipt's store name, `zone` dates the
    /// same-item reason.
    pub fn suggest(
        &self,
        query: &SuggestQuery,
        store: Option<&str>,
        zone: &DeviceZone,
        mode: PayeeTagMode,
    ) -> Vec<SuggestedTag> {
        let (note_parts, note_charge) = split(&query.note);
        let charge = query.kind != SuggestKind::Item || note_charge;
        let payee = query.payee.as_deref().map(collapse).filter(|payee| !payee.is_empty());
        let payee_key = payee.as_deref().map(name_key).filter(|found| !found.is_empty());
        let mut out = Ranked { exclude: query.exclude_expense_id, ..Ranked::default() };
        let scanned = payee.as_deref().zip(payee_key.as_deref());
        let learned = match (&payee, scanned) {
            (Some(_), None) => Vec::new(),
            _ => self.learned(out.exclude, charge, scanned, &note_parts, mode),
        };
        if !charge {
            let set = if mode == PayeeTagMode::MostUsedTag { learned.len().min(1) } else { learned.len() };
            let named = self.merge_named(&note_parts, payee.as_deref(), query.source);
            self.merged(&mut out, &named, learned.get(..set).unwrap_or_default());
        }
        let learned_count = learned.len();
        for (tag_id, reason) in learned {
            out.push(tag_id, reason, None);
        }
        for part in note_parts.iter().filter(|part| Some(&part.key) != payee_key.as_ref()) {
            self.same_item(&mut out, charge, part, zone);
        }
        if charge {
            self.charge_name(&mut out, charge_kind(query), &tokens(&query.note));
        } else {
            self.tag_names(&mut out, &note_parts, payee.as_deref());
        }
        self.similar(&mut out, charge, &note_parts);
        if let Some(store) = store {
            self.store(&mut out, store);
        }
        if charge {
            let set = if mode == PayeeTagMode::MostUsedTag { 0 } else { learned_count };
            out.tags.truncate(set.max(CHARGE_SUGGESTIONS));
        }
        out.tags
    }

    /// The entries of a memory, latest first, without the expense being edited.
    fn live<'a>(&'a self, memory: &'a Memory, exclude: Option<i64>) -> impl Iterator<Item = (usize, &'a Entry)> + 'a {
        memory
            .entries
            .iter()
            .filter_map(|position| self.entries.get(*position).map(|entry| (*position, entry)))
            .filter(move |(_, entry)| Some(entry.id) != exclude)
    }

    /// Rule 1 (decision 50): what the payee's history suggests in `mode`, in order. Without
    /// a scan's payee, a set mode takes the first part of the note with a memory of the class as
    /// the payee (the editor); the "most used tag only" mode keeps the 0.12.0 rule.
    fn learned(
        &self,
        exclude: Option<i64>,
        charge: bool,
        payee: Option<(&str, &str)>,
        note: &[Part],
        mode: PayeeTagMode,
    ) -> Vec<(i64, SuggestReason)> {
        let from_note = || {
            note.iter().find_map(|part| {
                self.memories.get(&(charge, part.key.clone())).map(|memory| (part.text.as_str(), memory))
            })
        };
        let found = match payee {
            Some((payee, payee_key)) => {
                self.memories.get(&(charge, payee_key.to_string())).map(|memory| (payee, memory))
            }
            None if mode == PayeeTagMode::MostUsedTag => None,
            None => from_note(),
        };
        let Some((payee, memory)) = found else { return Vec::new() };
        let entries: Vec<(usize, &[i64])> =
            self.live(memory, exclude).map(|(position, entry)| (position, entry.tag_ids.as_slice())).collect();
        let ranking = ranked_counts(entries.iter().copied());
        let (tags, count, set) = match mode {
            PayeeTagMode::MostUsedTag => {
                return ranking
                    .iter()
                    .map(|(tag_id, count, _)| (*tag_id, learned_reason(charge, payee, *count, false)))
                    .collect();
            }
            PayeeTagMode::UsualTags => usual_tags(&entries, &ranking),
            PayeeTagMode::MostCommonSet => most_common_set(&entries, &ranking),
        };
        tags.into_iter().map(|tag_id| (tag_id, learned_reason(charge, payee, count, set))).collect()
    }

    /// The tags a merge may start from (decision 67), in rule 3's order: named by the payee's
    /// words, or, in the editor, by a whole part of the note (each word of the part names a word of
    /// the tag and each word of the tag a word of the part).
    fn merge_named(&self, note: &[Part], payee: Option<&str>, source: SuggestSource) -> Vec<i64> {
        let payee_words: Vec<String> =
            payee.map(name_words).unwrap_or_default().into_iter().filter(|word| !is_generic(word)).collect();
        let whole = |tag: &TagWords| {
            source == SuggestSource::Editor
                && note.iter().any(|part| {
                    part.tokens.iter().all(|mine| tag.words.iter().any(|word| names(mine, word)))
                        && tag.words.iter().all(|word| part.tokens.iter().any(|mine| names(mine, word)))
                })
        };
        let by_payee = |tag: &TagWords| tag.words.iter().all(|word| payee_words.iter().any(|mine| names(mine, word)));
        self.named(note, payee).into_iter().filter(|tag| by_payee(tag) || whole(tag)).map(|tag| tag.id).collect()
    }

    /// Decision 67: the named tags, their companions, then the learned set's other tags, at most
    /// [`MERGED_MAX`], pushed with one merged reason; nothing when they add nothing to the names.
    fn merged(&self, out: &mut Ranked, named: &[i64], learned: &[(i64, SuggestReason)]) {
        if named.is_empty() {
            return;
        }
        let mut group = named.to_vec();
        let mut companions = Vec::new();
        for tag_id in named {
            for companion in self.companions(*tag_id, out.exclude) {
                if !group.contains(&companion) {
                    group.push(companion);
                    companions.push(companion);
                }
            }
        }
        for (tag_id, _) in learned {
            if !group.contains(tag_id) {
                group.push(*tag_id);
            }
        }
        group.truncate(MERGED_MAX);
        if group.len() <= named.len() {
            return;
        }
        let mut parts = vec![ReasonPart::TagName];
        let kept: Vec<String> =
            companions.iter().filter(|tag| group.contains(tag)).filter_map(|tag| self.tag_name(*tag)).collect();
        if !kept.is_empty() {
            parts.push(ReasonPart::Companions { tags: kept });
        }
        let learned_only = group.iter().any(|tag| !named.contains(tag) && !companions.contains(tag));
        if let Some((_, SuggestReason::LearnedPayee { payee, count, set })) = learned.first().filter(|_| learned_only) {
            parts.push(ReasonPart::LearnedPayee { payee: payee.clone(), count: *count, set: *set });
        }
        let reason = SuggestReason::Merged { parts };
        for tag_id in group {
            out.push(tag_id, reason.clone(), None);
        }
    }

    /// The tags on more than half of the last [`USUAL_WINDOW`] expenses carrying `tag_id`, the
    /// expense being edited left out: most used first, then the latest, then the id; none while
    /// fewer than [`COMPANION_MIN_CARRIERS`] expenses carry it.
    fn companions(&self, tag_id: i64, exclude: Option<i64>) -> Vec<i64> {
        let Some(carrying) = self.carrying.get(&tag_id) else { return Vec::new() };
        let window: Vec<(usize, &[i64])> = carrying
            .iter()
            .filter(|(id, _)| Some(*id) != exclude)
            .take(USUAL_WINDOW)
            .enumerate()
            .map(|(position, (_, tags))| (position, tags.as_slice()))
            .collect();
        let total = window.len();
        if total < COMPANION_MIN_CARRIERS {
            return Vec::new();
        }
        ranked_counts(window.into_iter())
            .into_iter()
            .filter(|(tag, count, _)| {
                *tag != tag_id && usize::try_from(*count).unwrap_or(usize::MAX).saturating_mul(USUAL_SHARE) > total
            })
            .map(|(tag, _, _)| tag)
            .collect()
    }

    fn tag_name(&self, tag_id: i64) -> Option<String> {
        self.tags.iter().find(|tag| tag.id == tag_id).map(|tag| tag.name.clone())
    }

    fn same_item(&self, out: &mut Ranked, charge: bool, part: &Part, zone: &DeviceZone) {
        let Some(memory) = self.memories.get(&(charge, part.key.clone())) else { return };
        let Some((_, entry)) = self.live(memory, out.exclude).next() else { return };
        let Some(date) = zone.local_date(&entry.spent_at) else { return };
        for tag_id in &entry.tag_ids {
            out.push(*tag_id, SuggestReason::SameItem { date }, Some(entry.id));
        }
    }

    /// Rule 3: the named tags, pushed.
    fn tag_names(&self, out: &mut Ranked, note: &[Part], payee: Option<&str>) {
        for tag in self.named(note, payee) {
            out.push(tag.id, SuggestReason::TagName, None);
        }
    }

    /// Tags whose every name word is a word of the payee or the note, the most specific first.
    fn named(&self, note: &[Part], payee: Option<&str>) -> Vec<&TagWords> {
        let mut words: Vec<String> = note.iter().flat_map(|part| part.tokens.iter().cloned()).collect();
        words.extend(payee.map(name_words).unwrap_or_default().into_iter().filter(|word| !is_generic(word)));
        let mut found: Vec<&TagWords> = self
            .tags
            .iter()
            .filter(|tag| !tag.words.is_empty())
            .filter(|tag| tag.words.iter().all(|word| words.iter().any(|mine| names(mine, word))))
            .collect();
        found.sort_by(|left, right| {
            right
                .words
                .len()
                .cmp(&left.words.len())
                .then_with(|| right.uses.cmp(&left.uses))
                .then_with(|| left.name.cmp(&right.name))
                .then_with(|| left.id.cmp(&right.id))
        });
        found
    }

    /// The one tag whose name says the charge: a name that is exactly the charge word first
    /// ("Fees", "Tax", "Service Charge"), then the shortest name, then the most used, then a name
    /// with the note's own word ("fee" for "Bank Fee" over "ATM Fees").
    fn charge_name(&self, out: &mut Ranked, kind: ChargeKind, note: &[String]) {
        let echoes = |tag: &TagWords| tag.ordered.iter().any(|word| note.contains(word));
        let best = self.tags.iter().filter_map(|tag| charge_tier(tag, kind).map(|tier| (tier, tag))).min_by(
            |(left_tier, left), (right_tier, right)| {
                left_tier
                    .cmp(right_tier)
                    .then_with(|| left.name.chars().count().cmp(&right.name.chars().count()))
                    .then_with(|| right.uses.cmp(&left.uses))
                    .then_with(|| echoes(right).cmp(&echoes(left)))
                    .then_with(|| left.name.cmp(&right.name))
                    .then_with(|| left.id.cmp(&right.id))
            },
        );
        if let Some((_, tag)) = best {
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
                let Some(entry) = self.entries.get(position).filter(|entry| Some(entry.id) != out.exclude) else {
                    continue;
                };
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
        let latest = |charge: bool| {
            self.memories.get(&(charge, store_key.clone())).and_then(|memory| self.live(memory, out.exclude).next())
        };
        let Some((_, entry)) =
            [latest(false), latest(true)].into_iter().flatten().min_by_key(|(position, _)| *position)
        else {
            return;
        };
        for tag_id in &entry.tag_ids {
            out.push(*tag_id, SuggestReason::Store, Some(entry.id));
        }
    }
}

/// A payee's usual tags come from its last this many tagged expenses (decision 50).
pub const USUAL_WINDOW: usize = 20;
/// A payee suggests at most this many usual tags (decision 50).
pub const USUAL_MAX: usize = 4;
/// A usual tag is on more than `1 / USUAL_SHARE` of the window.
const USUAL_SHARE: usize = 2;
/// A merged group holds at most this many tags (decision 67).
pub const MERGED_MAX: usize = 4;
/// A tag has companions only once at least this many expenses carry it: one or two expenses
/// say nothing about what usually goes with it.
pub const COMPANION_MIN_CARRIERS: usize = 3;

fn learned_reason(charge: bool, payee: &str, count: u32, set: bool) -> SuggestReason {
    let payee = payee.to_string();
    if charge {
        SuggestReason::LearnedPayeeFee { payee, count, set }
    } else {
        SuggestReason::LearnedPayee { payee, count, set }
    }
}

/// The tags of some entries (latest first) with their counts and latest positions, most used
/// first, the latest first on a tie, then the tag id (the 0.12.0 rule).
fn ranked_counts<'a>(entries: impl Iterator<Item = (usize, &'a [i64])>) -> Vec<(i64, u32, usize)> {
    let mut counts = Vec::new();
    for (position, tag_ids) in entries {
        for tag_id in tag_ids {
            bump(&mut counts, *tag_id, position);
        }
    }
    counts.sort_by_key(|(tag, count, latest)| (Reverse(*count), *latest, *tag));
    counts
}

/// A set of one tag is that tag, with its own count.
fn grouped(tags: Vec<i64>, count: u32) -> (Vec<i64>, u32, bool) {
    let set = tags.len() > 1;
    (tags, count, set)
}

/// Every tag on more than half of the last [`USUAL_WINDOW`] entries, at most [`USUAL_MAX`], most
/// used first, then the latest; none: the one most used tag of the whole history. A set's count is
/// its least used tag's count in the window: each tag was used at least that often, never 0.
fn usual_tags(entries: &[(usize, &[i64])], ranking: &[(i64, u32, usize)]) -> (Vec<i64>, u32, bool) {
    let window: Vec<(usize, &[i64])> = entries.iter().take(USUAL_WINDOW).copied().collect();
    let total = window.len();
    let usual: Vec<(i64, u32, usize)> = ranked_counts(window.iter().copied())
        .into_iter()
        .filter(|(_, count, _)| usize::try_from(*count).unwrap_or(usize::MAX).saturating_mul(USUAL_SHARE) > total)
        .take(USUAL_MAX)
        .collect();
    match usual.as_slice() {
        [] => ranking.first().map_or((Vec::new(), 0, false), |(tag, count, _)| (vec![*tag], *count, false)),
        [(tag, count, _)] => (vec![*tag], *count, false),
        _ => {
            let tags: Vec<i64> = usual.iter().map(|(tag, _, _)| *tag).collect();
            let least = usual.iter().map(|(_, count, _)| *count).min().unwrap_or(0);
            grouped(tags, least)
        }
    }
}

/// The exact tag set used most often, the latest on a tie; its tags in the payee's ranking order.
fn most_common_set(entries: &[(usize, &[i64])], ranking: &[(i64, u32, usize)]) -> (Vec<i64>, u32, bool) {
    let mut sets: Vec<(Vec<i64>, u32)> = Vec::new();
    for (_, tag_ids) in entries {
        let mut key = tag_ids.to_vec();
        key.sort_unstable();
        key.dedup();
        match sets.iter_mut().find(|(known, _)| *known == key) {
            Some((_, count)) => *count = count.saturating_add(1),
            None => sets.push((key, 1)),
        }
    }
    let Some((best, count)) = sets
        .into_iter()
        .enumerate()
        .min_by_key(|(first, (_, count))| (Reverse(*count), *first))
        .map(|(_, found)| found)
    else {
        return (Vec::new(), 0, false);
    };
    let tags: Vec<i64> = ranking.iter().map(|(tag, _, _)| *tag).filter(|tag| best.contains(tag)).collect();
    grouped(tags, count)
}

/// The tag set one item's history suggests in `mode` (decision 50, reused by "Usually next",
/// decision 58): `entries` are its tagged saves, latest first, each with its recency rank. "Most
/// used tag only" gives the one most used tag.
pub(crate) fn usual_set(entries: &[(usize, &[i64])], mode: PayeeTagMode) -> Vec<i64> {
    let ranking = ranked_counts(entries.iter().copied());
    match mode {
        PayeeTagMode::MostUsedTag => ranking.first().map(|(tag, _, _)| vec![*tag]).unwrap_or_default(),
        PayeeTagMode::UsualTags => usual_tags(entries, &ranking).0,
        PayeeTagMode::MostCommonSet => most_common_set(entries, &ranking).0,
    }
}

/// At most `limit` of a query's tags, but never part of a leading payee set (decision 50) or
/// merged group (decision 67): the tags with the first tag's reason.
pub fn limited(found: Vec<SuggestedTag>, limit: usize) -> Vec<SuggestedTag> {
    let leading = found.first().map(|first| &first.reason).filter(|reason| {
        matches!(
            reason,
            SuggestReason::LearnedPayee { set: true, .. }
                | SuggestReason::LearnedPayeeFee { set: true, .. }
                | SuggestReason::Merged { .. }
        )
    });
    let set = leading.map_or(0, |leading| found.iter().take_while(|found| &found.reason == leading).count());
    let keep = if limit == 0 { 0 } else { limit.max(set) };
    found.into_iter().take(keep).collect()
}

/// A fee, tax or service row suggests this many tags (decisions 45 and M1: one chip).
const CHARGE_SUGGESTIONS: usize = 1;
const EXACT_TIER: u8 = 0;
const NAMED_TIER: u8 = 1;
const FEE_EXACT_TIER: u8 = 2;
const FEE_NAMED_TIER: u8 = 3;

fn charge_kind(query: &SuggestQuery) -> ChargeKind {
    let ordered = tokens(&query.note);
    if query.kind == SuggestKind::Tax || ordered.iter().any(|token| TAX_WORDS.contains(&token.as_str())) {
        ChargeKind::Tax
    } else if query.kind == SuggestKind::Service || says_service_charge(&ordered) {
        ChargeKind::Service
    } else {
        ChargeKind::Fee
    }
}

fn is_exactly(ordered: &[String], words: &[&str]) -> bool {
    matches!(ordered, [only] if words.contains(&only.as_str()))
}

fn has_any(words: &[String], keys: &[&str]) -> bool {
    words.iter().any(|word| keys.iter().any(|key| names(word, key)))
}

/// How well a tag's name says the charge (lower is better); `None` when it does not.
fn charge_tier(tag: &TagWords, kind: ChargeKind) -> Option<u8> {
    let ordered = tag.ordered.as_slice();
    let (exact, named) = match kind {
        ChargeKind::Fee => (is_exactly(ordered, FEE_WORDS), has_any(ordered, FEE_WORDS)),
        ChargeKind::Tax => (is_exactly(ordered, TAX_WORDS), has_any(ordered, TAX_WORDS)),
        ChargeKind::Service => {
            let phrase = says_service_charge(ordered);
            let only =
                matches!(ordered, [first, second] if first == SERVICE_WORD && CHARGE_WORDS.contains(&second.as_str()));
            (only, phrase)
        }
    };
    if exact {
        Some(EXACT_TIER)
    } else if named {
        Some(NAMED_TIER)
    } else if kind == ChargeKind::Service && is_exactly(ordered, FEE_WORDS) {
        Some(FEE_EXACT_TIER)
    } else if kind == ChargeKind::Service && has_any(ordered, FEE_WORDS) {
        Some(FEE_NAMED_TIER)
    } else {
        None
    }
}

/// Suggested tags in rank order, each tag once with its first reason.
#[derive(Default)]
struct Ranked {
    tags: Vec<SuggestedTag>,
    seen: HashSet<i64>,
    /// The expense being edited: never a source.
    exclude: Option<i64>,
}

impl Ranked {
    fn push(&mut self, tag_id: i64, reason: SuggestReason, expense_id: Option<i64>) {
        if self.seen.insert(tag_id) {
            self.tags.push(SuggestedTag { tag_id, reason, expense_id });
        }
    }
}

/// What changed the expenses and tags: the index is current while it stays the same.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) struct Stamp {
    /// This connection's writes to `expenses`, `expense_tags` and `tags`, counted by TEMP
    /// triggers (connection-only: not in the file, a backup or sync).
    writes: i64,
    /// Another connection's commits.
    data_version: i64,
}

const STAMP_TABLE: &str = "akon_tag_index_writes";
/// The counter's one row, written only by the triggers: creating the counter writes no row, so a
/// suggestion never moves `total_changes()` (the sign-in check in `ffi::sync::client` reads it).
const STAMP_ROW: i64 = 1;
const STAMP_TRIGGER_PREFIX: &str = "akon_tag_index_";
const STAMPED_TABLES: [&str; 3] = ["expenses", "expense_tags", "tags"];
const STAMPED_EVENTS: [&str; 3] = ["INSERT", "UPDATE", "DELETE"];
const STAMP_TRIGGERS: i64 = 9;

/// Creates the TEMP counter and triggers when missing; true when it had to.
fn ensure_stamp(conn: &Connection) -> Result<bool, StoreError> {
    let present: i64 = conn.query_row(
        "SELECT count(*) FROM sqlite_temp_master WHERE type = 'trigger' AND name LIKE ?1 || '%'",
        [STAMP_TRIGGER_PREFIX],
        |row| row.get(0),
    )?;
    if present == STAMP_TRIGGERS {
        return Ok(false);
    }
    let mut sql =
        format!("CREATE TEMP TABLE IF NOT EXISTS {STAMP_TABLE} (id INTEGER PRIMARY KEY, writes INTEGER NOT NULL);");
    for table in STAMPED_TABLES {
        for event in STAMPED_EVENTS {
            let name = format!("{STAMP_TRIGGER_PREFIX}{table}_{}", event.to_lowercase());
            sql.push_str(&format!(
                "CREATE TEMP TRIGGER IF NOT EXISTS {name} AFTER {event} ON main.{table}
                 BEGIN INSERT INTO {STAMP_TABLE} (id, writes) VALUES ({STAMP_ROW}, 1)
                 ON CONFLICT (id) DO UPDATE SET writes = writes + 1; END;"
            ));
        }
    }
    conn.execute_batch(&sql)?;
    Ok(true)
}

/// The current stamp, or `None` when the counter had to be (re)created (the index is stale).
pub(crate) fn stamp(conn: &Connection) -> Result<Option<Stamp>, StoreError> {
    let created = ensure_stamp(conn)?;
    let writes: i64 =
        conn.query_row(&format!("SELECT coalesce(max(writes), 0) FROM {STAMP_TABLE}"), [], |row| row.get(0))?;
    let data_version: i64 = conn.query_row("PRAGMA data_version", [], |row| row.get(0))?;
    Ok((!created).then_some(Stamp { writes, data_version }))
}

/// The index kept between suggestions (one per connection): rebuilt only after a write.
#[derive(Default)]
pub struct Cache {
    built: Option<(Stamp, TagIndex)>,
    builds: u64,
}

impl Cache {
    /// The ranked tags for each query, from the kept index or a fresh one after a write.
    pub fn suggest(
        &mut self,
        conn: &Connection,
        queries: &[SuggestQuery],
        store: Option<&str>,
        zone: &DeviceZone,
        mode: PayeeTagMode,
    ) -> Result<Vec<Vec<SuggestedTag>>, StoreError> {
        let now = stamp(conn)?;
        let index = match (self.built.take(), now) {
            (Some((then, index)), Some(now)) if then == now => index,
            _ => {
                self.builds = self.builds.saturating_add(1);
                TagIndex::build(conn)?
            }
        };
        let out = queries.iter().map(|query| index.suggest(query, store, zone, mode)).collect();
        self.built = match now {
            Some(now) => Some((now, index)),
            None => Some((stamp(conn)?.ok_or(StoreError::Corrupt)?, index)),
        };
        Ok(out)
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

/// The ranked tags for each query from a freshly built index.
pub fn suggest(
    conn: &Connection,
    queries: &[SuggestQuery],
    store: Option<&str>,
    zone: &DeviceZone,
    mode: PayeeTagMode,
) -> Result<Vec<Vec<SuggestedTag>>, StoreError> {
    let index = TagIndex::build(conn)?;
    Ok(queries.iter().map(|query| index.suggest(query, store, zone, mode)).collect())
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
