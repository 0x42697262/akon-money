#![allow(dead_code, clippy::unwrap_used, clippy::expect_used)]

use chrono::{DateTime, Utc};
use rusqlite::Connection;
use sync::Uuid;

pub const FIXED_NOW: &str = "2026-11-14T03:04:05+00:00";
pub const ACCOUNT: Uuid = Uuid::from_u128(0x4f0c_2c4e_6a59_4c1e_9d55_0f6c_1d2b_9a10);
pub const DEVICE_A: Uuid = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0000_000a);
pub const DEVICE_B: Uuid = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0000_000b);
pub const DEVICE_C: Uuid = Uuid::from_u128(0x0000_0000_0000_4000_8000_0000_0000_000c);
pub const MANILA: &str = "Asia/Manila";

pub fn now() -> DateTime<Utc> {
    FIXED_NOW.parse().unwrap()
}

pub fn later(seconds: i64) -> DateTime<Utc> {
    now() + chrono::Duration::seconds(seconds)
}

pub fn mem() -> Connection {
    let conn = Connection::open_in_memory().unwrap();
    conn.execute_batch("PRAGMA foreign_keys=ON;").unwrap();
    store::db::migrate(&conn, now()).unwrap();
    conn
}

pub fn fixture(name: &str) -> String {
    format!("{}/../../tests/fixtures/{name}", env!("CARGO_MANIFEST_DIR"))
}

pub fn scratch_dir(name: &str) -> std::path::PathBuf {
    let dir = std::env::temp_dir().join(format!("akon_sync_{}_{name}", std::process::id()));
    if dir.exists() {
        std::fs::remove_dir_all(&dir).unwrap();
    }
    std::fs::create_dir_all(&dir).unwrap();
    dir
}

pub fn count(conn: &Connection, sql: &str) -> i64 {
    conn.query_row(sql, [], |row| row.get(0)).unwrap()
}

pub fn outbox_len(conn: &Connection) -> i64 {
    count(conn, "SELECT COUNT(*) FROM sync_outbox")
}

pub fn outbox(conn: &Connection) -> Vec<(i64, String, String, String)> {
    let mut statement =
        conn.prepare("SELECT device_seq, kind, entity_id, payload FROM sync_outbox ORDER BY device_seq").unwrap();
    statement
        .query_map([], |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?, row.get(3)?)))
        .unwrap()
        .collect::<Result<_, _>>()
        .unwrap()
}

pub fn assert_dense_outbox(conn: &Connection) {
    let seqs: Vec<i64> = outbox(conn).into_iter().map(|row| row.0).collect();
    let first = seqs.first().copied().unwrap_or(1);
    assert_eq!(seqs, (first..first + seqs.len() as i64).collect::<Vec<_>>(), "outbox device_seq is dense");
}

const EXPENSE_MISMATCH: &str = "
    SELECT COUNT(*) FROM expenses e LEFT JOIN sync_entity s ON s.kind = 'expense' AND s.id = e.uuid
    WHERE s.id IS NULL OR s.deleted <> 0
       OR json_extract(s.payload, '$.state.amount_minor') IS NOT e.amount_minor
       OR json_extract(s.payload, '$.state.currency_code') IS NOT e.currency_code
       OR json_extract(s.payload, '$.state.currency_exponent') IS NOT e.currency_exponent
       OR json_extract(s.payload, '$.state.main_amount_minor') IS NOT e.main_amount_minor
       OR json_extract(s.payload, '$.state.main_currency_code') IS NOT e.main_currency_code
       OR json_extract(s.payload, '$.state.exchange_rate') IS NOT e.exchange_rate
       OR json_extract(s.payload, '$.state.rate_source') IS NOT e.rate_source
       OR json_extract(s.payload, '$.state.rate_date') IS NOT e.rate_date
       OR json_extract(s.payload, '$.state.notes') IS NOT e.notes
       OR json_extract(s.payload, '$.state.spent_at') IS NOT e.spent_at
       OR json_extract(s.payload, '$.state.created_at') IS NOT e.created_at
       OR json_extract(s.payload, '$.state.updated_at') IS NOT e.updated_at
       OR (SELECT COALESCE(json_group_array(value), '[]') FROM
              (SELECT j.value FROM json_each(s.payload, '$.state.tags') j JOIN tags t ON t.uuid = j.value ORDER BY j.value))
          IS NOT (SELECT COALESCE(json_group_array(uuid), '[]') FROM
              (SELECT t.uuid FROM expense_tags l JOIN tags t ON t.id = l.tag_id WHERE l.expense_id = e.id ORDER BY t.uuid))";

