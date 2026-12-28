//! The roles' storage over SQLite, written once for every host: the statements below run on
//! `rusqlite` natively ([`crate::sqlite`]) and on a Durable Object's SQLite in the Worker. They keep
//! to what the Durable Object SQL API allows: no `BEGIN`, `SAVEPOINT` or `PRAGMA user_version` (the
//! host wraps each call in its own transaction, and the schema version is a table), integers that
//! fit a JavaScript number, and ids as text.

use serde::de::DeserializeOwned;
use serde::Serialize;
use uuid::Uuid;

use crate::model::{AccountRow, Bucket, DeviceRow, InviteRow, LoginRow, NameClaim, SnapshotRow, StoredOp, TokenRow};
use crate::storage::{AccountStore, BucketStore, DirectoryStore, InviteStore, LimiterStore, StorageError, Stored};

/// The schema version of every role's tables.
pub const SCHEMA_VERSION: i64 = 1;

/// The largest time a column holds: a JavaScript number's safe integer range (2^53 − 1), so a
/// Durable Object reads it back exactly; "never" (`u64::MAX`) is stored as this.
pub const MAX_STORED_TIME: u64 = (1 << 53) - 1;

/// One SQLite value.
#[derive(Debug, Clone, PartialEq)]
pub enum SqlValue {
    Null,
    Integer(i64),
    Real(f64),
    Text(String),
    Blob(Vec<u8>),
}

/// A SQLite connection with the Durable Object SQL API's semantics: statements run one at a time,
/// inside a transaction the host opens around each role call.
pub trait SqlBackend {
    fn execute(&mut self, sql: &str, params: &[SqlValue]) -> Stored<()>;
    fn query(&self, sql: &str, params: &[SqlValue]) -> Stored<Vec<Vec<SqlValue>>>;
}

/// Which role's tables a database holds.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Role {
    Account,
    Directory,
    Limiter,
    /// The registration role: invites and the first-account slot (ADR 0031).
    Invites,
}

impl Role {
    fn schema(self) -> &'static [&'static str] {
        match self {
            Self::Account => &ACCOUNT_SCHEMA,
            Self::Directory => &DIRECTORY_SCHEMA,
            Self::Limiter => &[],
            Self::Invites => &INVITE_SCHEMA,
        }
    }

    fn tables(self) -> &'static [&'static str] {
        match self {
            Self::Account => &ACCOUNT_TABLES,
            Self::Directory => &["claims"],
            Self::Limiter => &[],
            Self::Invites => &["invites"],
        }
    }
}

/// The tables every role has, and an account's own (its index goes with its table).
const COMMON_TABLES: [&str; 2] = ["schema_version", "buckets"];
const ACCOUNT_TABLES: [&str; 7] = ["account", "devices", "ops", "snapshots", "chunks", "logins", "tokens"];

const COMMON_SCHEMA: [&str; 2] = [
    "CREATE TABLE IF NOT EXISTS {p}schema_version (version INTEGER NOT NULL)",
    "CREATE TABLE IF NOT EXISTS {p}buckets (key TEXT PRIMARY KEY, window_start INTEGER NOT NULL, count INTEGER NOT NULL)",
];

const ACCOUNT_SCHEMA: [&str; 8] = [
    "CREATE TABLE IF NOT EXISTS {p}account (id INTEGER PRIMARY KEY CHECK (id = 1), row TEXT NOT NULL)",
    "CREATE TABLE IF NOT EXISTS {p}devices (device_id TEXT PRIMARY KEY, row TEXT NOT NULL)",
    "CREATE TABLE IF NOT EXISTS {p}ops (seq INTEGER PRIMARY KEY, op_id TEXT NOT NULL UNIQUE, device_id TEXT NOT NULL, \
     device_seq INTEGER NOT NULL, envelope BLOB NOT NULL)",
    "CREATE TABLE IF NOT EXISTS {p}snapshots (snapshot_id TEXT PRIMARY KEY, row TEXT NOT NULL)",
    "CREATE TABLE IF NOT EXISTS {p}chunks (snapshot_id TEXT NOT NULL, chunk_index INTEGER NOT NULL, bytes BLOB NOT NULL, \
     PRIMARY KEY (snapshot_id, chunk_index))",
    "CREATE TABLE IF NOT EXISTS {p}logins (nonce BLOB PRIMARY KEY, created_at INTEGER NOT NULL, row TEXT NOT NULL)",
    "CREATE TABLE IF NOT EXISTS {p}tokens (token_hash BLOB PRIMARY KEY, expires_at INTEGER NOT NULL, row TEXT NOT NULL)",
    "CREATE INDEX IF NOT EXISTS {p}ops_device ON {p}ops (device_id, device_seq)",
];

