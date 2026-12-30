//! Local SQLite: schema, migrations, and seed data.
//! Money is stored as integer `amount_minor`; never floats.

use std::fs;
use std::path::{Path, PathBuf};

use chrono::{DateTime, Utc};
use rusqlite::{Connection, Transaction, TransactionBehavior};

use crate::constants::USER_VERSION_PRAGMA;
use crate::error::{ErrorCode, StoreError};
use crate::files::remove_if_present;

pub(crate) const SCHEMA_VERSION: i64 = 8;

pub const PRE_MIGRATION_BACKUP_MARKER: &str = ".pre-v";
pub const PRE_MIGRATION_BACKUP_SUFFIX: &str = ".bak";

/// Open (or create) the database at `path`, apply migrations, return the conn.
///
/// An existing database below [`SCHEMA_VERSION`] is first copied to
/// `<path>.pre-v<old version>.bak` (see [`pre_migration_backup_path`]); older
/// such copies are then deleted. If the copy fails, nothing is migrated and the
/// error is returned. A brand-new database starts with the generic default tags
/// (ADR 0033); an existing one keeps its own.
pub fn open(path: &str, now: DateTime<Utc>) -> Result<Connection, StoreError> {
    open_with(path, now, StarterTags::Defaults)
}

/// Which tags a brand-new database starts with (ADR 0033). An existing database keeps its own.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum StarterTags {
    /// The generic defaults of [`crate::starter`] and their category order: what the app gets.
    Defaults,
    /// The original seed of migration v1, with no category order: the synthetic fixtures and the
    /// tests built on them.
    LegacySeed,
}

/// [`open`], choosing what a brand-new database starts with.
pub fn open_with(path: &str, now: DateTime<Utc>, starter: StarterTags) -> Result<Connection, StoreError> {
    let conn = Connection::open(path)?;
    back_up_before_migrating(&conn, path)?;
    configure(&conn)?;
    if starter == StarterTags::Defaults {
        create_with_defaults(&conn, now)?;
    }
    migrate(&conn, now)?;
    Ok(conn)
}

pub(crate) fn open_without_backup(path: &str, now: DateTime<Utc>) -> Result<Connection, StoreError> {
    let conn = Connection::open(path)?;
    configure(&conn)?;
    migrate(&conn, now)?;
    Ok(conn)
}

fn configure(conn: &Connection) -> Result<(), StoreError> {
    conn.execute_batch("PRAGMA journal_mode=WAL; PRAGMA foreign_keys=ON;")?;
    Ok(())
}

/// A brand-new database (`user_version` 0, no table) gets every migration and the default tags in
/// one transaction, so a crash leaves either nothing or a complete new database; the legacy seed is
/// never written. Any other database is left to [`migrate`], which never touches its tags.
fn create_with_defaults(conn: &Connection, now: DateTime<Utc>) -> Result<(), StoreError> {
    let tx = Transaction::new_unchecked(conn, TransactionBehavior::Immediate)?;
    if user_version(&tx)? != 0 || has_tables(&tx)? {
        return Ok(());
    }
    for migration in &MIGRATIONS {
        apply_steps(&tx, migration, now, SeedLegacyTags::No)?;
    }
    crate::starter::install(&tx, now)?;
    tx.commit()?;
    Ok(())
}

/// Where [`open`] copies a database at `db_path` before migrating it from `version`.
pub fn pre_migration_backup_path(db_path: &str, version: i64) -> String {
    format!("{db_path}{PRE_MIGRATION_BACKUP_MARKER}{version}{PRE_MIGRATION_BACKUP_SUFFIX}")
}

fn back_up_before_migrating(conn: &Connection, path: &str) -> Result<(), StoreError> {
    let version = user_version(conn)?;
    if version >= SCHEMA_VERSION || !has_tables(conn)? {
        return Ok(());
    }
    let backup = pre_migration_backup_path(path, version);
    let staging = format!("{backup}{STAGING_SUFFIX}");
    remove_if_present(Path::new(&staging))?;
    conn.execute("VACUUM INTO ?1", [&staging])?;
    fs::rename(&staging, &backup)?;
    remove_older_backups(Path::new(path), Path::new(&backup))
}

const STAGING_SUFFIX: &str = ".tmp";

fn user_version(conn: &Connection) -> Result<i64, StoreError> {
    Ok(conn.pragma_query_value(None, USER_VERSION_PRAGMA, |row| row.get(0))?)
}

fn has_tables(conn: &Connection) -> Result<bool, StoreError> {
    Ok(conn.query_row("SELECT EXISTS (SELECT 1 FROM sqlite_master WHERE type = 'table')", [], |row| row.get(0))?)
}

fn remove_older_backups(db_path: &Path, keep: &Path) -> Result<(), StoreError> {
    let Some(db_name) = db_path.file_name().map(|name| name.to_string_lossy().into_owned()) else {
        return Ok(());
    };
    let prefix = format!("{db_name}{PRE_MIGRATION_BACKUP_MARKER}");
    let dir = match db_path.parent() {
        Some(parent) if !parent.as_os_str().is_empty() => parent.to_path_buf(),
        _ => PathBuf::from(CURRENT_DIR),
    };
    for entry in fs::read_dir(dir)? {
        let entry = entry?;
        if !entry.file_type()?.is_file() {
            continue;
        }
        let name = entry.file_name().to_string_lossy().into_owned();
        if is_numbered_copy(&name, &prefix) && Some(entry.file_name().as_os_str()) != keep.file_name() {
            fs::remove_file(entry.path())?;
        }
    }
    Ok(())
}

const CURRENT_DIR: &str = ".";

fn is_numbered_copy(name: &str, prefix: &str) -> bool {
    name.strip_prefix(prefix)
        .and_then(|rest| rest.strip_suffix(PRE_MIGRATION_BACKUP_SUFFIX))
        .is_some_and(is_canonical_version)
}

fn is_canonical_version(text: &str) -> bool {
    text.bytes().all(|byte| byte.is_ascii_digit())
        && text.parse::<i64>().is_ok_and(|version| version.to_string() == text)
}