const TAG_MISMATCH: &str = "
    SELECT COUNT(*) FROM tags t LEFT JOIN sync_entity s ON s.kind = 'tag' AND s.id = t.uuid
    WHERE s.id IS NULL OR s.deleted <> 0
       OR json_extract(s.payload, '$.state.number') IS NOT t.id
       OR json_extract(s.payload, '$.state.name') IS NOT t.name
       OR json_extract(s.payload, '$.state.color') IS NOT t.color
       OR json_extract(s.payload, '$.state.category') IS NOT t.category
       OR json_extract(s.payload, '$.state.is_transfer') IS NOT t.is_transfer
       OR json_extract(s.payload, '$.state.created_at') IS NOT t.created_at
       OR json_extract(s.payload, '$.state.updated_at') IS NOT t.updated_at";

const SETTING_MISMATCH: &str = "
    SELECT COUNT(*) FROM app_state a LEFT JOIN sync_entity s
        ON s.kind = 'setting' AND json_extract(s.payload, '$.state.key') = a.key AND s.deleted = 0
    WHERE a.key NOT IN ('akon-money:home-last-page:v1', 'akon-money:history-last-page:v1', 'akon-money:dynamic-color:v1',
                        'akon-money:sync-schedule:v1', 'akon-money:scan-reader:v1',
                        'akon-money:add-button-style:v1',
                        'akon-money:scan-progress-detail:v1', 'akon-money:scan-review-layout:v1')
      AND (s.id IS NULL
       OR json_extract(s.payload, '$.state.version') IS NOT a.version
       OR json_extract(s.payload, '$.state.value') IS NOT a.value
       OR json_extract(s.payload, '$.state.updated_at') IS NOT a.updated_at)";

const RATE_MISMATCH: &str = "
    SELECT COUNT(*) FROM exchange_rates r LEFT JOIN sync_entity s
        ON s.kind = 'rate' AND s.deleted = 0
       AND json_extract(s.payload, '$.state.from_code') = r.from_code
       AND json_extract(s.payload, '$.state.to_code') = r.to_code
       AND json_extract(s.payload, '$.state.rate_date') = r.rate_date
    WHERE s.id IS NULL
       OR json_extract(s.payload, '$.state.rate') IS NOT r.rate
       OR json_extract(s.payload, '$.state.source') IS NOT r.source
       OR json_extract(s.payload, '$.state.fetched_at') IS NOT r.fetched_at";

const LIVE_WITHOUT_ROW: &str = "
    SELECT COUNT(*) FROM sync_entity s WHERE s.deleted = 0 AND (
        (s.kind = 'expense' AND NOT EXISTS (SELECT 1 FROM expenses WHERE uuid = s.id))
     OR (s.kind = 'setting' AND NOT EXISTS (SELECT 1 FROM app_state WHERE key = json_extract(s.payload, '$.state.key')))
     OR (s.kind = 'rate' AND NOT EXISTS (SELECT 1 FROM exchange_rates WHERE from_code = json_extract(s.payload, '$.state.from_code')
            AND to_code = json_extract(s.payload, '$.state.to_code') AND rate_date = json_extract(s.payload, '$.state.rate_date'))))";

pub fn assert_register_matches_tables(conn: &Connection) {
    assert_eq!(count(conn, EXPENSE_MISMATCH), 0, "expenses differ from the register");
    assert_eq!(count(conn, TAG_MISMATCH), 0, "tags differ from the register");
    assert_eq!(count(conn, SETTING_MISMATCH), 0, "settings differ from the register");
    assert_eq!(count(conn, RATE_MISMATCH), 0, "rates differ from the register");
    assert_eq!(count(conn, LIVE_WITHOUT_ROW), 0, "a live register row has no table row");
    assert_eq!(count(conn, "SELECT COUNT(*) FROM sync_dirty"), 0, "dirty rows left after a write");
}

pub fn sign_up(conn: &mut Connection, device: Uuid) {
    store::sync::account::sign_up(conn, ACCOUNT, device, now()).unwrap();
}

pub mod sim;
