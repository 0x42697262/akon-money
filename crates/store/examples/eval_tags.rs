//! Local-only evaluation of the tag-suggestion core (decisions 47 to 49) against a database's own
//! history: each tagged expense, oldest first, is suggested from the expenses before it, and the
//! suggestion is compared with the tags actually saved. It prints aggregate numbers only, never a
//! note or a tag name, and opens the file read-only (a `.db` backup stays as it is).
//!
//! ```sh
//! cargo run --release -p store --example eval_tags -- path/to/backup.db [Asia/Manila] [usual|most-used|most-common-set]
//! ```
//!
//! The history grows in steps of [`STEP`] expenses (the index is rebuilt per step), so expenses of
//! one step do not see each other: the numbers are a little pessimistic. A note whose first part
//! is "Transfer", "Payment" or "Fee" is replayed as a scan would ask: the rest of the note is the
//! payee, and a "Fee" note is a fee row.

#![allow(clippy::unwrap_used, clippy::expect_used, clippy::disallowed_methods, clippy::indexing_slicing)]

use std::collections::BTreeMap;
use std::time::Instant;

use rusqlite::{params, Connection, OpenFlags};
use store::models::{PayeeTagMode, SuggestKind, SuggestQuery, SuggestReason, SuggestSource};
use store::read::tag_suggestions::TagIndex;

const STEP: usize = 50;
const TOP: usize = 3;
const DEFAULT_ZONE: &str = "Asia/Manila";
const SEPARATOR: &str = " · ";
const PAYEE_WORDS: &[&str] = &["transfer", "payment"];
const FEE_WORDS: &[&str] = &["fee"];

struct Past {
    id: i64,
    notes: String,
    spent_at: String,
    tags: Vec<i64>,
}

fn fail(message: &str) -> ! {
    eprintln!("{message}");
    std::process::exit(2);
}

fn history(conn: &Connection) -> Vec<Past> {
    let mut stmt = conn
        .prepare(
            "SELECT e.id, e.notes, e.spent_at, et.tag_id FROM expenses e
             JOIN expense_tags et ON et.expense_id = e.id ORDER BY e.id, et.rowid",
        )
        .unwrap();
    let mut rows = stmt.query([]).unwrap();
    let mut out: Vec<Past> = Vec::new();
    while let Some(row) = rows.next().unwrap() {
        let id: i64 = row.get(0).unwrap();
        let tag: i64 = row.get(3).unwrap();
        match out.last_mut() {
            Some(last) if last.id == id => last.tags.push(tag),
            _ => out.push(Past { id, notes: row.get(1).unwrap(), spent_at: row.get(2).unwrap(), tags: vec![tag] }),
        }
    }
    out.sort_by(|left, right| (left.spent_at.as_str(), left.id).cmp(&(right.spent_at.as_str(), right.id)));
    out
}

/// A scratch database with only what the index reads.
fn scratch(source: &Connection) -> Connection {
    let conn = Connection::open_in_memory().unwrap();
    conn.execute_batch(
        "CREATE TABLE expenses (id INTEGER PRIMARY KEY, notes TEXT NOT NULL, spent_at TEXT NOT NULL);
         CREATE TABLE expense_tags (expense_id INTEGER NOT NULL, tag_id INTEGER NOT NULL);
         CREATE TABLE tags (id INTEGER PRIMARY KEY, name TEXT NOT NULL);",
    )
    .unwrap();
    let mut stmt = source.prepare("SELECT id, name FROM tags").unwrap();
    let tags = stmt.query_map([], |row| Ok((row.get::<_, i64>(0)?, row.get::<_, String>(1)?))).unwrap();
    for tag in tags {
        let (id, name) = tag.unwrap();
        conn.execute("INSERT INTO tags (id, name) VALUES (?1, ?2)", params![id, name]).unwrap();
    }
    conn
}

fn add(conn: &Connection, past: &Past) {
    conn.execute(
        "INSERT INTO expenses (id, notes, spent_at) VALUES (?1, ?2, ?3)",
        params![past.id, past.notes, past.spent_at],
    )
    .unwrap();
    for tag in &past.tags {
        conn.execute("INSERT INTO expense_tags (expense_id, tag_id) VALUES (?1, ?2)", params![past.id, tag]).unwrap();
    }
}

/// The query a scan or the editor would send for this note.
fn query(notes: &str) -> (SuggestQuery, &'static str) {
    let (head, rest) = notes.split_once(SEPARATOR).unwrap_or((notes, ""));
    let head = head.trim().to_lowercase();
    let payee = (!rest.trim().is_empty()).then(|| rest.trim().to_string());
    if FEE_WORDS.contains(&head.as_str()) {
        return (
            SuggestQuery {
                note: notes.into(),
                payee,
                kind: SuggestKind::Fee,
                exclude_expense_id: None,
                source: SuggestSource::Scan,
            },
            "fee rows (scan)",
        );
    }
    if PAYEE_WORDS.contains(&head.as_str()) && payee.is_some() {
        return (
            SuggestQuery {
                note: notes.into(),
                payee,
                kind: SuggestKind::Item,
                exclude_expense_id: None,
                source: SuggestSource::Scan,
            },
            "payee rows (scan)",
        );
    }
    (
        SuggestQuery {
            note: notes.into(),
            payee: None,
            kind: SuggestKind::Item,
            exclude_expense_id: None,
            source: SuggestSource::Editor,
        },
        "typed notes (editor)",
    )
}

