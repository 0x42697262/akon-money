#![allow(dead_code, clippy::unwrap_used, clippy::expect_used)]

use std::collections::HashMap;

use chrono::{DateTime, Utc};
use rusqlite::Connection;
use store::error::StoreError;
use store::sync::apply::{apply_page, IncomingOp, PullContext};
use store::sync::outbox::Ack;
use sync::envelope::{decode_header, PlaintextTestSealer, Sealer};
use sync::snapshot::Snapshot;
use sync::Uuid;
use zone::DeviceZone;

use super::{mem, now, ACCOUNT, MANILA};

pub const PAGE: usize = 1_000;
pub const BATCH: usize = 500;

#[derive(Clone)]
pub struct Stored {
    pub seq: u64,
    pub op_id: Uuid,
    pub device: Uuid,
    pub device_seq: u64,
    pub envelope: Vec<u8>,
}

/// What the server accepted, in order: ops, and snapshots (a rotation's snapshot replaces the state,
/// since its clamp may lower HLCs).
#[derive(Clone)]
pub enum Event {
    Op(Stored),
    Snapshot { snapshot: Snapshot, replaces: bool },
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Refusal {
    HeadMoved,
    DeviceSeqConflict,
    DeviceSeqGap,
    CursorCompacted,
    SnapshotConflict,
    KeyEpochStale,
    DeviceRevoked,
}

/// The fake ordered server log of the phase-2 tests: append with a compare-and-set on the head,
/// deduplication by `op_id` (and by `device_seq` after compaction), pages after a seq, and snapshot
/// compaction. Shape rules only; it never reads a body.
#[derive(Clone, Default)]
pub struct Server {
    pub log: Vec<Stored>,
    pub base_seq: u64,
    pub snapshot: Option<(String, Snapshot)>,
    pub last_device_seq: HashMap<Uuid, u64>,
    pub compacted_device_seq: HashMap<Uuid, u64>,
    pub key_epoch: u32,
    pub revoked: Vec<Uuid>,
    pub history: Vec<Stored>,
    pub snapshots: Vec<Snapshot>,
    pub events: Vec<Event>,
    next_snapshot: u64,
}

impl Server {
    pub fn head(&self) -> u64 {
        self.log.last().map_or(self.base_seq, |op| op.seq)
    }

    pub fn epoch(&self) -> u32 {
        self.key_epoch.max(1)
    }

    /// A key rotation (§14.5 step 5): the new epoch's snapshot at the head replaces the log, and
    /// every device but the rotating one is revoked.
    pub fn rotate(&mut self, rotating: Uuid, snapshot: Snapshot, devices: &[Uuid]) -> Result<String, Refusal> {
        if snapshot.key_epoch != self.epoch() + 1 || snapshot.base_seq != self.head() {
            return Err(Refusal::SnapshotConflict);
        }
        self.revoked.extend(devices.iter().filter(|device| **device != rotating));
        self.key_epoch = snapshot.key_epoch;
        self.force_snapshot(snapshot, true)
    }

    /// A server reset (§14.5): the resetting device's snapshot at a new epoch replaces whatever
    /// the (rolled back) server held, and every other device is revoked.
    pub fn reset(&mut self, resetting: Uuid, snapshot: Snapshot, devices: &[Uuid]) -> Result<String, Refusal> {
        if snapshot.key_epoch <= self.epoch() || snapshot.base_seq != self.head() {
            return Err(Refusal::SnapshotConflict);
        }
        self.revoked.extend(devices.iter().filter(|device| **device != resetting));
        self.key_epoch = snapshot.key_epoch;
        self.force_snapshot(snapshot, true)
    }

    fn force_snapshot(&mut self, snapshot: Snapshot, replaces: bool) -> Result<String, Refusal> {
        self.next_snapshot += 1;
        let id =
            Uuid::from_u128(0x5000_0000_0000_4000_8000_0000_0000_0000 + u128::from(self.next_snapshot)).to_string();
        for op in self.log.iter().filter(|op| op.seq <= snapshot.base_seq) {
            let compacted = self.compacted_device_seq.entry(op.device).or_default();
            *compacted = (*compacted).max(op.device_seq);
        }
        self.log.retain(|op| op.seq > snapshot.base_seq);
        self.base_seq = snapshot.base_seq;
        self.snapshots.push(snapshot.clone());
        self.events.push(Event::Snapshot { snapshot: snapshot.clone(), replaces });
        self.snapshot = Some((id.clone(), snapshot));
        Ok(id)
    }