/// Apply every migration above the database's `user_version`, each step in its own
/// transaction. Safe to run on every start.
pub fn migrate(conn: &Connection, now: DateTime<Utc>) -> Result<(), StoreError> {
    let version = user_version(conn)?;
    if version > SCHEMA_VERSION {
        return Err(StoreError::Validation(ErrorCode::SchemaTooNew { version, supported: SCHEMA_VERSION }));
    }
    for migration in MIGRATIONS.iter().filter(|migration| migration.version > version) {
        apply(conn, migration, now)?;
    }
    Ok(())
}

struct Migration {
    version: i64,
    sql: &'static str,
    seeds_tags: bool,
    adds_entity_ids: bool,
}

const MIGRATIONS: [Migration; 8] = [
    Migration { version: 1, sql: MIGRATION_V1, seeds_tags: true, adds_entity_ids: false },
    Migration { version: 2, sql: MIGRATION_V2, seeds_tags: false, adds_entity_ids: false },
    Migration { version: 3, sql: MIGRATION_V3, seeds_tags: false, adds_entity_ids: false },
    Migration { version: 4, sql: MIGRATION_V4, seeds_tags: false, adds_entity_ids: false },
    Migration { version: 5, sql: MIGRATION_V5, seeds_tags: false, adds_entity_ids: false },
    Migration { version: 6, sql: MIGRATION_V6, seeds_tags: false, adds_entity_ids: false },
    Migration { version: 7, sql: MIGRATION_V7, seeds_tags: false, adds_entity_ids: false },
    Migration { version: 8, sql: MIGRATION_V8, seeds_tags: false, adds_entity_ids: true },
];