const DIRECTORY_SCHEMA: [&str; 1] =
    ["CREATE TABLE IF NOT EXISTS {p}claims (account_name TEXT PRIMARY KEY, row TEXT NOT NULL)"];

const INVITE_SCHEMA: [&str; 1] =
    ["CREATE TABLE IF NOT EXISTS {p}invites (key BLOB PRIMARY KEY, expires_at INTEGER NOT NULL, row TEXT NOT NULL)"];

/// A role's storage over a [`SqlBackend`].
pub struct SqlStore<B> {
    pub backend: B,
    prefix: String,
}

fn int(value: u64) -> Stored<SqlValue> {
    i64::try_from(value).map(SqlValue::Integer).map_err(|_| StorageError)
}

fn text(value: impl ToString) -> SqlValue {
    SqlValue::Text(value.to_string())
}

fn json<T: Serialize>(row: &T) -> Stored<SqlValue> {
    serde_json::to_string(row).map(SqlValue::Text).map_err(|_| StorageError)
}

fn as_u64(value: Option<&SqlValue>) -> Stored<u64> {
    match value {
        Some(SqlValue::Integer(number)) => u64::try_from(*number).map_err(|_| StorageError),
        Some(SqlValue::Real(number)) if number.fract() == 0.0 && *number >= 0.0 => {
            format!("{number:.0}").parse().map_err(|_| StorageError)
        }
        Some(SqlValue::Null) | None => Ok(0),
        _ => Err(StorageError),
    }
}

fn as_text(value: Option<&SqlValue>) -> Stored<&str> {
    match value {
        Some(SqlValue::Text(text)) => Ok(text),
        _ => Err(StorageError),
    }
}

fn as_blob(value: Option<&SqlValue>) -> Stored<Vec<u8>> {
    match value {
        Some(SqlValue::Blob(bytes)) => Ok(bytes.clone()),
        _ => Err(StorageError),
    }
}

fn as_uuid(value: Option<&SqlValue>) -> Stored<Uuid> {
    Uuid::try_parse(as_text(value)?).map_err(|_| StorageError)
}

fn from_json<T: DeserializeOwned>(value: Option<&SqlValue>) -> Stored<T> {
    serde_json::from_str(as_text(value)?).map_err(|_| StorageError)
}

impl<B: SqlBackend> SqlStore<B> {
    /// Opens a role's database, creating its tables on first use.
    pub fn open(backend: B, role: Role) -> Stored<Self> {
        Self::open_scoped(backend, role, "")
    }

    /// Opens a role's tables inside a database that holds several (the self-hosted server keeps
    /// every role in one SQLite file, ADR 0031): each table name starts with `scope`, which is
    /// lowercase ASCII letters, digits and `_` only. The empty scope is [`SqlStore::open`].
    pub fn open_scoped(backend: B, role: Role, scope: &str) -> Stored<Self> {
        if !scope.bytes().all(|byte| byte.is_ascii_lowercase() || byte.is_ascii_digit() || byte == b'_') {
            return Err(StorageError);
        }
        let mut store = Self { backend, prefix: scope.to_string() };
        if store.has_tables()?
            && store.rows("SELECT version FROM {p}schema_version", &[])?.first().and_then(|row| row.first())
                == Some(&SqlValue::Integer(SCHEMA_VERSION))
        {
            return Ok(store);
        }
        for statement in COMMON_SCHEMA.iter().chain(role.schema()) {
            store.exec(statement, &[])?;
        }
        if store.rows("SELECT version FROM {p}schema_version", &[])?.is_empty() {
            store.exec("INSERT INTO {p}schema_version (version) VALUES (?)", &[SqlValue::Integer(SCHEMA_VERSION)])?;
        }
        Ok(store)
    }