    pub fn append(&mut self, base_seq: u64, envelopes: &[Vec<u8>]) -> Result<Vec<Ack>, Refusal> {
        let mut acks = Vec::new();
        let mut fresh = Vec::new();
        let mut expected: HashMap<Uuid, u64> = self.last_device_seq.clone();
        for envelope in envelopes {
            let (header, _, _) = decode_header(envelope).unwrap();
            if self.revoked.contains(&header.device_id) {
                return Err(Refusal::DeviceRevoked);
            }
            if header.key_epoch != self.epoch() {
                return Err(Refusal::KeyEpochStale);
            }
            if let Some(stored) = self.log.iter().find(|op| op.op_id == header.op_id) {
                acks.push(Ack { op_id: header.op_id, seq: Some(stored.seq) });
                continue;
            }
            if header.device_seq <= self.compacted_device_seq.get(&header.device_id).copied().unwrap_or_default() {
                acks.push(Ack { op_id: header.op_id, seq: None });
                continue;
            }
            let last = expected.get(&header.device_id).copied().unwrap_or_default();
            if header.device_seq <= last {
                return Err(Refusal::DeviceSeqConflict);
            }
            if header.device_seq != last + 1 {
                return Err(Refusal::DeviceSeqGap);
            }
            expected.insert(header.device_id, header.device_seq);
            fresh.push((header, envelope.clone()));
        }
        if fresh.is_empty() {
            return Ok(acks);
        }
        if base_seq != self.head() {
            return Err(Refusal::HeadMoved);
        }
        for (header, envelope) in fresh {
            let seq = self.head() + 1;
            let stored =
                Stored { seq, op_id: header.op_id, device: header.device_id, device_seq: header.device_seq, envelope };
            self.history.push(stored.clone());
            self.events.push(Event::Op(stored.clone()));
            self.log.push(stored);
            self.last_device_seq.insert(header.device_id, header.device_seq);
            acks.push(Ack { op_id: header.op_id, seq: Some(seq) });
        }
        Ok(acks)
    }

    pub fn pull(&self, after: u64, limit: usize) -> Result<(Vec<Stored>, bool), Refusal> {
        if after < self.base_seq {
            return Err(Refusal::CursorCompacted);
        }
        let ops: Vec<Stored> = self.log.iter().filter(|op| op.seq > after).take(limit).cloned().collect();
        let more = ops.last().is_some_and(|last| last.seq < self.head());
        Ok((ops, more))
    }

    pub fn commit_snapshot(&mut self, prev: Option<&str>, snapshot: Snapshot) -> Result<String, Refusal> {
        let current = self.snapshot.as_ref().map(|(id, _)| id.as_str());
        if current != prev {
            return Err(Refusal::SnapshotConflict);
        }
        let floor = self.snapshot.as_ref().map(|(_, doc)| doc.base_seq);
        if floor.is_some_and(|floor| snapshot.base_seq <= floor) || snapshot.base_seq > self.head() {
            return Err(Refusal::SnapshotConflict);
        }
        if snapshot.key_epoch != self.epoch() {
            return Err(Refusal::KeyEpochStale);
        }
        self.force_snapshot(snapshot, false)
    }
}

/// One simulated device: a real store on an in-memory database.
pub struct Device {
    pub conn: Connection,
    pub id: Uuid,
    pub revoked: Vec<Uuid>,
    pub snapshot_loads: usize,
    pub compacted_acks: usize,
}

#[derive(Debug)]
pub enum SyncFailure {
    Store(StoreError),
    Server(Refusal),
}

impl From<StoreError> for SyncFailure {
    fn from(error: StoreError) -> Self {
        Self::Store(error)
    }
}

impl From<Refusal> for SyncFailure {
    fn from(refusal: Refusal) -> Self {
        Self::Server(refusal)
    }
}

pub fn zone() -> DeviceZone {
    DeviceZone::parse(MANILA).unwrap()
}

impl Device {
    /// A device that signed up: its data becomes the account's first snapshot.
    pub fn sign_up(server: &mut Server, conn: Connection, id: Uuid, at: DateTime<Utc>) -> Self {
        let mut conn = conn;
        store::sync::account::sign_up(&mut conn, ACCOUNT, id, at).unwrap();
        let snapshot = store::sync::snapshot::build(&conn, false).unwrap();
        let snapshot_id = server.commit_snapshot(None, snapshot.clone()).unwrap();
        store::sync::snapshot::committed(&mut conn, &snapshot_id, &snapshot).unwrap();
        Self { conn, id, revoked: Vec::new(), snapshot_loads: 0, compacted_acks: 0 }
    }

