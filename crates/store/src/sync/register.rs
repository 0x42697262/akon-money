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

/// The register row of `(kind, id)`.
pub(crate) fn get(conn: &Connection, kind: EntityKind, id: Uuid) -> Result<Option<Payload>, StoreError> {
    let json: Option<String> = conn
        .query_row(
            "SELECT payload FROM sync_entity WHERE kind = ?1 AND id = ?2",
            params![kind.as_str(), id.hyphenated().to_string()],
            |row| row.get(0),
        )
        .optional()?;
    json.as_deref().map(parsed).transpose()
}

/// Inserts or replaces the row of `payload`'s entity.
pub(crate) fn put(conn: &Connection, payload: &Payload) -> Result<(), StoreError> {
    conn.execute(
        "INSERT INTO sync_entity (kind, id, hlc, deleted, payload) VALUES (?1, ?2, ?3, ?4, ?5)
         ON CONFLICT (kind, id) DO UPDATE SET hlc = excluded.hlc, deleted = excluded.deleted, payload = excluded.payload",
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
