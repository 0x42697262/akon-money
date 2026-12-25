//! Timing note for phase 2 (`docs/sync-protocol.md` §8, the 10,000-expense check): migration of a
//! v7 database to v8, write overhead with and without capture, the sign-up register fill, a pulled
//! page and a snapshot. Run with `cargo run --release -p store --example sync_bench`.

#![allow(clippy::unwrap_used, clippy::expect_used, clippy::disallowed_methods)]

use std::path::PathBuf;
use std::time::Instant;

use chrono::{DateTime, Utc};
use store::models::NewExpense;

const EXPENSES: i64 = 10_000;
const WRITES: usize = 1_000;
const FIXED_NOW: &str = "2026-11-14T03:04:05+00:00";

fn scratch() -> PathBuf {
    let dir = std::env::temp_dir().join(format!("akon_sync_bench_{}", std::process::id()));
    if dir.exists() {
        std::fs::remove_dir_all(&dir).unwrap();
    }
    std::fs::create_dir_all(&dir).unwrap();
    dir
}

fn expense(index: usize) -> NewExpense {
    NewExpense {
        amount_minor: 100 + index as u64,
        notes: format!("bench {index}"),
        spent_at: "2026-07-07T12:00:00+08:00".into(),
        tag_ids: vec![0, 3],
        ..Default::default()
    }
}

fn timed<T>(label: &str, work: impl FnOnce() -> T) -> T {
    let started = Instant::now();
    let value = work();
    println!("{label}: {:.1} ms", started.elapsed().as_secs_f64() * 1_000.0);
    value
}

fn main() {
    let now: DateTime<Utc> = FIXED_NOW.parse().unwrap();
    let dir = scratch();
    let path = dir.join("akon-money.db");
    std::fs::copy(format!("{}/../../tests/fixtures/synthetic-v7.db", env!("CARGO_MANIFEST_DIR")), &path).unwrap();
    {
        let v7 = rusqlite::Connection::open(&path).unwrap();
        let existing: i64 = v7.query_row("SELECT COUNT(*) FROM expenses", [], |row| row.get(0)).unwrap();
        v7.execute_batch("BEGIN;").unwrap();
        for index in existing..EXPENSES {
            v7.execute(
                "INSERT INTO expenses (amount_minor, notes, spent_at, created_at, updated_at, main_amount_minor)
                 VALUES (?1, 'filler', '2026-07-07T12:00:00+08:00', ?2, ?2, ?1)",
                rusqlite::params![100 + index, FIXED_NOW],
            )
            .unwrap();
            v7.execute("INSERT INTO expense_tags (expense_id, tag_id) VALUES (last_insert_rowid(), 0)", []).unwrap();
        }
        v7.execute_batch("COMMIT;").unwrap();
    }
    let mut conn = timed("open + migrate v7 -> v8 (10,000 expenses, pre-migration copy included)", || {
        store::db::open(path.to_str().unwrap(), now).unwrap()
    });
    timed(&format!("{WRITES} expense creates, not signed in"), || {
        for index in 0..WRITES {
            store::write::expenses::create(&mut conn, &expense(index), now).unwrap();
        }
    });
    let account = sync::Uuid::from_u128(1);
    let device = sync::Uuid::from_u128(2);
    timed("sign-up register fill", || store::sync::account::sign_up(&mut conn, account, device, now).unwrap());
    timed(&format!("{WRITES} expense creates, signed in (capture on)"), || {
        for index in 0..WRITES {
            store::write::expenses::create(&mut conn, &expense(index), now).unwrap();
        }
    });
    let snapshot = timed("snapshot build", || store::sync::snapshot::build(&conn, false).unwrap());
    println!("snapshot document: {} bytes", sync::snapshot::encode(&snapshot).len());
    let outbox = store::sync::outbox::pending(&conn, WRITES).unwrap();
    let other_path = dir.join("other.db");
    let mut other = store::db::open(other_path.to_str().unwrap(), now).unwrap();
    let zone = zone::DeviceZone::parse("Asia/Manila").unwrap();
    let context = store::sync::apply::PullContext { zone: &zone, revoked: Vec::new(), at_head: true };
    timed("join from that snapshot (materializes every row)", || {
        store::sync::snapshot::join(&mut other, account, sync::Uuid::from_u128(3), &snapshot, "s", &context, now)
            .unwrap()
    });
    let mut pulled = store::sync::account::load(&other).unwrap().unwrap().pulled_seq;
    let page: Vec<store::sync::apply::IncomingOp> = outbox
        .into_iter()
        .map(|op| {
            pulled += 1;
            store::sync::apply::IncomingOp { seq: pulled, header: op.header, padded_body: op.padded_body }
        })
        .collect();
    let report = timed(&format!("apply one page of {WRITES} pulled ops"), || {
        store::sync::apply::apply_page(&mut other, &page, &context, now).unwrap()
    });
    println!("page: {} applied (already in the snapshot, so no change), {} rejected", report.applied, report.rejected);
    drop((conn, other));
    std::fs::remove_dir_all(&dir).unwrap();
}