    /// Whether this scope's tables exist.
    pub fn has_tables(&self) -> Stored<bool> {
        let existing = "SELECT name FROM sqlite_master WHERE type = 'table' AND name = ?";
        Ok(!self.backend.query(existing, &[text(self.table("schema_version"))])?.is_empty())
    }

    /// Drops every table and index of this scope: what a Durable Object's `deleteAll` does to an
    /// account that is gone.
    pub fn drop_tables(&mut self, role: Role) -> Stored<()> {
        for table in COMMON_TABLES.iter().chain(role.tables()) {
            let name = self.table(table);
            self.backend.execute(&format!("DROP TABLE IF EXISTS {name}"), &[])?;
        }
        Ok(())
    }

    /// The name of `table` in this scope.
    fn table(&self, table: &str) -> String {
        format!("{}{table}", self.prefix)
    }

    /// `sql` with `{p}` replaced by this scope's prefix.
    fn scoped(&self, sql: &str) -> String {
        sql.replace("{p}", &self.prefix)
    }

    fn exec(&mut self, sql: &str, params: &[SqlValue]) -> Stored<()> {
        let sql = self.scoped(sql);
        self.backend.execute(&sql, params)
    }

    fn rows(&self, sql: &str, params: &[SqlValue]) -> Stored<Vec<Vec<SqlValue>>> {
        self.backend.query(&self.scoped(sql), params)
    }

    fn json_rows<T: DeserializeOwned>(&self, sql: &str, params: &[SqlValue]) -> Stored<Vec<T>> {
        self.rows(sql, params)?.iter().map(|row| from_json(row.first())).collect()
    }
}

impl<B: SqlBackend> BucketStore for SqlStore<B> {
    fn bucket(&self, key: &str) -> Stored<Option<Bucket>> {
        let rows = self.rows("SELECT window_start, count FROM {p}buckets WHERE key = ?", &[text(key)])?;
        let Some(row) = rows.first() else {
            return Ok(None);
        };
        let count = u32::try_from(as_u64(row.get(1))?).map_err(|_| StorageError)?;
        Ok(Some(Bucket { key: key.to_string(), window_start: as_u64(row.first())?, count }))
    }

    fn put_bucket(&mut self, bucket: &Bucket) -> Stored<()> {
        self.exec(
            "INSERT OR REPLACE INTO {p}buckets (key, window_start, count) VALUES (?, ?, ?)",
            &[text(&bucket.key), int(bucket.window_start)?, int(u64::from(bucket.count))?],
        )
    }

    fn delete_buckets_before(&mut self, window_start: u64) -> Stored<()> {
        self.exec("DELETE FROM {p}buckets WHERE window_start < ?", &[int(window_start)?])
    }

    fn has_buckets_before(&self, window_start: u64) -> Stored<bool> {
        Ok(!self.rows("SELECT 1 FROM {p}buckets WHERE window_start < ? LIMIT 1", &[int(window_start)?])?.is_empty())
    }
}

impl<B: SqlBackend> AccountStore for SqlStore<B> {
    fn account(&self) -> Stored<Option<AccountRow>> {
        Ok(self.json_rows("SELECT row FROM {p}account WHERE id = 1", &[])?.into_iter().next())
    }

    fn put_account(&mut self, row: &AccountRow) -> Stored<()> {
        self.exec("INSERT OR REPLACE INTO {p}account (id, row) VALUES (1, ?)", &[json(row)?])
    }

    fn delete_everything(&mut self) -> Stored<()> {
        for table in ["account", "devices", "ops", "snapshots", "chunks", "logins", "tokens", "buckets"] {
            self.exec(&format!("DELETE FROM {{p}}{table}"), &[])?;
        }
        Ok(())
    }