fn apply(conn: &Connection, migration: &Migration, now: DateTime<Utc>) -> Result<(), StoreError> {
    let tx = Transaction::new_unchecked(conn, TransactionBehavior::Immediate)?;
    if user_version(&tx)? >= migration.version {
        return Ok(());
    }
    apply_steps(&tx, migration, now, SeedLegacyTags::Yes)?;
    tx.commit()?;
    Ok(())
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum SeedLegacyTags {
    Yes,
    No,
}

fn apply_steps(
    conn: &Connection,
    migration: &Migration,
    now: DateTime<Utc>,
    seed: SeedLegacyTags,
) -> Result<(), StoreError> {
    if migration.adds_entity_ids {
        add_entity_id_columns(conn)?;
    }
    conn.execute_batch(migration.sql)?;
    if migration.seeds_tags && seed == SeedLegacyTags::Yes {
        seed_tags(conn, now)?;
    }
    conn.pragma_update(None, USER_VERSION_PRAGMA, migration.version)?;
    Ok(())
}

const ENTITY_ID_TABLES: [&str; 2] = ["expenses", "tags"];
const ENTITY_ID_COLUMN: &str = "uuid";

fn add_entity_id_columns(conn: &Connection) -> Result<(), StoreError> {
    for table in ENTITY_ID_TABLES {
        let present: bool = conn.query_row(
            "SELECT EXISTS (SELECT 1 FROM pragma_table_info(?1) WHERE name = ?2)",
            [table, ENTITY_ID_COLUMN],
            |row| row.get(0),
        )?;
        if !present {
            conn.execute_batch(&format!("ALTER TABLE {table} ADD COLUMN {ENTITY_ID_COLUMN} TEXT;"))?;
        }
    }
    Ok(())
}

const MIGRATION_V1: &str = r#"
CREATE TABLE expenses (
    id                INTEGER PRIMARY KEY AUTOINCREMENT,
    amount_minor      INTEGER NOT NULL,
    currency_code     TEXT    NOT NULL DEFAULT 'PHP',
    currency_exponent INTEGER NOT NULL DEFAULT 2,
    description       TEXT    NOT NULL DEFAULT '',
    merchant          TEXT,
    notes             TEXT    NOT NULL DEFAULT '',
    recurring         INTEGER NOT NULL DEFAULT 0,
    spent_at          TEXT    NOT NULL,
    created_at        TEXT    NOT NULL,
    updated_at        TEXT    NOT NULL
);

CREATE TABLE tags (
    id         INTEGER PRIMARY KEY,
    name       TEXT    NOT NULL UNIQUE,
    color      TEXT    NOT NULL DEFAULT '#8E8E93',
    created_at TEXT    NOT NULL,
    updated_at TEXT    NOT NULL
);

CREATE TABLE expense_tags (
    expense_id INTEGER NOT NULL REFERENCES expenses(id) ON DELETE CASCADE,
    tag_id     INTEGER NOT NULL REFERENCES tags(id)     ON DELETE CASCADE,
    PRIMARY KEY (expense_id, tag_id)
);

CREATE INDEX idx_expenses_spent_at ON expenses(spent_at);
CREATE INDEX idx_expense_tags_tag  ON expense_tags(tag_id);
"#;

const MIGRATION_V2: &str = r#"
ALTER TABLE tags ADD COLUMN category TEXT NOT NULL DEFAULT 'Custom';
UPDATE tags SET category='Food'       WHERE id BETWEEN 0 AND 9;
UPDATE tags SET category='Bills'      WHERE id BETWEEN 10 AND 19;
UPDATE tags SET category='Shopping'   WHERE id BETWEEN 20 AND 29;
UPDATE tags SET category='Investment' WHERE id BETWEEN 30 AND 39;
UPDATE tags SET category='Health'     WHERE id BETWEEN 40 AND 69;
UPDATE tags SET category='Banking'    WHERE id BETWEEN 70 AND 89;
UPDATE tags SET category='Giving'     WHERE id BETWEEN 90 AND 99;
UPDATE tags SET category='Other'      WHERE id BETWEEN 100 AND 199;
"#;

const MIGRATION_V3: &str = r#"
ALTER TABLE expenses DROP COLUMN merchant;
ALTER TABLE expenses DROP COLUMN recurring;
"#;

const MIGRATION_V4: &str = r#"
ALTER TABLE expenses DROP COLUMN description;
"#;

const MIGRATION_V5: &str = r#"
ALTER TABLE tags ADD COLUMN is_transfer INTEGER NOT NULL DEFAULT 0;
UPDATE tags SET is_transfer = 1
WHERE category IN ('Banking','Giving') OR name IN ('Loss','Untracked','Savings');
"#;

const MIGRATION_V6: &str = r#"
CREATE TABLE IF NOT EXISTS app_state (
    key        TEXT    PRIMARY KEY NOT NULL,
    version    INTEGER NOT NULL,
    value      TEXT    NOT NULL,
    updated_at TEXT    NOT NULL
);
"#;

const MIGRATION_V7: &str = r#"
ALTER TABLE expenses ADD COLUMN main_amount_minor INTEGER NOT NULL DEFAULT 0;
ALTER TABLE expenses ADD COLUMN main_currency_code TEXT NOT NULL DEFAULT 'PHP';
ALTER TABLE expenses ADD COLUMN exchange_rate TEXT NOT NULL DEFAULT '1';
ALTER TABLE expenses ADD COLUMN rate_source TEXT NOT NULL DEFAULT 'same';
ALTER TABLE expenses ADD COLUMN rate_date TEXT NOT NULL DEFAULT '';
UPDATE expenses SET main_amount_minor = amount_minor, main_currency_code = currency_code,
    exchange_rate = '1', rate_source = 'same', rate_date = '';
CREATE TABLE IF NOT EXISTS exchange_rates (
    from_code  TEXT NOT NULL,
    to_code    TEXT NOT NULL,
    rate_date  TEXT NOT NULL,
    rate       TEXT NOT NULL,
    source     TEXT NOT NULL,
    fetched_at TEXT NOT NULL,
    PRIMARY KEY (from_code, to_code, rate_date)
);
"#;

/// A random lowercase hyphenated UUIDv4 from SQLite's own generator (seeded from the OS).
macro_rules! uuid4_sql {
    () => {
        "lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || \
         substr('89ab', 1 + (random() & 3), 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))"
    };
}

/// The SQL expression of [`uuid4_sql`], for code that fills a missing entity id.
pub(crate) const UUID4_SQL: &str = uuid4_sql!();

const MIGRATION_V8: &str = concat!(
    "UPDATE expenses SET uuid = ",
    uuid4_sql!(),
    " WHERE uuid IS NULL;
UPDATE tags SET uuid = ",
    uuid4_sql!(),
    " WHERE uuid IS NULL;
CREATE UNIQUE INDEX IF NOT EXISTS idx_expenses_uuid ON expenses(uuid);
CREATE UNIQUE INDEX IF NOT EXISTS idx_tags_uuid ON tags(uuid);
CREATE TRIGGER IF NOT EXISTS expenses_uuid_default AFTER INSERT ON expenses WHEN NEW.uuid IS NULL
BEGIN UPDATE expenses SET uuid = ",
    uuid4_sql!(),
    " WHERE id = NEW.id; END;
CREATE TRIGGER IF NOT EXISTS tags_uuid_default AFTER INSERT ON tags WHEN NEW.uuid IS NULL
BEGIN UPDATE tags SET uuid = ",
    uuid4_sql!(),
    r#" WHERE id = NEW.id; END;

CREATE TABLE IF NOT EXISTS sync_account (
    singleton         INTEGER PRIMARY KEY CHECK (singleton = 1),
    account_id        TEXT    NOT NULL,
    device_id         TEXT    NOT NULL,
    server_url        TEXT    NOT NULL DEFAULT '',
    key_epoch         INTEGER NOT NULL DEFAULT 1,
    hlc_last          TEXT    NOT NULL,
    next_device_seq   INTEGER NOT NULL DEFAULT 1,
    pulled_seq        INTEGER NOT NULL DEFAULT 0,
    head_high_water   INTEGER NOT NULL DEFAULT 0,
    snapshot_id       TEXT,
    snapshot_base_seq INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS sync_entity (
    kind    TEXT    NOT NULL,
    id      TEXT    NOT NULL,
    hlc     TEXT    NOT NULL,
    deleted INTEGER NOT NULL,
    payload TEXT    NOT NULL,
    PRIMARY KEY (kind, id)
) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS sync_outbox (
    device_seq INTEGER PRIMARY KEY,
    op_id      TEXT    NOT NULL UNIQUE,
    kind       TEXT    NOT NULL,
    entity_id  TEXT    NOT NULL,
    hlc        TEXT    NOT NULL,
    payload    TEXT    NOT NULL,
    created_at TEXT    NOT NULL
);
CREATE TABLE IF NOT EXISTS sync_device_seq (
    device_id       TEXT    PRIMARY KEY NOT NULL,
    last_device_seq INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS sync_former_ids (
    device_id TEXT PRIMARY KEY NOT NULL
);
CREATE TABLE IF NOT EXISTS sync_pending_identity (
    singleton  INTEGER PRIMARY KEY CHECK (singleton = 1),
    account_id TEXT    NOT NULL,
    device_id  TEXT    NOT NULL
);
CREATE TABLE IF NOT EXISTS sync_own_ops (
    device_seq INTEGER PRIMARY KEY,
    op_id      TEXT    NOT NULL UNIQUE
);
CREATE TABLE IF NOT EXISTS sync_pending (
    op_id          TEXT    PRIMARY KEY NOT NULL,
    seq            INTEGER,
    device_id      TEXT    NOT NULL,
    device_seq     INTEGER,
    format_version INTEGER NOT NULL,
    body           BLOB    NOT NULL,
    reason         TEXT    NOT NULL
);
CREATE TABLE IF NOT EXISTS sync_rejected (
    op_id              TEXT    PRIMARY KEY NOT NULL,
    seq                INTEGER,
    device_id          TEXT,
    format_version     INTEGER,
    code               TEXT    NOT NULL,
    body               BLOB,
    validation_version INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS sync_rejoin_stage (
    kind    TEXT    NOT NULL,
    id      TEXT    NOT NULL,
    hlc     TEXT    NOT NULL,
    deleted INTEGER NOT NULL,
    payload TEXT    NOT NULL,
    PRIMARY KEY (kind, id)
) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS sync_rejoin_stage_state (
    singleton         INTEGER PRIMARY KEY CHECK (singleton = 1),
    account_id        TEXT    NOT NULL,
    key_epoch         INTEGER NOT NULL,
    pulled_seq        INTEGER NOT NULL,
    snapshot_id       TEXT,
    snapshot_base_seq INTEGER NOT NULL DEFAULT 0,
    complete          INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS sync_rejoin_stage_device_seq (
    device_id       TEXT    PRIMARY KEY NOT NULL,
    last_device_seq INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS sync_rejoin_stage_pending (
    op_id          TEXT    PRIMARY KEY NOT NULL,
    seq            INTEGER,
    device_id      TEXT    NOT NULL,
    device_seq     INTEGER,
    format_version INTEGER NOT NULL,
    body           BLOB    NOT NULL,
    reason         TEXT    NOT NULL
);
CREATE TABLE IF NOT EXISTS sync_rejoin_stage_rejected (
    op_id              TEXT    PRIMARY KEY NOT NULL,
    seq                INTEGER,
    device_id          TEXT,
    format_version     INTEGER,
    code               TEXT    NOT NULL,
    body               BLOB,
    validation_version INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS sync_dirty (
    kind TEXT NOT NULL,
    key  TEXT NOT NULL,
    PRIMARY KEY (kind, key)
) WITHOUT ROWID;

CREATE TRIGGER IF NOT EXISTS sync_capture_expense_insert AFTER INSERT ON expenses
WHEN EXISTS (SELECT 1 FROM sync_account)
BEGIN
    INSERT INTO sync_dirty (kind, key) SELECT 'expense', NEW.uuid
        WHERE NEW.uuid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sync_dirty WHERE kind = 'expense' AND key = NEW.uuid);
END;
CREATE TRIGGER IF NOT EXISTS sync_capture_expense_update AFTER UPDATE ON expenses
WHEN EXISTS (SELECT 1 FROM sync_account)
BEGIN
    INSERT INTO sync_dirty (kind, key) SELECT 'expense', NEW.uuid
        WHERE NEW.uuid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sync_dirty WHERE kind = 'expense' AND key = NEW.uuid);
    INSERT INTO sync_dirty (kind, key) SELECT 'expense', OLD.uuid
        WHERE OLD.uuid IS NOT NULL AND OLD.uuid IS NOT NEW.uuid AND NOT EXISTS (SELECT 1 FROM sync_dirty WHERE kind = 'expense' AND key = OLD.uuid);
END;
CREATE TRIGGER IF NOT EXISTS sync_capture_expense_delete AFTER DELETE ON expenses
WHEN EXISTS (SELECT 1 FROM sync_account)
BEGIN
    INSERT INTO sync_dirty (kind, key) SELECT 'expense', OLD.uuid
        WHERE OLD.uuid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sync_dirty WHERE kind = 'expense' AND key = OLD.uuid);
END;
CREATE TRIGGER IF NOT EXISTS sync_capture_tag_insert AFTER INSERT ON tags
WHEN EXISTS (SELECT 1 FROM sync_account)
BEGIN
    INSERT INTO sync_dirty (kind, key) SELECT 'tag', NEW.uuid
        WHERE NEW.uuid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sync_dirty WHERE kind = 'tag' AND key = NEW.uuid);
END;
CREATE TRIGGER IF NOT EXISTS sync_capture_tag_update AFTER UPDATE ON tags
WHEN EXISTS (SELECT 1 FROM sync_account)
BEGIN
    INSERT INTO sync_dirty (kind, key) SELECT 'tag', NEW.uuid
        WHERE NEW.uuid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sync_dirty WHERE kind = 'tag' AND key = NEW.uuid);
    INSERT INTO sync_dirty (kind, key) SELECT 'tag', OLD.uuid
        WHERE OLD.uuid IS NOT NULL AND OLD.uuid IS NOT NEW.uuid AND NOT EXISTS (SELECT 1 FROM sync_dirty WHERE kind = 'tag' AND key = OLD.uuid);
END;
CREATE TRIGGER IF NOT EXISTS sync_capture_tag_delete AFTER DELETE ON tags
WHEN EXISTS (SELECT 1 FROM sync_account)
BEGIN
    INSERT INTO sync_dirty (kind, key) SELECT 'tag', OLD.uuid
        WHERE OLD.uuid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sync_dirty WHERE kind = 'tag' AND key = OLD.uuid);
END;
CREATE TRIGGER IF NOT EXISTS sync_capture_link_insert AFTER INSERT ON expense_tags
WHEN EXISTS (SELECT 1 FROM sync_account)
BEGIN
    INSERT INTO sync_dirty (kind, key) SELECT 'expense', e.uuid FROM expenses e WHERE e.id = NEW.expense_id AND e.uuid IS NOT NULL
        AND NOT EXISTS (SELECT 1 FROM sync_dirty d WHERE d.kind = 'expense' AND d.key = e.uuid);
END;
CREATE TRIGGER IF NOT EXISTS sync_capture_link_update AFTER UPDATE ON expense_tags
WHEN EXISTS (SELECT 1 FROM sync_account)
BEGIN
    INSERT INTO sync_dirty (kind, key) SELECT 'expense', e.uuid FROM expenses e WHERE e.id = NEW.expense_id AND e.uuid IS NOT NULL
        AND NOT EXISTS (SELECT 1 FROM sync_dirty d WHERE d.kind = 'expense' AND d.key = e.uuid);
    INSERT INTO sync_dirty (kind, key) SELECT 'expense', e.uuid FROM expenses e WHERE e.id = OLD.expense_id AND e.uuid IS NOT NULL
        AND NOT EXISTS (SELECT 1 FROM sync_dirty d WHERE d.kind = 'expense' AND d.key = e.uuid);
END;
CREATE TRIGGER IF NOT EXISTS sync_capture_link_delete AFTER DELETE ON expense_tags
WHEN EXISTS (SELECT 1 FROM sync_account)
BEGIN
    INSERT INTO sync_dirty (kind, key) SELECT 'expense', e.uuid FROM expenses e WHERE e.id = OLD.expense_id AND e.uuid IS NOT NULL
        AND NOT EXISTS (SELECT 1 FROM sync_dirty d WHERE d.kind = 'expense' AND d.key = e.uuid);
END;
CREATE TRIGGER IF NOT EXISTS sync_capture_setting_insert AFTER INSERT ON app_state
WHEN EXISTS (SELECT 1 FROM sync_account)
BEGIN
    INSERT INTO sync_dirty (kind, key) SELECT 'setting', NEW.key
        WHERE NEW.key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sync_dirty WHERE kind = 'setting' AND key = NEW.key);
END;
CREATE TRIGGER IF NOT EXISTS sync_capture_setting_update AFTER UPDATE ON app_state
WHEN EXISTS (SELECT 1 FROM sync_account)
BEGIN
    INSERT INTO sync_dirty (kind, key) SELECT 'setting', NEW.key
        WHERE NEW.key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sync_dirty WHERE kind = 'setting' AND key = NEW.key);
    INSERT INTO sync_dirty (kind, key) SELECT 'setting', OLD.key
        WHERE OLD.key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sync_dirty WHERE kind = 'setting' AND key = OLD.key);