    /// A fresh device that joins the account from its current snapshot, then pulls the tail.
    pub fn join(server: &Server, id: Uuid, at: DateTime<Utc>) -> Self {
        let mut conn = mem();
        let (snapshot_id, snapshot) = server.snapshot.clone().unwrap();
        let zone = zone();
        let context = PullContext { zone: &zone, revoked: Vec::new(), at_head: false };
        store::sync::snapshot::join(&mut conn, ACCOUNT, id, &snapshot, &snapshot_id, &context, at).unwrap();
        let mut device = Self { conn, id, revoked: Vec::new(), snapshot_loads: 0, compacted_acks: 0 };
        device.pull(server, PAGE, at).unwrap();
        device
    }

    pub fn pulled_seq(&self) -> u64 {
        store::sync::account::load(&self.conn).unwrap().unwrap().pulled_seq
    }

    pub fn outbox_len(&self) -> usize {
        store::sync::outbox::pending(&self.conn, usize::MAX).unwrap().len()
    }

    /// Pulls every page to the head; a compacted cursor loads the snapshot first (§9).
    pub fn pull(&mut self, server: &Server, page: usize, at: DateTime<Utc>) -> Result<(), SyncFailure> {
        let zone = zone();
        if server.revoked.contains(&self.id) {
            return Err(Refusal::DeviceRevoked.into());
        }
        let epoch = store::sync::account::load(&self.conn)?.map(|account| account.key_epoch).unwrap_or_default();
        if server.epoch() > epoch {
            return Err(SyncFailure::Store(StoreError::Sync(sync::error::SyncError::KeyEpochChanged)));
        }
        loop {
            let after = self.pulled_seq();
            let (ops, more) = match server.pull(after, page) {
                Ok(found) => found,
                Err(Refusal::CursorCompacted) => {
                    let (snapshot_id, snapshot) = server.snapshot.clone().unwrap();
                    let context = PullContext { zone: &zone, revoked: self.revoked.clone(), at_head: false };
                    store::sync::snapshot::load(&mut self.conn, &snapshot, &snapshot_id, &context, at)?;
                    self.snapshot_loads += 1;
                    continue;
                }
                Err(other) => return Err(other.into()),
            };
            self.apply(&ops, !more, at)?;
            if !more {
                return Ok(());
            }
        }
    }

    pub fn apply(&mut self, ops: &[Stored], at_head: bool, at: DateTime<Utc>) -> Result<(), SyncFailure> {
        let zone = zone();
        let incoming: Vec<IncomingOp> = ops
            .iter()
            .map(|op| {
                let (header, padded_body) = PlaintextTestSealer.open(&op.envelope).unwrap();
                IncomingOp { seq: op.seq, header, padded_body }
            })
            .collect();
        let context = PullContext { zone: &zone, revoked: self.revoked.clone(), at_head };
        apply_page(&mut self.conn, &incoming, &context, at)?;
        Ok(())
    }

    /// Pushes the whole outbox, pulling first whenever the head moved (§9).
    pub fn push(&mut self, server: &mut Server, at: DateTime<Utc>) -> Result<(), SyncFailure> {
        loop {
            let pending = store::sync::outbox::pending(&self.conn, BATCH)?;
            if pending.is_empty() {
                return Ok(());
            }
            let envelopes: Vec<Vec<u8>> =
                pending.iter().map(|op| PlaintextTestSealer.seal(&op.header, &op.padded_body).unwrap()).collect();
            match server.append(self.pulled_seq(), &envelopes) {
                Ok(acks) => {
                    self.compacted_acks += acks.iter().filter(|ack| ack.seq.is_none()).count();
                    store::sync::outbox::acknowledge(&mut self.conn, &acks)?
                }
                Err(Refusal::HeadMoved) => self.pull(server, PAGE, at)?,
                Err(other) => return Err(other.into()),
            }
        }
    }