    fn devices(&self) -> Stored<Vec<DeviceRow>> {
        self.json_rows("SELECT row FROM {p}devices ORDER BY device_id", &[])
    }

    fn put_device(&mut self, row: &DeviceRow) -> Stored<()> {
        self.exec(
            "INSERT OR REPLACE INTO {p}devices (device_id, row) VALUES (?, ?)",
            &[text(row.device_id), json(row)?],
        )
    }

    fn op_seq(&self, op_id: Uuid) -> Stored<Option<u64>> {
        let rows = self.rows("SELECT seq FROM {p}ops WHERE op_id = ?", &[text(op_id)])?;
        rows.first().map(|row| as_u64(row.first())).transpose()
    }

    fn ops_after(&self, after: u64, limit: usize) -> Stored<Vec<StoredOp>> {
        let limit = int(u64::try_from(limit).unwrap_or(u64::MAX).min(u64::try_from(i64::MAX).unwrap_or(0)))?;
        let rows = self.rows(
            "SELECT seq, op_id, device_id, device_seq, envelope FROM {p}ops WHERE seq > ? ORDER BY seq LIMIT ?",
            &[int(after)?, limit],
        )?;
        rows.iter()
            .map(|row| {
                Ok(StoredOp {
                    seq: as_u64(row.first())?,
                    op_id: as_uuid(row.get(1))?,
                    device_id: as_uuid(row.get(2))?,
                    device_seq: as_u64(row.get(3))?,
                    envelope: as_blob(row.get(4))?,
                })
            })
            .collect()
    }

    fn op_sizes_after(&self, after: u64, limit: usize) -> Stored<Vec<(u64, u64)>> {
        let limit = int(u64::try_from(limit).unwrap_or(u64::MAX).min(u64::try_from(i64::MAX).unwrap_or(0)))?;
        let rows = self.rows(
            "SELECT seq, LENGTH(envelope) FROM {p}ops WHERE seq > ? ORDER BY seq LIMIT ?",
            &[int(after)?, limit],
        )?;
        rows.iter().map(|row| Ok((as_u64(row.first())?, as_u64(row.get(1))?))).collect()
    }

    fn insert_op(&mut self, op: &StoredOp) -> Stored<()> {
        self.exec(
            "INSERT INTO {p}ops (seq, op_id, device_id, device_seq, envelope) VALUES (?, ?, ?, ?, ?)",
            &[
                int(op.seq)?,
                text(op.op_id),
                text(op.device_id),
                int(op.device_seq)?,
                SqlValue::Blob(op.envelope.clone()),
            ],
        )
    }

    fn ops_through(&self, seq: u64) -> Stored<(Vec<(Uuid, u64)>, u64)> {
        let rows =
            self.rows("SELECT device_id, MAX(device_seq) FROM {p}ops WHERE seq <= ? GROUP BY device_id", &[int(seq)?])?;
        let highest = rows.iter().map(|row| Ok((as_uuid(row.first())?, as_u64(row.get(1))?))).collect::<Stored<_>>()?;
        let bytes = self.rows("SELECT COALESCE(SUM(LENGTH(envelope)), 0) FROM {p}ops WHERE seq <= ?", &[int(seq)?])?;
        Ok((highest, as_u64(bytes.first().and_then(|row| row.first()))?))
    }

    fn delete_ops_through(&mut self, seq: u64) -> Stored<()> {
        self.exec("DELETE FROM {p}ops WHERE seq <= ?", &[int(seq)?])
    }

    fn ops_bytes(&self) -> Stored<u64> {
        let rows = self.rows("SELECT COALESCE(SUM(LENGTH(envelope)), 0) FROM {p}ops", &[])?;
        as_u64(rows.first().and_then(|row| row.first()))
    }

    fn snapshots(&self) -> Stored<Vec<SnapshotRow>> {
        self.json_rows("SELECT row FROM {p}snapshots ORDER BY snapshot_id", &[])
    }