END;
CREATE TRIGGER IF NOT EXISTS sync_capture_setting_delete AFTER DELETE ON app_state
WHEN EXISTS (SELECT 1 FROM sync_account)
BEGIN
    INSERT INTO sync_dirty (kind, key) SELECT 'setting', OLD.key
        WHERE OLD.key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sync_dirty WHERE kind = 'setting' AND key = OLD.key);
END;
CREATE TRIGGER IF NOT EXISTS sync_capture_rate_insert AFTER INSERT ON exchange_rates
WHEN EXISTS (SELECT 1 FROM sync_account)
BEGIN
    INSERT INTO sync_dirty (kind, key) SELECT 'rate', json_array(NEW.from_code, NEW.to_code, NEW.rate_date)
        WHERE NOT EXISTS (SELECT 1 FROM sync_dirty WHERE kind = 'rate' AND key = json_array(NEW.from_code, NEW.to_code, NEW.rate_date));
END;
CREATE TRIGGER IF NOT EXISTS sync_capture_rate_update AFTER UPDATE ON exchange_rates
WHEN EXISTS (SELECT 1 FROM sync_account)
BEGIN
    INSERT INTO sync_dirty (kind, key) SELECT 'rate', json_array(NEW.from_code, NEW.to_code, NEW.rate_date)
        WHERE NOT EXISTS (SELECT 1 FROM sync_dirty WHERE kind = 'rate' AND key = json_array(NEW.from_code, NEW.to_code, NEW.rate_date));
    INSERT INTO sync_dirty (kind, key) SELECT 'rate', json_array(OLD.from_code, OLD.to_code, OLD.rate_date)
        WHERE NOT EXISTS (SELECT 1 FROM sync_dirty WHERE kind = 'rate' AND key = json_array(OLD.from_code, OLD.to_code, OLD.rate_date));