    pub fn sync(&mut self, server: &mut Server, at: DateTime<Utc>) -> Result<(), SyncFailure> {
        self.pull(server, PAGE, at)?;
        self.push(server, at)?;
        self.pull(server, PAGE, at)
    }

    /// A key rotation from this device (§14.5): push and pull to the head, clamp far-future HLCs,
    /// then the new epoch's snapshot; every other device is revoked.
    pub fn rotate(&mut self, server: &mut Server, devices: &[Uuid], at: DateTime<Utc>) -> Result<(), SyncFailure> {
        self.sync(server, at)?;
        store::sync::rotation::clamp(&mut self.conn, at)?;
        let mut snapshot = store::sync::snapshot::build(&self.conn, true)?;
        snapshot.key_epoch += 1;
        snapshot.base_seq = server.head();
        let id = server.rotate(self.id, snapshot.clone(), devices)?;
        store::sync::rotation::rotated(&mut self.conn, snapshot.key_epoch, &id, snapshot.base_seq)?;
        Ok(())
    }

    /// A server reset from this device after a rollback (§14.5): a new device id, the clamp, and its
    /// register as the snapshot of a new epoch above the server's and its own.
    pub fn reset(
        &mut self,
        server: &mut Server,
        new_id: Uuid,
        devices: &[Uuid],
        at: DateTime<Utc>,
    ) -> Result<(), SyncFailure> {
        store::sync::rotation::reset(&mut self.conn, new_id)?;
        self.id = new_id;
        store::sync::rotation::clamp(&mut self.conn, at)?;
        let own_epoch = store::sync::account::load(&self.conn)?.unwrap().key_epoch;
        let mut snapshot = store::sync::snapshot::build(&self.conn, true)?;
        snapshot.key_epoch = own_epoch.max(server.epoch()) + 1;
        snapshot.base_seq = server.head();
        let id = server.reset(new_id, snapshot.clone(), devices)?;
        store::sync::rotation::rotated(&mut self.conn, snapshot.key_epoch, &id, snapshot.base_seq)?;
        Ok(())
    }

    /// Signs in again to the same account under `new_id` (§14.3 re-join), keeping offline edits.
    pub fn rejoin(
        &mut self,
        server: &Server,
        new_id: Uuid,
        at: DateTime<Utc>,
    ) -> Result<store::sync::rejoin::RejoinReport, SyncFailure> {
        store::sync::rejoin::begin(&mut self.conn, ACCOUNT, new_id)?;
        let (snapshot_id, snapshot) = server.snapshot.clone().unwrap();
        store::sync::rejoin::stage_snapshot(&mut self.conn, &snapshot, &snapshot_id)?;
        loop {
            let after = store::sync::rejoin::staged_seq(&self.conn)?;
            let (ops, more) = server.pull(after, PAGE)?;
            let incoming: Vec<IncomingOp> = ops
                .iter()
                .map(|op| {
                    let (header, padded_body) = PlaintextTestSealer.open(&op.envelope).unwrap();
                    IncomingOp { seq: op.seq, header, padded_body }
                })
                .collect();
            store::sync::rejoin::stage_ops(&mut self.conn, &incoming)?;
            if !more {
                break;
            }
        }
        let zone = zone();
        let context = PullContext { zone: &zone, revoked: self.revoked.clone(), at_head: true };
        let report = store::sync::rejoin::complete(&mut self.conn, &context, at)?;
        self.id = new_id;
        Ok(report)
    }