    fn put_snapshot(&mut self, row: &SnapshotRow) -> Stored<()> {
        self.exec(
            "INSERT OR REPLACE INTO {p}snapshots (snapshot_id, row) VALUES (?, ?)",
            &[text(row.snapshot_id), json(row)?],
        )
    }

    fn delete_snapshot(&mut self, snapshot_id: Uuid) -> Stored<()> {
        self.exec("DELETE FROM {p}chunks WHERE snapshot_id = ?", &[text(snapshot_id)])?;
        self.exec("DELETE FROM {p}snapshots WHERE snapshot_id = ?", &[text(snapshot_id)])
    }

    fn chunk(&self, snapshot_id: Uuid, index: u32) -> Stored<Option<Vec<u8>>> {
        let rows = self.rows(
            "SELECT bytes FROM {p}chunks WHERE snapshot_id = ? AND chunk_index = ?",
            &[text(snapshot_id), int(u64::from(index))?],
        )?;
        rows.first().map(|row| as_blob(row.first())).transpose()
    }

    fn put_chunk(&mut self, snapshot_id: Uuid, index: u32, bytes: &[u8]) -> Stored<()> {
        self.exec(
            "INSERT OR REPLACE INTO {p}chunks (snapshot_id, chunk_index, bytes) VALUES (?, ?, ?)",
            &[text(snapshot_id), int(u64::from(index))?, SqlValue::Blob(bytes.to_vec())],
        )
    }

    fn chunk_sizes(&self, snapshot_id: Uuid) -> Stored<Vec<(u32, u64)>> {
        let rows = self.rows(
            "SELECT chunk_index, LENGTH(bytes) FROM {p}chunks WHERE snapshot_id = ? ORDER BY chunk_index",
            &[text(snapshot_id)],
        )?;
        rows.iter()
            .map(|row| {
                let index = u32::try_from(as_u64(row.first())?).map_err(|_| StorageError)?;
                Ok((index, as_u64(row.get(1))?))
            })
            .collect()
    }

    fn login(&self, nonce: &[u8]) -> Stored<Option<LoginRow>> {
        Ok(self
            .json_rows("SELECT row FROM {p}logins WHERE nonce = ?", &[SqlValue::Blob(nonce.to_vec())])?
            .into_iter()
            .next())
    }

    fn put_login(&mut self, row: &LoginRow) -> Stored<()> {
        self.exec(
            "INSERT OR REPLACE INTO {p}logins (nonce, created_at, row) VALUES (?, ?, ?)",
            &[SqlValue::Blob(row.nonce.clone()), int(row.created_at)?, json(row)?],
        )
    }

    fn delete_login(&mut self, nonce: &[u8]) -> Stored<()> {
        self.exec("DELETE FROM {p}logins WHERE nonce = ?", &[SqlValue::Blob(nonce.to_vec())])
    }

    fn delete_logins_before(&mut self, created_at: u64) -> Stored<()> {
        self.exec("DELETE FROM {p}logins WHERE created_at < ?", &[int(created_at)?])
    }

    fn has_logins_before(&self, created_at: u64) -> Stored<bool> {
        Ok(!self.rows("SELECT 1 FROM {p}logins WHERE created_at < ? LIMIT 1", &[int(created_at)?])?.is_empty())
    }

    fn token(&self, token_hash: &[u8]) -> Stored<Option<TokenRow>> {
        Ok(self
            .json_rows("SELECT row FROM {p}tokens WHERE token_hash = ?", &[SqlValue::Blob(token_hash.to_vec())])?
            .into_iter()
            .next())
    }

    fn put_token(&mut self, row: &TokenRow) -> Stored<()> {
        self.exec(
            "INSERT OR REPLACE INTO {p}tokens (token_hash, expires_at, row) VALUES (?, ?, ?)",
            &[SqlValue::Blob(row.token_hash.clone()), int(row.expires_at)?, json(row)?],
        )
    }

    fn delete_token(&mut self, token_hash: &[u8]) -> Stored<()> {
        self.exec("DELETE FROM {p}tokens WHERE token_hash = ?", &[SqlValue::Blob(token_hash.to_vec())])
    }

