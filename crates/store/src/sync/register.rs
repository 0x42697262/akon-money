//! The register (`sync_entity`, §7.1): one row per entity, tombstones included.

use rusqlite::{params, Connection, OptionalExtension};
use sync::kind::EntityKind;
use sync::payload::{state, Payload};
use sync::tags::TagEntry;
use sync::Uuid;

use crate::error::StoreError;

fn parsed(json: &str) -> Result<Payload, StoreError> {
    Payload::parse_stored(json).ok_or(StoreError::Corrupt)
}

/// The live register.
pub(crate) const REGISTER: &str = "sync_entity";
/// The account state downloaded during a join or re-join (§14.3), shaped like the register.
pub(crate) const STAGE: &str = "sync_rejoin_stage";

/// The register row of `(kind, id)`.
pub(crate) fn get(conn: &Connection, kind: EntityKind, id: Uuid) -> Result<Option<Payload>, StoreError> {
    get_in(conn, REGISTER, kind, id)
}

/// The row of `(kind, id)` in `table` ([`REGISTER`] or [`STAGE`]).
pub(crate) fn get_in(
    conn: &Connection,
    table: &str,
    kind: EntityKind,
    id: Uuid,
) -> Result<Option<Payload>, StoreError> {
    let json: Option<String> = conn
        .query_row(
            &format!("SELECT payload FROM {table} WHERE kind = ?1 AND id = ?2"),
            params![kind.as_str(), id.hyphenated().to_string()],
            |row| row.get(0),
        )
        .optional()?;
    json.as_deref().map(parsed).transpose()
}

/// Inserts or replaces the row of `payload`'s entity.
pub(crate) fn put(conn: &Connection, payload: &Payload) -> Result<(), StoreError> {
    put_in(conn, REGISTER, payload)
}

/// Inserts or replaces the row of `payload`'s entity in `table`.
pub(crate) fn put_in(conn: &Connection, table: &str, payload: &Payload) -> Result<(), StoreError> {
    conn.execute(
        &format!(
            "INSERT INTO {table} (kind, id, hlc, deleted, payload) VALUES (?1, ?2, ?3, ?4, ?5)
             ON CONFLICT (kind, id) DO UPDATE SET hlc = excluded.hlc, deleted = excluded.deleted, payload = excluded.payload"
        ),
        params![
            payload.kind.as_str(),
            payload.id.hyphenated().to_string(),
            payload.hlc.text(),
            payload.is_tombstone(),
            payload.to_json()
        ],
    )?;
    Ok(())
}

/// Every row of `table`.
pub(crate) fn rows_in(conn: &Connection, table: &str) -> Result<Vec<Payload>, StoreError> {
    let mut statement = conn.prepare(&format!("SELECT payload FROM {table} ORDER BY kind, id"))?;
    let rows = statement.query_map([], |row| row.get::<_, String>(0))?;
    let mut payloads = Vec::new();
    for json in rows {
        payloads.push(parsed(&json?)?);
    }
    Ok(payloads)
}

/// Every row of one kind.
pub(crate) fn all(conn: &Connection, kind: EntityKind) -> Result<Vec<Payload>, StoreError> {
    let mut statement = conn.prepare("SELECT payload FROM sync_entity WHERE kind = ?1 ORDER BY id")?;
    let rows = statement.query_map([kind.as_str()], |row| row.get::<_, String>(0))?;
    let mut payloads = Vec::new();
    for json in rows {
        payloads.push(parsed(&json?)?);
    }
    Ok(payloads)
}

/// The live tags of the register, as the tag rules read them (§7.4).
pub(crate) fn live_tags(conn: &Connection) -> Result<Vec<TagEntry>, StoreError> {
    Ok(all(conn, EntityKind::Tag)?.iter().filter_map(tag_entry).collect())
}

pub(crate) fn tag_entry(payload: &Payload) -> Option<TagEntry> {
    payload.state.as_ref()?;
    Some(TagEntry {
        id: payload.id,
        number: payload.integer(state::NUMBER)?,
        name: payload.text(state::NAME)?.to_string(),
        created_at: payload.text(state::CREATED_AT)?.to_string(),
    })
}