    /// Writes a snapshot of this device's register and commits it (§11).
    pub fn compact(&mut self, server: &mut Server) -> Result<(), SyncFailure> {
        let snapshot = store::sync::snapshot::build(&self.conn, false)?;
        let prev = server.snapshot.as_ref().map(|(id, _)| id.clone());
        let id = server.commit_snapshot(prev.as_deref(), snapshot.clone())?;
        store::sync::snapshot::committed(&mut self.conn, &id, &snapshot)?;
        Ok(())
    }
}

/// The materialized state of a device, by entity id, without device-only keys: what two
/// converged devices must agree on byte for byte (§19.1 H property 1).
pub fn logical_state(conn: &Connection) -> Vec<String> {
    let mut rows = Vec::new();
    let mut statement = conn
        .prepare(
            "SELECT 'expense ' || e.uuid || ' ' || e.amount_minor || ' ' || e.currency_code || ' ' || e.currency_exponent
                    || ' ' || e.main_amount_minor || ' ' || e.main_currency_code || ' ' || e.exchange_rate || ' '
                    || e.rate_source || ' ' || e.rate_date || ' ' || e.notes || ' ' || e.spent_at || ' ' || e.created_at
                    || ' ' || e.updated_at || ' ['
                    || COALESCE((SELECT group_concat(t.uuid || ':' || t.id, ',') FROM
                          (SELECT t.uuid, t.id FROM expense_tags l JOIN tags t ON t.id = l.tag_id
                           WHERE l.expense_id = e.id ORDER BY t.uuid) t), '') || ']'
             FROM expenses e
             UNION ALL
             SELECT 'tag ' || uuid || ' ' || id || ' ' || name || ' ' || color || ' ' || category || ' ' || is_transfer
                    || ' ' || created_at || ' ' || updated_at FROM tags
             UNION ALL
             SELECT 'setting ' || key || ' ' || version || ' ' || value || ' ' || updated_at FROM app_state
             WHERE key NOT IN ('akon-money:home-last-page:v1', 'akon-money:history-last-page:v1',
                               'akon-money:dynamic-color:v1', 'akon-money:sync-schedule:v1', 'akon-money:scan-reader:v1',
                        'akon-money:add-button-style:v1',
                        'akon-money:scan-progress-detail:v1', 'akon-money:scan-review-layout:v1')
             UNION ALL
             SELECT 'rate ' || from_code || ' ' || to_code || ' ' || rate_date || ' ' || rate || ' ' || source || ' '
                    || fetched_at FROM exchange_rates
             ORDER BY 1",
        )
        .unwrap();
    for row in statement.query_map([], |row| row.get::<_, String>(0)).unwrap() {
        rows.push(row.unwrap());
    }
    rows
}

pub fn register_rows(conn: &Connection) -> Vec<(String, String, String, i64, String)> {
    let mut statement =
        conn.prepare("SELECT kind, id, hlc, deleted, payload FROM sync_entity ORDER BY kind, id").unwrap();
    statement
        .query_map([], |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?, row.get(3)?, row.get(4)?)))
        .unwrap()
        .collect::<Result<_, _>>()
        .unwrap()
}

pub fn fresh() -> Connection {
    mem()
}

pub fn start() -> DateTime<Utc> {
    now()
}

/// Appends an op written by hand (as a device holding DK, a newer app or a buggy one would) to the
/// server log, after every stored op of `device`.
pub fn craft(server: &mut Server, device: Uuid, format_version: u16, payload_json: &str) -> Uuid {
    let device_seq = server.last_device_seq.get(&device).copied().unwrap_or_default() + 1;
    let op_id = Uuid::from_u128(
        0x0c0f_0000_0000_4000_8000_0000_0000_0000 + u128::from(server.head() + 1) * 7 + u128::from(device_seq),
    );
    let header = sync::envelope::OpHeader {
        format_version,
        account_id: ACCOUNT,
        op_id,
        device_id: device,
        device_seq,
        key_epoch: 1,
    };
    let body = sync::padding::pad(payload_json.as_bytes()).unwrap();
    let envelope = PlaintextTestSealer.seal(&header, &body).unwrap();
    let seq = server.head() + 1;
    server.log.push(Stored { seq, op_id, device, device_seq, envelope });
    server.last_device_seq.insert(device, device_seq);
    op_id
}

pub fn hlc_text(ms: u64, counter: u16, device: Uuid) -> String {
    sync::hlc::Hlc::new(ms, counter, device).unwrap().text()
}

pub fn ms(at: DateTime<Utc>) -> u64 {
    u64::try_from(at.timestamp_millis()).unwrap()
}