    fn delete_tokens_expired(&mut self, now: u64) -> Stored<()> {
        self.exec("DELETE FROM {p}tokens WHERE expires_at <= ?", &[int(now)?])
    }

    fn has_tokens_expired(&self, now: u64) -> Stored<bool> {
        Ok(!self.rows("SELECT 1 FROM {p}tokens WHERE expires_at <= ? LIMIT 1", &[int(now)?])?.is_empty())
    }

    fn tokens(&self) -> Stored<Vec<TokenRow>> {
        self.json_rows("SELECT row FROM {p}tokens ORDER BY token_hash", &[])
    }
}

impl<B: SqlBackend> DirectoryStore for SqlStore<B> {
    fn claim(&self, account_name: &str) -> Stored<Option<NameClaim>> {
        Ok(self
            .json_rows("SELECT row FROM {p}claims WHERE account_name = ?", &[text(account_name)])?
            .into_iter()
            .next())
    }

    fn put_claim(&mut self, claim: &NameClaim) -> Stored<()> {
        self.exec(
            "INSERT OR REPLACE INTO {p}claims (account_name, row) VALUES (?, ?)",
            &[text(&claim.account_name), json(claim)?],
        )
    }

    fn delete_claim(&mut self, account_name: &str) -> Stored<()> {
        self.exec("DELETE FROM {p}claims WHERE account_name = ?", &[text(account_name)])
    }

    fn claims(&self) -> Stored<Vec<NameClaim>> {
        self.json_rows("SELECT row FROM {p}claims ORDER BY account_name", &[])
    }
}

impl<B: SqlBackend> LimiterStore for SqlStore<B> {}

impl<B: SqlBackend> InviteStore for SqlStore<B> {
    fn invite(&self, key: &[u8]) -> Stored<Option<InviteRow>> {
        Ok(self
            .json_rows("SELECT row FROM {p}invites WHERE key = ?", &[SqlValue::Blob(key.to_vec())])?
            .into_iter()
            .next())
    }

    fn put_invite(&mut self, row: &InviteRow) -> Stored<()> {
        self.exec(
            "INSERT OR REPLACE INTO {p}invites (key, expires_at, row) VALUES (?, ?, ?)",
            &[SqlValue::Blob(row.key.clone()), int(row.expires_at.min(MAX_STORED_TIME))?, json(row)?],
        )
    }

    fn delete_invite(&mut self, key: &[u8]) -> Stored<()> {
        self.exec("DELETE FROM {p}invites WHERE key = ?", &[SqlValue::Blob(key.to_vec())])
    }

    fn delete_invites_expired(&mut self, now: u64) -> Stored<()> {
        self.exec("DELETE FROM {p}invites WHERE expires_at <= ?", &[int(now.min(MAX_STORED_TIME.saturating_sub(1)))?])
    }

    fn has_invites_expired(&self, now: u64) -> Stored<bool> {
        let rows = self.rows(
            "SELECT 1 FROM {p}invites WHERE expires_at <= ? LIMIT 1",
            &[int(now.min(MAX_STORED_TIME.saturating_sub(1)))?],
        )?;
        Ok(!rows.is_empty())
    }

    fn invites(&self) -> Stored<Vec<InviteRow>> {
        self.json_rows("SELECT row FROM {p}invites ORDER BY key", &[])
    }
}

#[cfg(all(test, feature = "rusqlite"))]
mod tests {
    #![allow(clippy::unwrap_used, clippy::expect_used)]

    use std::cell::Cell;
    use std::rc::Rc;

    use super::*;
    use crate::sqlite::Rusqlite;

    /// A SQLite connection that counts the statements that may write.
    struct Counting {
        inner: Rusqlite,
        executed: Rc<Cell<u32>>,
    }

    impl SqlBackend for Counting {
        fn execute(&mut self, sql: &str, params: &[SqlValue]) -> Stored<()> {
            self.executed.set(self.executed.get().saturating_add(1));
            self.inner.execute(sql, params)
        }

        fn query(&self, sql: &str, params: &[SqlValue]) -> Stored<Vec<Vec<SqlValue>>> {
            self.inner.query(sql, params)
        }
    }