END;
CREATE TRIGGER IF NOT EXISTS sync_capture_rate_delete AFTER DELETE ON exchange_rates
WHEN EXISTS (SELECT 1 FROM sync_account)
BEGIN
    INSERT INTO sync_dirty (kind, key) SELECT 'rate', json_array(OLD.from_code, OLD.to_code, OLD.rate_date)
        WHERE NOT EXISTS (SELECT 1 FROM sync_dirty WHERE kind = 'rate' AND key = json_array(OLD.from_code, OLD.to_code, OLD.rate_date));
END;
"#
);

const SEED_TAGS: &[(i64, &str, &str)] = &[
    (0, "Daily Food", "#FF9500"),
    (1, "Grocery", "#FF9500"),
    (2, "Snacks", "#FF9500"),
    (3, "Eating Out", "#FF9500"),
    (4, "Cats", "#FF9500"),
    (10, "Rent", "#30B0C7"),
    (11, "Water", "#30B0C7"),
    (12, "Electricity", "#30B0C7"),
    (13, "Laundry", "#30B0C7"),
    (14, "Transport", "#30B0C7"),
    (15, "Internet", "#30B0C7"),
    (16, "Gas", "#30B0C7"),
    (17, "Medicine", "#30B0C7"),
    (18, "Hygiene", "#30B0C7"),
    (19, "Miscellaneous", "#30B0C7"),
    (20, "Shopping", "#AF52DE"),
    (21, "Gifts", "#AF52DE"),
    (22, "Personal", "#AF52DE"),
    (23, "Gadgets", "#AF52DE"),
    (24, "Clothes", "#AF52DE"),
    (25, "Good Services", "#AF52DE"),
    (26, "Fun", "#AF52DE"),
    (27, "Date", "#AF52DE"),
    (28, "Subscriptions", "#AF52DE"),
    (29, "Appliances", "#AF52DE"),
    (30, "Investment", "#34C759"),
    (31, "Stocks", "#34C759"),
    (50, "Health", "#FF3B30"),
    (70, "Bank", "#5856D6"),
    (71, "ATM Fees", "#5856D6"),
    (72, "Savings", "#5856D6"),
    (73, "CC Payment", "#5856D6"),
    (79, "Bank Fee", "#5856D6"),
    (90, "Give", "#A2845E"),
    (91, "Debt", "#A2845E"),
    (92, "Loan", "#A2845E"),
    (93, "Lent", "#A2845E"),
    (94, "Documents", "#A2845E"),
    (100, "Loss", "#8E8E93"),
    (101, "Untracked", "#8E8E93"),
];

/// Whether the tags are exactly one of the starter sets, untouched (same ids, names, colors,
/// categories and transfer flags, none added or removed): the generic defaults of a new database
/// (ADR 0033) or the legacy seed as the migrations leave it. A join may replace them without
/// counting them as data.
pub(crate) fn tags_are_seed(conn: &Connection) -> Result<bool, StoreError> {
    let tags = crate::starter::seed_rows(conn)?;
    Ok(crate::starter::tags_are_defaults(&tags) || tags == legacy_seed_rows()?)
}

/// The legacy seed as the migrations leave it, built by running them on an empty in-memory database.
fn legacy_seed_rows() -> Result<Vec<crate::starter::SeedRow>, StoreError> {
    let scratch = Connection::open_in_memory()?;
    migrate(&scratch, DateTime::<Utc>::UNIX_EPOCH)?;
    crate::starter::seed_rows(&scratch)
}