fn reason_name(reason: &SuggestReason) -> &'static str {
    match reason {
        SuggestReason::TagName => "tag name",
        SuggestReason::LearnedPayee { .. } => "learned payee",
        SuggestReason::LearnedPayeeFee { .. } => "learned payee fee",
        SuggestReason::SameItem { .. } => "same item",
        SuggestReason::Similar { .. } => "similar",
        SuggestReason::Store => "store",
        SuggestReason::Merged { .. } => "merged",
    }
}

#[derive(Default)]
struct Score {
    rows: usize,
    suggested: usize,
    top1: usize,
    top3: usize,
}

impl Score {
    fn add(&mut self, suggested: bool, top1: bool, top3: bool) {
        self.rows += 1;
        self.suggested += usize::from(suggested);
        self.top1 += usize::from(top1);
        self.top3 += usize::from(top3);
    }
}

fn percent(part: usize, whole: usize) -> String {
    if whole == 0 {
        return "–".into();
    }
    format!("{:.1}%", part as f64 * 100.0 / whole as f64)
}

fn print_row(label: &str, score: &Score) {
    println!(
        "| {label} | {} | {} | {} | {} |",
        score.rows,
        percent(score.suggested, score.rows),
        percent(score.top1, score.rows),
        percent(score.top3, score.rows)
    );
}

fn main() {
    let mut args = std::env::args().skip(1);
    let path = args.next().unwrap_or_else(|| fail("usage: eval_tags <database.db> [zone] [mode]"));
    let zone_id = args.next().unwrap_or_else(|| DEFAULT_ZONE.into());
    let zone = zone::DeviceZone::parse(&zone_id).unwrap_or_else(|| fail("unknown zone"));
    let mode = match args.next().as_deref() {
        None | Some("usual") => PayeeTagMode::UsualTags,
        Some("most-used") => PayeeTagMode::MostUsedTag,
        Some("most-common-set") => PayeeTagMode::MostCommonSet,
        Some(_) => fail("the mode is usual, most-used or most-common-set"),
    };
    let source = Connection::open_with_flags(&path, OpenFlags::SQLITE_OPEN_READ_ONLY)
        .unwrap_or_else(|_| fail("cannot open the database read-only"));
    let past = history(&source);
    let growing = scratch(&source);
    let mut all = Score::default();
    let mut by_kind: BTreeMap<&str, Score> = BTreeMap::new();
    let mut by_reason: BTreeMap<&str, Score> = BTreeMap::new();
    let mut build_time = std::time::Duration::ZERO;
    let mut suggest_time = std::time::Duration::ZERO;
    let mut builds = 0_u32;
    for chunk in past.chunks(STEP) {
        let started = Instant::now();
        let index = TagIndex::build(&growing).unwrap();
        build_time += started.elapsed();
        builds += 1;
        for expense in chunk.iter().filter(|expense| !expense.notes.trim().is_empty()) {
            let (wanted, kind) = query(&expense.notes);
            let started = Instant::now();
            let found = index.suggest(&wanted, None, &zone, mode);
            suggest_time += started.elapsed();
            let top1 = found.first().is_some_and(|first| expense.tags.contains(&first.tag_id));
            let top3 = found.iter().take(TOP).any(|found| expense.tags.contains(&found.tag_id));
            all.add(!found.is_empty(), top1, top3);
            by_kind.entry(kind).or_default().add(!found.is_empty(), top1, top3);
            let reason = found.first().map_or("no suggestion", |first| reason_name(&first.reason));
            by_reason.entry(reason).or_default().add(!found.is_empty(), top1, top3);
        }
        for expense in chunk {
            add(&growing, expense);
        }
    }
    println!("| rows | count | any suggestion | top-1 hit | top-3 hit |");
    println!("|---|---|---|---|---|");
    print_row("all tagged rows with a note", &all);
    for (kind, score) in &by_kind {
        print_row(kind, score);
    }
    println!();
    println!("| first reason | count | any suggestion | top-1 hit | top-3 hit |");
    println!("|---|---|---|---|---|");
    for (reason, score) in &by_reason {
        print_row(reason, score);
    }
    println!();
    let rows = u32::try_from(all.rows.max(1)).unwrap_or(u32::MAX);
    println!(
        "index builds: {builds}, mean {:?} (largest history {} expenses); mean suggestion {:?}",
        build_time / builds.max(1),
        past.len(),
        suggest_time / rows
    );
}