    #[test]
    fn opening_a_database_that_has_its_tables_runs_no_statement_that_writes() {
        let executed = Rc::new(Cell::new(0));
        let first = SqlStore::open(
            Counting { inner: Rusqlite::memory().unwrap(), executed: Rc::clone(&executed) },
            Role::Account,
        )
        .unwrap();
        assert!(executed.get() > 0, "the first open creates the tables");
        executed.set(0);
        let reopened =
            SqlStore::open(Counting { inner: first.backend.inner, executed: Rc::clone(&executed) }, Role::Account)
                .unwrap();
        assert_eq!(executed.get(), 0, "every call of a Durable Object opens its database again (gate B L8)");
        assert!(reopened.account().unwrap().is_none());
    }

    fn device(byte: u8) -> DeviceRow {
        DeviceRow {
            device_id: Uuid::from_u128(u128::from(byte)),
            token_hash: vec![byte],
            name: Vec::new(),
            created_at: 0,
            last_seen_at: None,
            revoked_at: None,
            reset_expires_at: None,
            last_device_seq: 0,
            compacted_device_seq: 0,
        }
    }

    fn tables(connection: &rusqlite::Connection) -> Vec<String> {
        let mut statement = connection.prepare("SELECT name FROM sqlite_master ORDER BY name").unwrap();
        statement.query_map([], |row| row.get(0)).unwrap().map(Result::unwrap).collect()
    }

    #[test]
    fn two_scopes_in_one_database_keep_their_own_rows_and_a_dropped_scope_leaves_nothing() {
        let mut first = SqlStore::open_scoped(Rusqlite::memory().unwrap(), Role::Account, "a_1_").unwrap();
        first.put_device(&device(1)).unwrap();
        let mut second = SqlStore::open_scoped(first.backend, Role::Account, "a_2_").unwrap();
        second.put_device(&device(2)).unwrap();
        assert_eq!(second.devices().unwrap(), vec![device(2)]);
        let mut first = SqlStore::open_scoped(second.backend, Role::Account, "a_1_").unwrap();
        assert_eq!(first.devices().unwrap(), vec![device(1)]);
        assert!(first.has_tables().unwrap());
        first.drop_tables(Role::Account).unwrap();
        assert!(!first.has_tables().unwrap());
        let left = tables(&first.backend.0);
        assert!(!left.is_empty() && left.iter().all(|name| !name.contains("a_1_")), "{left:?}");
        let second = SqlStore::open_scoped(first.backend, Role::Account, "a_2_").unwrap();
        assert_eq!(second.devices().unwrap(), vec![device(2)]);
    }

    #[test]
    fn a_scope_is_lowercase_letters_digits_and_underscores_only() {
        for bad in ["A_", "a-1", "a;DROP", "a 1", "\u{e9}"] {
            assert!(SqlStore::open_scoped(Rusqlite::memory().unwrap(), Role::Account, bad).is_err(), "{bad}");
        }
    }

    #[test]
    fn the_unscoped_tables_keep_their_names() {
        let store = SqlStore::open(Rusqlite::memory().unwrap(), Role::Invites).unwrap();
        assert_eq!(
            tables(&store.backend.0),
            ["buckets", "invites", "schema_version", "sqlite_autoindex_buckets_1", "sqlite_autoindex_invites_1"]
        );
    }

    #[test]
    fn an_invite_row_that_never_runs_out_is_stored_and_read_back() {
        let mut store = SqlStore::open_scoped(Rusqlite::memory().unwrap(), Role::Invites, "invites_").unwrap();
        let row = InviteRow {
            key: b"first-account".to_vec(),
            created_at: 1,
            expires_at: u64::MAX,
            redeemed_by: None,
            redeemed_at: None,
        };
        store.put_invite(&row).unwrap();
        assert_eq!(store.invite(b"first-account").unwrap(), Some(row.clone()));
        assert!(!store.has_invites_expired(u64::MAX - 1).unwrap());
        assert_eq!(store.invites().unwrap(), vec![row]);
    }
}