fn seed_tags(conn: &Connection, now: DateTime<Utc>) -> Result<(), StoreError> {
    let now = now.to_rfc3339();
    for (id, name, color) in SEED_TAGS {
        conn.execute(
            "INSERT INTO tags (id, name, color, created_at, updated_at)
             VALUES (?1, ?2, ?3, ?4, ?4)",
            rusqlite::params![id, name, color, now],
        )?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::test_clock::{fixed_now, FIXED_NOW};
    use crate::test_files::remove_dir_if_present;

    fn mem() -> Connection {
        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("PRAGMA foreign_keys=ON;").unwrap();
        migrate(&conn, fixed_now()).unwrap();
        conn
    }

    #[test]
    fn migrate_is_repeatable() {
        let conn = mem();
        migrate(&conn, fixed_now()).unwrap();
        let tags: i64 = conn.query_row("SELECT COUNT(*) FROM tags", [], |row| row.get(0)).unwrap();
        assert_eq!(tags, SEED_TAGS.len() as i64);
    }

    #[test]
    fn migrate_rejects_and_preserves_a_future_schema_version() {
        let conn = Connection::open_in_memory().unwrap();
        conn.pragma_update(None, USER_VERSION_PRAGMA, SCHEMA_VERSION + 1).unwrap();

        assert!(matches!(migrate(&conn, fixed_now()), Err(StoreError::Validation(_))));
        let version: i64 = conn.pragma_query_value(None, USER_VERSION_PRAGMA, |row| row.get(0)).unwrap();
        assert_eq!(version, SCHEMA_VERSION + 1);
    }

    #[test]
    fn seeded_tags_carry_the_migration_clock() {
        let conn = mem();
        let stamps: Vec<String> = conn
            .prepare("SELECT DISTINCT created_at || ' ' || updated_at FROM tags")
            .unwrap()
            .query_map([], |row| row.get(0))
            .unwrap()
            .collect::<Result<_, _>>()
            .unwrap();
        assert_eq!(stamps, vec![format!("{FIXED_NOW} {FIXED_NOW}")]);
    }

    #[test]
    fn seeds_starter_tags() {
        let conn = mem();
        let food: String = conn.query_row("SELECT name FROM tags WHERE id = 0", [], |row| row.get(0)).unwrap();
        assert_eq!(food, "Daily Food");
        let untracked: String = conn.query_row("SELECT name FROM tags WHERE id = 101", [], |row| row.get(0)).unwrap();
        assert_eq!(untracked, "Untracked");
    }

    #[test]
    fn backfills_tag_categories() {
        let conn = mem();
        let cat: String = conn.query_row("SELECT category FROM tags WHERE id = 0", [], |row| row.get(0)).unwrap();
        assert_eq!(cat, "Food");
    }

    #[test]
    fn core_tables_exist() {
        let conn = mem();
        for table in ["expenses", "tags", "expense_tags"] {
            let count: i64 = conn
                .query_row("SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name=?1", [table], |row| {
                    row.get(0)
                })
                .unwrap();
            assert_eq!(count, 1, "table {table} missing");
        }
    }

    fn v5_database() -> Connection {
        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("PRAGMA foreign_keys=ON;").unwrap();
        for migration in [MIGRATION_V1, MIGRATION_V2, MIGRATION_V3, MIGRATION_V4, MIGRATION_V5] {
            conn.execute_batch(migration).unwrap();
        }
        conn.execute(
            "INSERT INTO expenses (amount_minor, notes, spent_at, created_at, updated_at)
             VALUES (12345, 'jeepney', '2026-11-14', '2026-11-14T00:00:00Z', '2026-11-14T00:00:00Z')",
            [],
        )
        .unwrap();
        conn.pragma_update(None, USER_VERSION_PRAGMA, 5).unwrap();
        conn
    }

    #[test]
    fn v5_database_upgrades_to_v6_with_an_empty_app_state_and_keeps_expenses() {
        let conn = v5_database();
        migrate(&conn, fixed_now()).unwrap();

        let version: i64 = conn.pragma_query_value(None, USER_VERSION_PRAGMA, |row| row.get(0)).unwrap();
        assert_eq!(version, SCHEMA_VERSION);
        let rows: i64 = conn.query_row("SELECT COUNT(*) FROM app_state", [], |row| row.get(0)).unwrap();
        assert_eq!(rows, 0);
        let notes: String = conn.query_row("SELECT notes FROM expenses", [], |row| row.get(0)).unwrap();
        assert_eq!(notes, "jeepney");
    }

    #[test]
    fn app_state_table_has_the_v6_columns() {
        let conn = mem();
        conn.prepare("SELECT key, version, value, updated_at FROM app_state LIMIT 0").unwrap();
    }

    #[test]
    fn v6_database_upgrades_to_v7_backfilling_main_amounts_exactly() {
        let conn = v5_database();
        conn.execute_batch(MIGRATION_V6).unwrap();
        conn.pragma_update(None, USER_VERSION_PRAGMA, 6).unwrap();
        migrate(&conn, fixed_now()).unwrap();

        let version: i64 = conn.pragma_query_value(None, USER_VERSION_PRAGMA, |row| row.get(0)).unwrap();
        assert_eq!(version, SCHEMA_VERSION);
        let (main, code, rate, source): (i64, String, String, String) = conn
            .query_row(
                "SELECT main_amount_minor, main_currency_code, exchange_rate, rate_source FROM expenses",
                [],
                |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?, row.get(3)?)),
            )
            .unwrap();
        assert_eq!((main, code.as_str(), rate.as_str(), source.as_str()), (12345, "PHP", "1", "same"));
        conn.prepare("SELECT from_code, to_code, rate_date, rate, source, fetched_at FROM exchange_rates LIMIT 0")
            .unwrap();
    }

    #[test]
    fn a_v7_step_that_fails_midway_rolls_back_and_the_next_run_reapplies_it() {
        let conn = v5_database();
        conn.execute_batch(MIGRATION_V6).unwrap();
        conn.pragma_update(None, USER_VERSION_PRAGMA, 6).unwrap();
        conn.execute_batch(
            "CREATE TRIGGER simulated_crash BEFORE UPDATE ON expenses
             BEGIN SELECT RAISE(ABORT, 'simulated crash'); END;",
        )
        .unwrap();

        assert!(migrate(&conn, fixed_now()).is_err());
        let version: i64 = conn.pragma_query_value(None, USER_VERSION_PRAGMA, |row| row.get(0)).unwrap();
        assert_eq!(version, 6);
        let added: i64 = conn
            .query_row(
                "SELECT COUNT(*) FROM pragma_table_info('expenses') WHERE name = 'main_amount_minor'",
                [],
                |row| row.get(0),
            )
            .unwrap();
        assert_eq!(added, 0);

        conn.execute_batch("DROP TRIGGER simulated_crash;").unwrap();
        migrate(&conn, fixed_now()).unwrap();
        let version: i64 = conn.pragma_query_value(None, USER_VERSION_PRAGMA, |row| row.get(0)).unwrap();
        assert_eq!(version, SCHEMA_VERSION);
        let main: i64 = conn.query_row("SELECT main_amount_minor FROM expenses", [], |row| row.get(0)).unwrap();
        assert_eq!(main, 12345);
    }

    fn scratch_dir(name: &str) -> std::path::PathBuf {
        let dir = std::env::temp_dir().join(format!("akon_db_{}_{name}", std::process::id()));
        remove_dir_if_present(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn fixture_copy(dir: &std::path::Path, fixture: &str) -> String {
        let source = format!("{}/../../tests/fixtures/{fixture}", env!("CARGO_MANIFEST_DIR"));
        let path = dir.join("akon-money.db");
        std::fs::copy(source, &path).unwrap();
        path.to_str().unwrap().to_string()
    }

    fn backups_in(dir: &std::path::Path) -> Vec<String> {
        let mut names: Vec<String> = std::fs::read_dir(dir)
            .unwrap()
            .map(|entry| entry.unwrap().file_name().to_string_lossy().into_owned())
            .filter(|name| name.contains(PRE_MIGRATION_BACKUP_MARKER))
            .collect();
        names.sort();
        names
    }

    fn version_of(path: &str) -> i64 {
        Connection::open(path).unwrap().pragma_query_value(None, USER_VERSION_PRAGMA, |row| row.get(0)).unwrap()
    }

    #[test]
    fn opening_an_older_database_first_writes_a_consistent_copy_and_keeps_only_the_newest() {
        let dir = scratch_dir("pre-migration-backup");
        let path = fixture_copy(&dir, "synthetic-v6.db");
        std::fs::write(format!("{path}{PRE_MIGRATION_BACKUP_MARKER}5{PRE_MIGRATION_BACKUP_SUFFIX}"), b"older").unwrap();

        let conn = open(&path, fixed_now()).unwrap();

        assert_eq!(version_of(&path), SCHEMA_VERSION);
        assert_eq!(
            backups_in(&dir),
            vec![format!("akon-money.db{PRE_MIGRATION_BACKUP_MARKER}6{PRE_MIGRATION_BACKUP_SUFFIX}")]
        );
        let backup = format!("{path}{PRE_MIGRATION_BACKUP_MARKER}6{PRE_MIGRATION_BACKUP_SUFFIX}");
        let summary = crate::read::backup::inspect_db_file(&backup).unwrap();
        assert_eq!((summary.schema_version, summary.expense_count, summary.tag_count), (6, 2169, 41));
        drop(conn);
        std::fs::remove_dir_all(&dir).unwrap();
    }

    const LOOKALIKE_SIBLINGS: [&str; 13] = [
        "akon-money.db.pre-v+5.bak",
        "akon-money.db.pre-v-1.bak",
        "akon-money.db.pre-v\u{0665}.bak",
        "akon-money.db.pre-v05.bak",
        "akon-money.db.pre-v99999999999999999999999.bak",
        "akon-money.db.pre-vacation.bak",
        "akon-money.db.pre-v6-manual.bak",
        "akon-money.db.pre-v.bak",
        "other.db.pre-v5.bak",
        "akon-money.db2.pre-v5.bak",
        "akon-money.db.pre-v5.bak.keep",
        "akon-money.db.pre-v5.bak-wal",
        "notes.bak",
    ];

    fn files_in(dir: &std::path::Path) -> Vec<String> {
        let mut names: Vec<String> = std::fs::read_dir(dir)
            .unwrap()
            .map(|entry| entry.unwrap().file_name().to_string_lossy().into_owned())
            .collect();
        names.sort();
        names
    }

    #[test]
    fn cleanup_deletes_only_numbered_copies_of_this_database() {
        let dir = scratch_dir("lookalike-siblings");
        let path = fixture_copy(&dir, "synthetic-v6.db");
        for name in LOOKALIKE_SIBLINGS.iter().chain(["akon-money.db.pre-v5.bak", "akon-money.db.pre-v12.bak"].iter()) {
            std::fs::write(dir.join(name), b"sibling").unwrap();
        }

        let conn = open(&path, fixed_now()).unwrap();

        let mut expected: Vec<String> = LOOKALIKE_SIBLINGS.iter().map(|name| name.to_string()).collect();
        expected.extend(
            ["akon-money.db", "akon-money.db-shm", "akon-money.db-wal", "akon-money.db.pre-v6.bak"].map(String::from),
        );
        expected.sort();
        assert_eq!(files_in(&dir), expected);
        drop(conn);
        remove_dir_if_present(&dir);
    }

    #[test]
    fn a_directory_or_dangling_link_named_like_an_old_copy_neither_blocks_the_open_nor_is_removed() {
        let dir = scratch_dir("directory-sibling");
        let path = fixture_copy(&dir, "synthetic-v6.db");
        let lookalike = dir.join("akon-money.db.pre-v5.bak");
        std::fs::create_dir(&lookalike).unwrap();
        let dangling = dir.join("akon-money.db.pre-v4.bak");
        std::os::unix::fs::symlink(dir.join("missing-target"), &dangling).unwrap();

        let first = open(&path, fixed_now());
        let first_ok = first.is_ok();
        drop(first);

        assert!(first_ok);
        assert_eq!(version_of(&path), SCHEMA_VERSION);
        assert!(lookalike.is_dir());
        assert!(std::fs::symlink_metadata(&dangling).unwrap().file_type().is_symlink());
        remove_dir_if_present(&dir);
    }

    #[test]
    fn a_stale_copy_of_the_same_version_is_replaced_and_uncheckpointed_wal_rows_are_kept() {
        let dir = scratch_dir("stale-backup");
        let path = fixture_copy(&dir, "synthetic-v6.db");
        let backup = pre_migration_backup_path(&path, 6);
        std::fs::write(&backup, b"stale").unwrap();
        std::fs::write(format!("{backup}{STAGING_SUFFIX}"), b"half written").unwrap();
        let writer = Connection::open(&path).unwrap();
        writer.query_row("PRAGMA journal_mode=WAL", [], |row| row.get::<_, String>(0)).unwrap();
        writer.execute_batch("PRAGMA wal_autocheckpoint=0;").unwrap();
        writer
            .execute(
                "INSERT INTO expenses (amount_minor, notes, spent_at, created_at, updated_at)
                 VALUES (4321, 'only in the wal', '2026-11-14', '2026-11-14', '2026-11-14')",
                [],
            )
            .unwrap();

        let conn = open(&path, fixed_now()).unwrap();

        let copy = Connection::open(&backup).unwrap();
        let notes: i64 = copy
            .query_row("SELECT COUNT(*) FROM expenses WHERE notes = 'only in the wal'", [], |row| row.get(0))
            .unwrap();
        assert_eq!(notes, 1);
        assert_eq!(
            backups_in(&dir),
            vec![format!("akon-money.db{PRE_MIGRATION_BACKUP_MARKER}6{PRE_MIGRATION_BACKUP_SUFFIX}")]
        );
        drop((copy, conn, writer));
        remove_dir_if_present(&dir);
    }

    #[test]
    fn a_new_or_current_database_gets_no_backup() {
        let dir = scratch_dir("no-backup");
        let fresh = dir.join("fresh.db");
        drop(open(fresh.to_str().unwrap(), fixed_now()).unwrap());
        drop(open(fresh.to_str().unwrap(), fixed_now()).unwrap());
        let current = fixture_copy(&dir, "synthetic-v8.db");
        drop(open(&current, fixed_now()).unwrap());

        assert!(backups_in(&dir).is_empty());
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn a_failed_backup_leaves_the_database_unmigrated_and_unchanged() {
        let dir = scratch_dir("failed-backup");
        let path = fixture_copy(&dir, "synthetic-v6.db");
        std::fs::create_dir(format!("{path}{PRE_MIGRATION_BACKUP_MARKER}6{PRE_MIGRATION_BACKUP_SUFFIX}")).unwrap();
        let before = std::fs::read(&path).unwrap();

        assert!(open(&path, fixed_now()).is_err());

        assert_eq!(std::fs::read(&path).unwrap(), before);
        assert_eq!(version_of(&path), 6);
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn a_step_another_connection_already_applied_is_skipped() {
        let dir = scratch_dir("concurrent-step");
        let path = fixture_copy(&dir, "synthetic-v6.db");
        let first = Connection::open(&path).unwrap();
        let second = Connection::open(&path).unwrap();
        migrate(&second, fixed_now()).unwrap();

        apply(&first, &MIGRATIONS[6], fixed_now()).unwrap();

        assert_eq!(version_of(&path), SCHEMA_VERSION);
        drop((first, second));
        remove_dir_if_present(&dir);
    }

    const LOCK_WAIT: std::time::Duration = std::time::Duration::from_secs(2);
    const HOLD_BEFORE_COMMIT: std::time::Duration = std::time::Duration::from_millis(300);

    #[test]
    fn a_second_opener_waits_for_a_step_in_progress_and_then_skips_it() {
        let dir = scratch_dir("immediate-lock");
        let path = fixture_copy(&dir, "synthetic-v6.db");
        let first = Connection::open(&path).unwrap();
        first.busy_timeout(LOCK_WAIT).unwrap();
        first.execute_batch("BEGIN IMMEDIATE;").unwrap();
        first.execute_batch(MIGRATION_V7).unwrap();
        first.pragma_update(None, USER_VERSION_PRAGMA, SCHEMA_VERSION).unwrap();

        let second_path = path.clone();
        let second = std::thread::spawn(move || {
            let conn = Connection::open(&second_path).unwrap();
            conn.busy_timeout(LOCK_WAIT).unwrap();
            migrate(&conn, fixed_now()).map_err(|error| error.to_string())
        });
        std::thread::sleep(HOLD_BEFORE_COMMIT);
        first.execute_batch("COMMIT;").unwrap();

        assert_eq!(second.join().unwrap(), Ok(()));
        assert_eq!(version_of(&path), SCHEMA_VERSION);
        drop(first);
        remove_dir_if_present(&dir);
    }

    #[test]
    fn the_last_migration_reaches_the_schema_version() {
        let versions: Vec<i64> = MIGRATIONS.iter().map(|migration| migration.version).collect();
        assert_eq!(versions, (1..=SCHEMA_VERSION).collect::<Vec<_>>());
    }

    #[test]
    fn each_step_records_its_own_version() {
        let conn = v5_database();
        conn.execute_batch(
            "CREATE TRIGGER simulated_crash BEFORE UPDATE ON expenses
             BEGIN SELECT RAISE(ABORT, 'simulated crash'); END;",
        )
        .unwrap();

        assert!(migrate(&conn, fixed_now()).is_err());
        let version: i64 = conn.pragma_query_value(None, USER_VERSION_PRAGMA, |row| row.get(0)).unwrap();
        assert_eq!(version, 6);
        conn.prepare("SELECT key FROM app_state LIMIT 0").unwrap();
    }

    #[test]
    fn expenses_table_does_not_have_description_column() {
        let conn = mem();
        let has_description: i64 = conn
            .query_row("SELECT COUNT(*) FROM pragma_table_info('expenses') WHERE name='description'", [], |row| {
                row.get(0)
            })
            .unwrap();

        assert_eq!(has_description, 0);
    }
}
